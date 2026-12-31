use super::{
    fingerprint::manifest_fingerprint, parse::parse_manifest, schema::SetupManifest, validation,
};
use crate::server::discovery::{manifest_url_for_address, MANIFEST_PATH};
use crate::system::problem;
use reqwest::Url;
use serde::{Deserialize, Serialize};
use std::collections::HashSet;

const INDEX_PATH: &str = "/.well-known/minecraft-setup-manager/profiles.json";
const NOT_FOUND: &str = "The server setup file was not found (HTTP 404).";

#[derive(Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct Index {
    schema_version: u16,
    profiles: Vec<Approval>,
}

#[derive(Clone, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Approval {
    pub profile_id: String,
    pub manifest_url: String,
    pub manifest_fingerprint: String,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CheckedManifest {
    pub manifest: SetupManifest,
    pub manifest_fingerprint: String,
    #[serde(skip)]
    pub url: String,
    #[serde(skip)]
    pub approval: Option<Approval>,
}

pub fn discover(
    input: &str,
    mut get: impl FnMut(&str) -> Result<Option<Vec<u8>>, String>,
) -> Result<(String, Vec<CheckedManifest>), String> {
    let (address, url) = manifest_url_for_address(input)?;
    if let Some(origin) = url.strip_suffix(MANIFEST_PATH).filter(|_| address != url) {
        let index_url = format!("{origin}{INDEX_PATH}");
        if let Some(bytes) = get(&index_url)? {
            let entries = parse_index(&bytes, &index_url)?;
            let mut documents = Vec::<CheckedManifest>::new();
            for entry in entries {
                let mut document = load(&entry.manifest_url, &mut get).map_err(|error| {
                    format!("Could not load profile {}: {error}", entry.profile_id)
                })?;
                if !entry.matches(&document.manifest, &document.manifest_fingerprint) {
                    return Err(format!(
                        "The manifest for {} does not match its approved profile or fingerprint.",
                        entry.profile_id
                    ));
                }
                if documents
                    .first()
                    .is_some_and(|first| first.manifest.id != document.manifest.id)
                {
                    return Err("The approved profiles have different server IDs.".into());
                }
                document.approval = Some(entry);
                documents.push(document);
            }
            return Ok((address, documents));
        }
    }
    let bytes = get(&url)?.ok_or_else(|| problem::coded(problem::NO_SETUP, NOT_FOUND))?;
    Ok((address, vec![CheckedManifest::parse(&bytes, &url)?]))
}

fn load(
    url: &str,
    get: &mut impl FnMut(&str) -> Result<Option<Vec<u8>>, String>,
) -> Result<CheckedManifest, String> {
    let bytes = get(url)?.ok_or(NOT_FOUND)?;
    CheckedManifest::parse(&bytes, url)
}

impl CheckedManifest {
    pub fn parse(bytes: &[u8], url: &str) -> Result<Self, String> {
        let manifest = parse_manifest(bytes, url)?;
        Ok(CheckedManifest {
            manifest_fingerprint: manifest_fingerprint(&manifest)?,
            manifest,
            url: url.into(),
            approval: None,
        })
    }

    pub fn contains(&self, profile: &str) -> bool {
        self.manifest.profiles.iter().any(|p| p.id == profile)
    }
}

impl Approval {
    pub fn matches(&self, manifest: &SetupManifest, fingerprint: &str) -> bool {
        manifest.profiles.len() == 1
            && manifest.profiles[0].id == self.profile_id
            && self.manifest_fingerprint == fingerprint
    }
}

fn parse_index(bytes: &[u8], source: &str) -> Result<Vec<Approval>, String> {
    // Deserialize directly into closed structs so duplicate keys and nulls
    // fail. Every accepted string is ASCII (including the URI), hence NFC.
    let invalid = |error| format!("Invalid profile index: {error}");
    let index: Index = serde_json::from_slice(bytes).map_err(invalid)?;
    if index.schema_version != 1 || !(1..=16).contains(&index.profiles.len()) {
        return Err("Expected a version 1 profile index with 1 to 16 profiles.".into());
    }
    // Serde also accepts positional arrays for structs. Check the original
    // JSON shape separately so the typed parse still detects duplicate keys.
    let value: serde_json::Value = serde_json::from_slice(bytes).map_err(invalid)?;
    if !value["profiles"]
        .as_array()
        .is_some_and(|entries| entries.iter().all(serde_json::Value::is_object))
    {
        return Err("The profile index and each profile entry must be JSON objects.".into());
    }
    let origin = Url::parse(source)
        .map_err(|_| "Invalid profile index URL.")?
        .origin();
    let mut ids = HashSet::new();
    let mut urls = HashSet::new();
    for entry in &index.profiles {
        validation::validate_id(&entry.profile_id, "profile ID")?;
        let hash = entry
            .manifest_fingerprint
            .strip_prefix("msm-v1-sha256:")
            .ok_or("Invalid profile fingerprint.")?;
        validation::validate_hash(hash, 64, "profile fingerprint", &entry.profile_id)?;
        let raw = &entry.manifest_url;
        validation::validate_direct_url(raw, false)
            .map_err(|error| format!("Invalid profile manifest URL: {error}"))?;
        let url = Url::parse(raw).map_err(|_| "Invalid profile manifest URL.")?;
        let path = percent_encoding::percent_decode_str(url.path()).decode_utf8_lossy();
        if !raw.strip_prefix("https://").is_some_and(|rest| {
            rest.split_once('/')
                .is_some_and(|(host, _)| !host.contains('?'))
        }) || url.origin() != origin
            || url.fragment().is_some()
            || matches!(path.as_ref(), INDEX_PATH | MANIFEST_PATH)
        {
            return Err(format!(
                "Profile {} needs a fixed manifest URL on the index origin without a fragment.",
                entry.profile_id
            ));
        }
        if !ids.insert(&entry.profile_id) || !urls.insert(url) {
            return Err("Duplicate profile ID or manifest URL in the profile index.".into());
        }
    }
    Ok(index.profiles)
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;
    use serde_json::json;
    use std::fs;

    #[test]
    fn rejects_positional_arrays_for_index_and_approvals() {
        let source = format!("https://{HOST}{INDEX_PATH}");
        let index: serde_json::Value = serde_json::from_slice(&fixture("g1.json")).unwrap();
        let entry = &index["profiles"][0];
        let positional = json!([
            entry["profileId"],
            entry["manifestUrl"],
            entry["manifestFingerprint"]
        ]);
        for invalid in [
            json!([1, index["profiles"]]),
            json!({"schemaVersion":1, "profiles":[positional]}),
        ] {
            assert!(
                parse_index(&serde_json::to_vec(&invalid).unwrap(), &source).is_err(),
                "{invalid}"
            );
        }
    }

    #[test]
    fn manifest_version_must_be_an_id_for_direct_and_indexed_manifests() {
        let mut document = generation("g1.json").remove(0);
        document.manifest.manifest_version = "release 1".into();
        let mut entry = document.approval.unwrap();
        entry.manifest_fingerprint = manifest_fingerprint(&document.manifest).unwrap();
        let index = json!({"schemaVersion":1, "profiles":[entry]});
        for input in [document.url.as_str(), HOST] {
            let error = discover(input, |url| {
                Ok(Some(if url.ends_with(INDEX_PATH) {
                    serde_json::to_vec(&index).unwrap()
                } else {
                    serde_json::to_vec(&document.manifest).unwrap()
                }))
            })
            .unwrap_err();
            assert!(error.contains("setup version"), "{error}");
        }
    }

    #[test]
    fn rejects_invalid_indexes_before_following_links() {
        let source = format!("https://{HOST}{INDEX_PATH}");
        let good = String::from_utf8(fixture("g1.json")).unwrap();
        let mut bad = vec![
            good.replace("\"schemaVersion\": 1", "\"schemaVersion\": 2"),
            good.replace(
                "\"schemaVersion\": 1",
                "\"schemaVersion\": 1, \"schemaVersion\": 1",
            ),
            good.replace("\"visual\"", "\"baseline\""),
            good.replace("\"visual\"", "null"),
            good.replace("\"visual\"", "\"e\\u0301\""),
            good.replace("visual-", "baseline-"),
            good.replace("https://", "https://user@"),
            good.replace(".json\"", ".json#x\""),
            good.replace(HOST, "other.example.com"),
            good.replace(HOST, &format!("{HOST}:444")),
            good.replace("manifests/visual-2026.11.1.json", "manifest.json?version=1"),
            good.replace("manifests/visual-2026.11.1.json", "profiles.json"),
            r#"{"schemaVersion":1,"profiles":[]}"#.to_string(),
        ];
        let mut many: serde_json::Value = serde_json::from_str(&good).unwrap();
        many["profiles"] = serde_json::Value::Array(
            (0..17)
                .map(|n| {
                    let mut item = many["profiles"][0].clone();
                    item["profileId"] = format!("p{n}").into();
                    item["manifestUrl"] = format!("https://{HOST}/{n}.json").into();
                    item
                })
                .collect(),
        );
        bad.push(many.to_string());
        for index in bad {
            assert!(parse_index(index.as_bytes(), &source).is_err(), "{index}");
        }
    }

    #[test]
    fn even_a_correctly_fingerprinted_second_server_is_rejected() {
        let mut index: serde_json::Value = serde_json::from_slice(&fixture("g1.json")).unwrap();
        let mut second = generation("g1.json").remove(1).manifest;
        second.id = "different".into();
        index["profiles"][1]["manifestFingerprint"] = manifest_fingerprint(&second).unwrap().into();
        let error = discover(HOST, |url| {
            Ok(Some(if url.ends_with(INDEX_PATH) {
                index.to_string().into_bytes()
            } else if url.contains("baseline") {
                fixture("baseline-2026.11.1.json")
            } else {
                serde_json::to_vec(&second).unwrap()
            }))
        })
        .unwrap_err();
        assert!(error.contains("different server IDs"));
    }

    pub const HOST: &str = "maresmemc.lutzseverino.com";
    pub fn fixture(name: &str) -> Vec<u8> {
        fs::read(format!("../../protocol/fixtures/approved-profiles/{name}")).unwrap()
    }
    pub fn generation(name: &str) -> Vec<CheckedManifest> {
        discover(HOST, |url| {
            let file = if url.ends_with(INDEX_PATH) {
                name
            } else {
                url.rsplit('/').next().unwrap()
            };
            Ok(Some(fixture(file)))
        })
        .unwrap()
        .1
    }

    #[test]
    fn validates_all_generations_in_order() {
        for name in ["g1.json", "g2.json", "g3.json"] {
            let documents = generation(name);
            assert_eq!(documents.len(), 2);
            assert_eq!(documents[0].manifest.profiles[0].id, "baseline");
            assert_eq!(documents[1].manifest.profiles[0].id, "visual");
        }
    }

    #[test]
    fn only_a_missing_index_falls_back_and_direct_urls_skip_it() {
        let mut calls = vec![];
        let mut fetch = |url: &str| {
            calls.push(url.to_owned());
            Ok((!url.ends_with(INDEX_PATH)).then(|| fixture("shared-2026.11.1.json")))
        };
        let single = discover(HOST, &mut fetch).unwrap().1;
        assert_eq!(single[0].manifest.profiles.len(), 2);
        discover(&format!("https://{HOST}/direct"), &mut fetch).unwrap();
        assert_eq!(
            calls,
            [
                format!("https://{HOST}{INDEX_PATH}"),
                format!("https://{HOST}{MANIFEST_PATH}"),
                format!("https://{HOST}/direct")
            ]
        );

        let error = discover(HOST, |_| Ok(None)).unwrap_err();
        let code = problem::Problem::from(error).code;
        assert_eq!(code.as_deref(), Some(problem::NO_SETUP));

        for response in [Err("HTTP 500".into()), Ok(Some(b"{}".to_vec()))] {
            assert!(discover(HOST, |url| {
                assert!(url.ends_with(INDEX_PATH));
                response.clone()
            })
            .is_err());
        }
    }

    #[test]
    fn bad_second_binding_rejects_the_whole_index() {
        for bad in [
            None,
            Some("visual-2026.11.2.json"),
            Some("baseline-2026.11.1.json"),
            Some("shared-2026.11.1.json"),
        ] {
            let result = discover(HOST, |url| {
                assert!(!url.ends_with(MANIFEST_PATH));
                Ok(if url.ends_with(INDEX_PATH) {
                    Some(fixture("g1.json"))
                } else if url.contains("baseline") {
                    Some(fixture("baseline-2026.11.1.json"))
                } else {
                    bad.map(fixture)
                })
            });
            assert!(result.is_err());
        }
    }
}
