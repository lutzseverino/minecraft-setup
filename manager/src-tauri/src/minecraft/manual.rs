use serde::Serialize;
use sha2::{Sha256, Sha512};
use std::{
    collections::{BTreeMap, BTreeSet},
    fs,
    path::Path,
};

use super::{
    managed_resources::{file_digest, setup_action_target, target_dir_name},
    modrinth,
};
use crate::{
    commands::InstallPlan,
    manifest::{
        schema::{ManifestResource, ManifestResourceHashes, SetupManifest},
        selected_resources,
    },
    system::path_safety,
};

type Observed = BTreeMap<String, ManifestResourceHashes>;

#[derive(Debug, Serialize)]
pub struct ManualCheck {
    pub mismatched: Vec<String>,
    pub unmanaged: Vec<String>,
}

fn relative_path(resource: &ManifestResource) -> String {
    let dir = target_dir_name(setup_action_target(resource.target.clone()));
    format!(
        "{dir}/{}",
        resource.file_name.as_deref().expect("validated file name")
    )
}

fn compare(
    manifest: &SetupManifest,
    profile: &str,
    mut files: Observed,
    resolve: impl Fn(&ManifestResource) -> Result<ManifestResourceHashes, String>,
) -> Result<ManualCheck, String> {
    let mut mismatched = vec![];
    for resource in selected_resources(manifest, profile) {
        if let Some(actual) = files.remove(&relative_path(resource)) {
            let expected = if resource.hashes == ManifestResourceHashes::default() {
                resolve(resource)?
            } else {
                resource.hashes.clone()
            };
            if expected
                .sha512
                .as_ref()
                .is_none_or(|digest| Some(digest) == actual.sha512.as_ref())
                && expected
                    .sha256
                    .as_ref()
                    .is_none_or(|digest| Some(digest) == actual.sha256.as_ref())
            {
                continue;
            }
        }
        mismatched.push(resource.id.clone());
    }
    Ok(ManualCheck {
        mismatched,
        unmanaged: files.into_keys().collect(),
    })
}

pub fn check(
    plan: &InstallPlan,
    manifest: &SetupManifest,
    root: &Path,
) -> Result<ManualCheck, String> {
    let files = observe(root, manifest, &plan.profile)?;
    compare(manifest, &plan.profile, files, |resource| {
        Ok(modrinth::resolve_resource(resource, plan)?.hashes)
    })
}

fn observe(root: &Path, manifest: &SetupManifest, profile: &str) -> Result<Observed, String> {
    if !root.is_dir() {
        return Err("Choose an existing Minecraft game folder.".into());
    }
    let selected = selected_resources(manifest, profile);
    let targets = selected
        .iter()
        .map(|r| target_dir_name(setup_action_target(r.target.clone())))
        .collect::<BTreeSet<_>>();
    let expected = selected
        .iter()
        .map(|r| (relative_path(r), &r.hashes))
        .collect::<BTreeMap<_, _>>();
    let mut files = Observed::new();
    let read_error = |error| format!("Could not read the game folder: {error}");
    // Enumerate names even on case-insensitive filesystems. Never open extras.
    for folder in fs::read_dir(root).map_err(read_error)? {
        let folder = folder.map_err(read_error)?;
        let name = folder.file_name();
        let Some(target) = name.to_str().filter(|name| targets.contains(name)) else {
            continue;
        };
        path_safety::reject_symlink(&folder.path(), "resource folder")?;
        if !folder.file_type().map_err(read_error)?.is_dir() {
            continue;
        }
        for entry in fs::read_dir(folder.path()).map_err(read_error)? {
            let entry = entry.map_err(read_error)?;
            if !entry.file_type().map_err(read_error)?.is_file() {
                continue;
            }
            let key = format!("{target}/{}", entry.file_name().to_string_lossy());
            let mut hashes = ManifestResourceHashes::default();
            if let Some(declared) = expected.get(&key) {
                if declared.sha512.is_some() || declared.sha256.is_none() {
                    hashes.sha512 = Some(file_digest::<Sha512>(&entry.path())?);
                }
                if declared.sha256.is_some() {
                    hashes.sha256 = Some(file_digest::<Sha256>(&entry.path())?);
                }
            }
            files.insert(key, hashes);
        }
    }
    Ok(files)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::manifest::{
        fetch::tests::{fixture, generation},
        parse::parse_manifest,
    };
    use serde_json::Value;
    use std::collections::BTreeSet;

    fn strings(value: &Value) -> Vec<String> {
        value
            .as_array()
            .into_iter()
            .flatten()
            .map(|s| s.as_str().unwrap().into())
            .collect()
    }

    #[test]
    fn supplied_manual_cases() {
        let cases: Value = serde_json::from_slice(include_bytes!(
            "../../fixtures/manual-setup/validation-cases.json"
        ))
        .unwrap();
        for case in cases["cases"].as_array().unwrap() {
            let manifest = parse_manifest(
                &fixture(case["manifest"].as_str().unwrap()),
                "https://example.com/manifest.json",
            )
            .unwrap();
            let files = case["files"]
                .as_array()
                .unwrap()
                .iter()
                .map(|file| {
                    (
                        file["path"].as_str().unwrap().into(),
                        ManifestResourceHashes {
                            sha512: Some(file["sha512"].as_str().unwrap().into()),
                            sha256: None,
                        },
                    )
                })
                .collect();
            let result = compare(&manifest, case["profile"].as_str().unwrap(), files, |_| {
                panic!("unexpected lookup")
            })
            .unwrap();
            assert_eq!(
                result.mismatched.is_empty(),
                case["result"] == "match",
                "{}",
                case["id"]
            );
            assert_eq!(result.mismatched, strings(&case["mismatched"]));
            assert_eq!(
                result.unmanaged.into_iter().collect::<BTreeSet<_>>(),
                strings(&case["unmanaged"]).into_iter().collect()
            );
        }
    }

    #[test]
    fn protocol_file_cases() {
        let cases: Value = serde_json::from_slice(&fixture("files.json")).unwrap();
        let docs = generation(&format!("{}.json", cases["generation"].as_str().unwrap()));
        let document = |id: &Value| {
            &docs
                .iter()
                .find(|doc| doc.manifest.profiles[0].id == *id)
                .unwrap()
                .manifest
        };
        for case in cases["cases"].as_array().unwrap() {
            let manifest = document(&case["profileId"]);
            let mut files = Observed::new();
            for resource in &manifest.resources {
                if case["missing"] == resource.id {
                    continue;
                }
                let mut path = relative_path(resource);
                if case["wrongTarget"] == resource.id {
                    path = path.replace("mods/", "config/");
                }
                if case["wrongName"] == resource.id {
                    path.push_str(".old");
                }
                let mut hashes = resource.hashes.clone();
                if case["wrongSha512"] == resource.id {
                    hashes.sha512 = Some("0".repeat(128));
                }
                files.insert(path, hashes);
            }
            if case["extraFrom"].is_string() {
                for resource in &document(&case["extraFrom"]).resources {
                    files
                        .entry(relative_path(resource))
                        .or_insert_with(|| resource.hashes.clone());
                }
            }
            let result = compare(manifest, case["profileId"].as_str().unwrap(), files, |_| {
                panic!("unexpected lookup")
            })
            .unwrap();
            assert_eq!(result.mismatched.is_empty(), case["accepted"], "{case}");
        }
    }
}
