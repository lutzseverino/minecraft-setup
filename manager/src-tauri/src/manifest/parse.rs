use serde_json::Value;

use super::schema::SetupManifest;

pub fn parse_manifest(bytes: &[u8], source_url: &str) -> Result<SetupManifest, String> {
    let manifest: SetupManifest = serde_json::from_slice(bytes)
        .map_err(|error| format!("The server's setup file is not valid: {error}"))?;
    let value: Value = serde_json::from_slice(bytes)
        .map_err(|error| format!("The server's setup file is not valid: {error}"))?;

    if contains_null(&value) {
        return Err(
            "The server's setup file must omit empty optional values instead of using null."
                .to_string(),
        );
    }

    super::validation::validate_manifest(&manifest, source_url)?;
    Ok(manifest)
}

fn contains_null(value: &Value) -> bool {
    match value {
        Value::Null => true,
        Value::Array(values) => values.iter().any(contains_null),
        Value::Object(values) => values.values().any(contains_null),
        _ => false,
    }
}

#[cfg(test)]
mod tests {
    use std::collections::HashSet;
    use std::fs;
    use std::path::{Path, PathBuf};

    use serde::Deserialize;

    use super::*;
    use crate::manifest::fingerprint::manifest_fingerprint;

    const SOURCE_URL: &str = "https://setup.example.com/manifest.json";

    #[derive(Deserialize)]
    struct FixtureCatalog {
        valid: Vec<ValidFixture>,
        invalid: Vec<InvalidFixture>,
    }

    #[derive(Deserialize)]
    struct ValidFixture {
        path: String,
        fingerprint: String,
    }

    #[derive(Deserialize)]
    struct InvalidFixture {
        path: String,
        error: String,
    }

    #[test]
    fn rejects_explicit_nulls() {
        let bytes = include_bytes!("../../../../protocol/fixtures/v1/invalid/explicit-null.json");
        let error = parse_manifest(bytes, SOURCE_URL).expect_err("explicit null must fail");

        assert!(error.contains("instead of using null"));
    }

    #[test]
    fn shared_direct_url_verdicts_and_fingerprints() {
        #[derive(Deserialize)]
        #[serde(rename_all = "camelCase")]
        struct DirectUrls {
            valid: Vec<DirectUrl>,
            local_only: Vec<String>,
            invalid: Vec<String>,
        }

        #[derive(Deserialize)]
        struct DirectUrl {
            url: String,
            fingerprint: String,
        }

        let root = protocol_fixture_root();
        let cases: DirectUrls =
            serde_json::from_slice(&fs::read(root.join("direct-urls.json")).unwrap()).unwrap();
        let template = fs::read(root.join("valid/address-fcdn.example.com.json")).unwrap();
        let mut manifest: Value = serde_json::from_slice(&template).unwrap();
        let mut check = |url: &str, remote: bool, local: bool| {
            manifest["resources"][0]["source"]["url"] = Value::from(url);
            let bytes = serde_json::to_vec(&manifest).unwrap();
            let result = parse_manifest(&bytes, SOURCE_URL);
            assert_eq!(result.is_ok(), remote, "remote: {url}");
            let development = parse_manifest(&bytes, "http://127.0.0.1/manifest.json");
            assert_eq!(development.is_ok(), local, "local: {url}");
            result
        };

        for DirectUrl { url, fingerprint } in cases.valid {
            let parsed = check(&url, true, true).unwrap();
            assert_eq!(manifest_fingerprint(&parsed).unwrap(), fingerprint, "{url}");
        }
        for url in cases.local_only {
            check(&url, false, true).unwrap_err();
        }
        for url in cases.invalid {
            check(&url, false, false).unwrap_err();
        }
    }

    #[test]
    fn conforms_to_the_shared_protocol_fixtures() {
        let fixture_root = protocol_fixture_root();
        let catalog: FixtureCatalog = serde_json::from_slice(
            &fs::read(fixture_root.join("catalog.json")).expect("read fixture catalog"),
        )
        .expect("parse fixture catalog");

        let mut failures = Vec::new();
        let mut valid = HashSet::new();
        let mut invalid = HashSet::new();

        for ValidFixture { path, fingerprint } in catalog.valid {
            let file = fixture_root.join(&path);
            let expected = format!("{path}: expected {fingerprint}");
            match fixture_fingerprint(&file) {
                Ok(value) if value == fingerprint => {}
                Ok(value) => failures.push(format!("{expected}, got {value}")),
                Err(error) => failures.push(format!("{expected}, {error}")),
            }
            valid.insert(file);
        }

        for InvalidFixture { path, error } in catalog.invalid {
            let file = fixture_root.join(&path);
            let expected = format!("{path}: expected rejection ({error})");
            match fs::read(&file) {
                Ok(bytes) => {
                    if parse_manifest(&bytes, SOURCE_URL).is_ok() {
                        failures.push(format!("{expected}, accepted"));
                    }
                }
                Err(error) => failures.push(format!("{expected}, could not read file: {error}")),
            }
            invalid.insert(file);
        }

        for (directory, listed) in [("valid", valid), ("invalid", invalid)] {
            if listed.is_empty() {
                failures.push(format!("catalog.json: expected {directory} cases, got 0"));
            }
            check_coverage(&fixture_root.join(directory), &listed, &mut failures);
        }

        assert!(failures.is_empty(), "{}", failures.join("\n"));
    }

    fn fixture_fingerprint(file: &Path) -> Result<String, String> {
        let bytes = fs::read(file).map_err(|error| format!("could not read file: {error}"))?;
        let manifest = parse_manifest(&bytes, SOURCE_URL).map_err(|e| format!("rejected: {e}"))?;
        manifest_fingerprint(&manifest)
    }

    fn check_coverage(directory: &Path, listed: &HashSet<PathBuf>, failures: &mut Vec<String>) {
        let location = directory.display();
        let entries = match fs::read_dir(directory) {
            Ok(entries) => entries,
            Err(error) => {
                failures.push(format!("{location}: could not list files: {error}"));
                return;
            }
        };
        for entry in entries {
            let path = match entry {
                Ok(entry) => entry.path(),
                Err(error) => {
                    failures.push(format!("{location}: could not read entry: {error}"));
                    continue;
                }
            };
            let is_json = path.extension().is_some_and(|ext| ext == "json");
            if path.is_dir() && !path.is_symlink() {
                check_coverage(&path, listed, failures);
            } else if is_json && !listed.contains(&path) {
                let file = path.display();
                failures.push(format!("{file}: expected catalog.json entry, found none"));
            }
        }
    }

    fn protocol_fixture_root() -> PathBuf {
        PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../protocol/fixtures/v1")
    }
}
