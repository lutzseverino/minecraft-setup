use reqwest::Url;
use serde::{Deserialize, Serialize};

use crate::http_client;
use crate::system::problem::{self, Problem};

const ATTESTATION_PATH: &str = "/.well-known/minecraft-setup-manager/attestations";
const MAX_RESPONSE_BYTES: u64 = 16 * 1024;

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct AttestationWireRequest<'a> {
    protocol_version: u8,
    challenge: &'a str,
    manifest_fingerprint: &'a str,
    profile_id: &'a str,
    client: AttestationClient<'a>,
}

#[derive(Serialize)]
struct AttestationClient<'a> {
    name: &'a str,
    version: &'a str,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct AttestationWireResponse {
    status: String,
    manifest_fingerprint: String,
}

pub fn redeem(
    manifest_url: &str,
    challenge: &str,
    manifest_fingerprint: &str,
    profile_id: &str,
) -> Result<(), Problem> {
    let normalized_challenge = normalize_challenge(challenge)?;
    let endpoint = attestation_url_for_manifest(manifest_url)?;
    let request = wire_request(
        &normalized_challenge,
        manifest_fingerprint,
        profile_id,
        env!("CARGO_PKG_VERSION"),
    );
    let response: AttestationWireResponse = http_client::post_json(
        endpoint.as_str(),
        &request,
        MAX_RESPONSE_BYTES,
        "server setup check",
    )?;
    if response.status != "accepted" || response.manifest_fingerprint != manifest_fingerprint {
        return Err("The server did not confirm the setup check.".into());
    }
    Ok(())
}

fn wire_request<'a>(
    challenge: &'a str,
    manifest_fingerprint: &'a str,
    profile_id: &'a str,
    version: &'a str,
) -> AttestationWireRequest<'a> {
    AttestationWireRequest {
        protocol_version: 1,
        challenge,
        manifest_fingerprint,
        profile_id,
        client: AttestationClient {
            name: "minecraft-setup-manager",
            version,
        },
    }
}

fn attestation_url_for_manifest(manifest_url: &str) -> Result<Url, String> {
    let mut url = Url::parse(manifest_url)
        .map_err(|_| "The saved setup file URL is not valid.".to_string())?;
    url.set_path(ATTESTATION_PATH);
    url.set_query(None);
    url.set_fragment(None);
    Ok(url)
}

/// Accepts a 16-symbol setup code or a 20-symbol invitation code. The game reads
/// O, I and L in an invitation code as 0, 1 and 1, so do the same here.
fn normalize_challenge(input: &str) -> Result<String, String> {
    let mut normalized = input
        .chars()
        .filter(|ch| *ch != '-' && !ch.is_whitespace())
        .map(|ch| ch.to_ascii_uppercase())
        .collect::<String>();
    let mut group = 4;
    if normalized.len() == 20 {
        normalized = normalized.replace('O', "0").replace(['I', 'L'], "1");
        group = 5;
    }
    let valid = matches!(normalized.len(), 16 | 20)
        && normalized.chars().all(|character| {
            matches!(character, '0'..='9' | 'A'..='H' | 'J' | 'K' | 'M' | 'N' | 'P'..='T' | 'V'..='Z')
        });
    if !valid {
        return Err(problem::coded(
            problem::CHALLENGE_INVALID,
            "Enter your invitation code or the setup code shown by Minecraft.",
        ));
    }
    let symbols = normalized.chars().collect::<Vec<_>>();
    let groups = symbols.chunks(group).map(String::from_iter);
    Ok(groups.collect::<Vec<_>>().join("-"))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{
        commands::*,
        manifest::fetch::tests::{fixture, generation},
        system::paths,
    };
    use serde_json::{json, Value};
    use sha2::{Digest, Sha256, Sha512};
    use std::{
        fs,
        io::{BufRead, BufReader, Read, Write},
        net::TcpListener,
    };

    #[test]
    fn wire_format_matches_the_approved_profile_requests() {
        let docs = generation("g3.json");
        for (file, issued) in [
            ("redemptions.json", "challenge"),
            ("invitations.json", "invitation"),
        ] {
            let cases: Value = serde_json::from_slice(&fixture(file)).unwrap();
            let code = &cases[issued]["code"];
            for case in cases["cases"]
                .as_array()
                .unwrap()
                .iter()
                .filter(|case| case["status"] == 200 && case["request"]["challenge"] == *code)
            {
                let expected = &case["request"];
                let doc = docs
                    .iter()
                    .find(|doc| doc.manifest.profiles[0].id == expected["profileId"])
                    .unwrap();
                let wire = wire_request(
                    code.as_str().unwrap(),
                    &doc.manifest_fingerprint,
                    &doc.manifest.profiles[0].id,
                    "0.2.0",
                );
                assert_eq!(serde_json::to_value(wire).unwrap(), *expected);
            }
        }
    }

    #[test]
    fn manual_rechecks_without_writes_and_posts_the_same_body_as_managed() {
        crate::launcher::with_test_home("redeem", |home| {
            let listener = TcpListener::bind("127.0.0.1:0").unwrap();
            let origin = format!("http://{}", listener.local_addr().unwrap());
            let mut manifest: Value =
                serde_json::from_slice(&fixture("shared-2026.11.1.json")).unwrap();
            manifest["minecraft"]["loader"] = json!({"kind":"none"});
            let hex = |bytes: &[u8]| -> String {
                bytes.iter().map(|byte| format!("{byte:02x}")).collect()
            };
            manifest["resources"] = json!([{
                "id":"a","name":"Settings","fileName":"a.txt","target":"config","resourceType":"config","required":false,
                "source":{"kind":"direct","url":format!("{origin}/a.txt")},
                "hashes":{"sha256":hex(&Sha256::digest(b"abc")),"sha512":hex(&Sha512::digest(b"abc"))}
            }]);
            let (address, docs) =
                crate::manifest::fetch::discover(&format!("{origin}/manifest.json"), |_| {
                    Ok(Some(manifest.to_string().into_bytes()))
                })
                .unwrap();
            let server = crate::app_state::upsert_checked_server(&address, &docs).unwrap();
            let game = home.join("manual");
            fs::create_dir_all(game.join("config/nested")).unwrap();
            fs::create_dir_all(game.join("mods")).unwrap();
            let file = game.join("config/a.txt");
            fs::write(&file, b"abc").unwrap();
            for path in ["config/local", "config/nested/child", "mods/extra"] {
                fs::write(game.join(path), b"extra").unwrap();
            }
            let mut request = RedeemSetupAttestationRequest {
                install: InstallPlanRequest {
                    server_id: server.id,
                    launcher: LauncherKind::Manual,
                    profile: "baseline".into(),
                    manifest_fingerprint: docs[0].manifest_fingerprint.clone(),
                },
                challenge: "0123-4567-89AB-CDEF".into(),
                game_dir: Some(game.clone()),
            };
            let check = check_manual_installation(request.install.clone(), game.clone()).unwrap();
            assert!(check.mismatched.is_empty());
            assert_eq!(check.unmanaged, ["config/local"]);
            assert_eq!(fs::read(&file).unwrap(), b"abc");
            assert_eq!(fs::read(game.join("config/local")).unwrap(), b"extra");
            assert_eq!(fs::read_dir(&game).unwrap().count(), 2);
            assert_eq!(fs::read_dir(game.join("config")).unwrap().count(), 3);
            assert!(list_saved_servers().unwrap()[0].last_installed_at.is_none());
            assert!(start_install(request.install.clone()).is_err());

            let capture = std::thread::spawn(move || {
                let mut posts = vec![];
                while posts.len() < 2 {
                    let (mut stream, _) = listener.accept().unwrap();
                    let mut reader = BufReader::new(&stream);
                    let mut headers = String::new();
                    while !headers.ends_with("\r\n\r\n") {
                        assert!(reader.read_line(&mut headers).unwrap() > 0);
                    }
                    let response = if headers.starts_with("GET /a.txt ") {
                        "abc".into()
                    } else {
                        assert!(headers.starts_with(&format!("POST {ATTESTATION_PATH} ")));
                        let length = headers
                            .lines()
                            .find_map(|line| {
                                line.to_lowercase()
                                    .strip_prefix("content-length: ")
                                    .map(|len| len.parse().unwrap())
                            })
                            .unwrap();
                        let mut body = vec![0; length];
                        reader.read_exact(&mut body).unwrap();
                        let value: Value = serde_json::from_slice(&body).unwrap();
                        posts.push(body);
                        json!({"status":"accepted","manifestFingerprint":value["manifestFingerprint"]}).to_string()
                    };
                    write!(stream,"HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{response}",response.len()).unwrap();
                }
                posts
            });
            // An automated run in another window must not block manual checks.
            let lock = crate::setup::lock().unwrap();
            get_install_plan(request.install.clone()).unwrap();
            fs::write(&file, b"changed").unwrap();
            assert!(redeem_setup_attestation(request.clone()).is_err());
            fs::write(&file, b"abc").unwrap();
            redeem_setup_attestation(request.clone()).unwrap();
            drop(lock);

            let version = paths::minecraft_version_file("26.3").unwrap();
            fs::create_dir_all(version.parent().unwrap()).unwrap();
            fs::write(version, "{}").unwrap();
            fs::write(
                paths::minecraft_launcher_profiles_file().unwrap(),
                r#"{"profiles":{},"version":6}"#,
            )
            .unwrap();
            request.install.launcher = LauncherKind::Official;
            request.game_dir = None;
            start_install(request.install.clone()).unwrap();
            redeem_setup_attestation(request).unwrap();
            let posts = capture.join().unwrap();
            assert_eq!(posts[0], posts[1]);
            let cases: Value = serde_json::from_slice(&fixture("redemptions.json")).unwrap();
            let mut expected = cases["cases"][0]["request"].clone();
            expected["client"]["version"] = json!(env!("CARGO_PKG_VERSION"));
            expected["manifestFingerprint"] = json!(docs[0].manifest_fingerprint);
            assert_eq!(
                serde_json::from_slice::<Value>(&posts[0]).unwrap(),
                expected
            );
        });
    }

    #[test]
    fn derives_attestation_from_the_exact_manifest_origin() {
        assert_eq!(
            attestation_url_for_manifest("https://config.example.com/custom/setup.json?stable=1")
                .unwrap()
                .as_str(),
            "https://config.example.com/.well-known/minecraft-setup-manager/attestations"
        );
    }

    #[test]
    fn normalizes_human_readable_codes() {
        assert_eq!(
            normalize_challenge("0123-4567-89ab-cdef").unwrap(),
            "0123-4567-89AB-CDEF"
        );
        let mistyped = normalize_challenge("0123-ILOU-89AB-CDEF").unwrap_err();
        let code = Problem::from(mistyped).code;
        assert_eq!(code.as_deref(), Some(problem::CHALLENGE_INVALID));
    }

    #[test]
    fn reads_an_invitation_code_as_the_game_does() {
        for typed in [
            "01234-56789-ABCDE-FGHJK",
            "0123456789abcdefghjk",
            " o1234 56789 abcde fghjk\n",
            "OI234-56789-ABCDE-FGHJK",
            "ol234-56789-abcde-fghjk",
        ] {
            assert_eq!(
                normalize_challenge(typed).unwrap(),
                "01234-56789-ABCDE-FGHJK"
            );
        }
        for typed in [
            "",
            "0123-4567-89AB-CDEO",
            "01234-56789-ABCDE-FGHJ",
            "01234-56789-ABCDE-FGHJU",
            "01234-56789-ABCDE-FGHJKM",
            "ñ1234-56789-ABCDE-FGHJ",
        ] {
            assert!(normalize_challenge(typed).is_err(), "{typed}");
        }
    }
}
