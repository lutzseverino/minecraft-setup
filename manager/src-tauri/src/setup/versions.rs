use super::*;
use crate::commands::{get_install_plan, InstallPlanRequest, LauncherKind};
use crate::manifest::fetch::tests::fixture;
use serde_json::{json, Value};

const MANIFEST: &str = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
const VERSION: &str = "https://example.com/versions/26.3.json";
const FABRIC: &str = "https://meta.fabricmc.net/v2/versions/loader/26.3/0.20.1/profile/json";
const PROFILE: &[u8] = b"{\"id\":\"26.3\"}\n";
const FABRIC_PROFILE: &[u8] = br#"{
    "id": "fabric-loader-0.20.1-26.3",
    "inheritsFrom": "26.3",
    "mainClass": "net.fabricmc.loader.impl.launch.knot.KnotClient",
    "libraries": []
}"#;
const STORE: &str = r#"{"profiles":{},"version":6}"#;

fn plan_for(launcher: LauncherKind, fabric: bool) -> (InstallPlan, CheckedManifest) {
    let mut setup: Value = serde_json::from_slice(&fixture("shared-2026.11.1.json")).unwrap();
    setup["resources"] = json!([]);
    if !fabric {
        setup["minecraft"]["loader"] = json!({"kind":"none"});
    }
    let url = "https://example.com/manifest.json";
    let doc = CheckedManifest::parse(&serde_json::to_vec(&setup).unwrap(), url).unwrap();
    let server = app_state::upsert_checked_server(url, std::slice::from_ref(&doc)).unwrap();
    let plan = get_install_plan(InstallPlanRequest {
        server_id: server.id,
        manifest_fingerprint: doc.manifest_fingerprint.clone(),
        profile: "baseline".into(),
        launcher,
    })
    .unwrap();
    (plan, doc)
}

fn version_manifest() -> Vec<u8> {
    serde_json::to_vec(&json!({"versions": [
        {"id":"26.4", "url":"https://example.com/latest.json", "sha1":"unused"},
        {"id":"26.3", "url":VERSION, "sha1":"9793743fc891922ef9da677b18b0f36ba049b3ca"}
    ]}))
    .unwrap()
}

fn download(url: &str, _: u64, _: &str) -> Result<Vec<u8>, String> {
    match url {
        MANIFEST => Ok(version_manifest()),
        VERSION => Ok(PROFILE.to_vec()),
        FABRIC => Ok(FABRIC_PROFILE.to_vec()),
        _ => panic!("unexpected download: {url}"),
    }
}

#[test]
fn both_launchers_can_finish_setup_with_only_version_metadata() {
    for launcher in [LauncherKind::Official, LauncherKind::Sklauncher] {
        for fabric in [false, true] {
            launcher::with_test_home("first-play", |_| {
                let (plan, doc) = plan_for(launcher, fabric);
                let root = paths::default_minecraft_dir().unwrap();
                fs::create_dir_all(root.join("sklauncher")).unwrap();
                fs::write(paths::minecraft_launcher_profiles_file().unwrap(), STORE).unwrap();
                install(&plan, &doc, download).unwrap();
                let base = root.join("versions/26.3/26.3.json");
                assert_eq!(fs::read(base).unwrap(), PROFILE);
                assert!(!root.join("versions/26.3/26.3.jar").exists());
            });
        }
    }
}

#[test]
fn interrupted_setup_keeps_the_verified_version_for_retry() {
    launcher::with_test_home("version-retry", |_| {
        let (plan, doc) = plan_for(LauncherKind::Official, false);
        fs::create_dir_all(paths::default_minecraft_dir().unwrap()).unwrap();
        let store = paths::minecraft_launcher_profiles_file().unwrap();
        fs::write(&store, STORE).unwrap();

        interruptions::interrupt(1, true, || install(&plan, &doc, download));
        recover_at_startup().unwrap();
        assert_eq!(fs::read_to_string(store).unwrap(), STORE);
        let base = paths::minecraft_version_file("26.3").unwrap();
        assert_eq!(fs::read(base).unwrap(), PROFILE);
        install(&plan, &doc, |_, _, _| panic!("unexpected download")).unwrap();
    });
}

#[test]
fn an_existing_version_file_is_reused_offline() {
    launcher::with_test_home("existing-version", |_| {
        let (plan, doc) = plan_for(LauncherKind::Official, false);
        let base = paths::minecraft_version_file("26.3").unwrap();
        fs::create_dir_all(base.parent().unwrap()).unwrap();
        fs::write(&base, "launcher data").unwrap();
        fs::write(paths::minecraft_launcher_profiles_file().unwrap(), STORE).unwrap();

        install(&plan, &doc, |_, _, _| panic!("unexpected download")).unwrap();
        assert_eq!(fs::read_to_string(base).unwrap(), "launcher data");
    });
}

#[test]
fn an_unopened_launcher_stops_setup_before_downloading() {
    launcher::with_test_home("missing-profiles", |_| {
        let root = paths::default_minecraft_dir().unwrap();
        fs::create_dir_all(root.join("sklauncher")).unwrap();
        for launcher in [LauncherKind::Official, LauncherKind::Sklauncher] {
            let (plan, doc) = plan_for(launcher, false);
            let error = install(&plan, &doc, |_, _, _| panic!("download")).unwrap_err();
            assert!(error.contains("Open ") && error.contains("once"));
        }
        assert!(!root.join("versions").exists());
    });
}

#[test]
fn version_failures_leave_the_previous_setup_untouched() {
    launcher::with_test_home("version-failure", |_| {
        let (plan, doc) = plan_for(LauncherKind::Official, true);
        let root = paths::default_minecraft_dir().unwrap();
        fs::create_dir_all(&root).unwrap();
        let store = paths::minecraft_launcher_profiles_file().unwrap();
        fs::write(&store, STORE).unwrap();
        let data = paths::app_support_dir(APP_SUPPORT_NAME).unwrap();
        let state = data.join("state.json");
        let before = fs::read(&state).unwrap();

        let dns = "The server address could not be found.";
        let list_error = "Minecraft version list from Mojang. Check your connection and try again.";
        let file_error =
            "Minecraft 26.3 version file from Mojang. Check your connection and try again.";
        for (index, file, message) in [
            (Err(dns), None, list_error),
            (Ok(br#"{"versions":[]}"#.to_vec()), None, "26.3"),
            (Ok(version_manifest()), Some(Err(dns)), file_error),
            (Ok(version_manifest()), Some(Err("HTTP 503")), file_error),
            (Ok(version_manifest()), Some(Ok(b"{}".to_vec())), "SHA-1"),
        ] {
            let error = install(&plan, &doc, |url, _, _| match url {
                MANIFEST => index.clone().map_err(String::from),
                VERSION => file.clone().unwrap().map_err(String::from),
                _ => panic!("unexpected download: {url}"),
            })
            .unwrap_err();
            assert!(error.contains(message), "{error}");
            assert!(!error.contains(dns), "{error}");
            // Only a version that Mojang does not list is not a download problem.
            let expected = (message != "26.3").then_some("mojang_download_failed");
            assert_eq!(Problem::from(error).code.as_deref(), expected);
            assert_eq!(fs::read(&state).unwrap(), before);
            assert_eq!(fs::read_to_string(&store).unwrap(), STORE);
            assert!(!data.join("instances").exists());
            assert!(!root.join("versions").exists());
        }
    });
}
