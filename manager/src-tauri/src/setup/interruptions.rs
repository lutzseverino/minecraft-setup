use std::cell::Cell;
use std::io::{Read, Write};
use std::net::{TcpListener, TcpStream};
use std::panic::catch_unwind;
use std::path::Path;

use serde_json::{json, Value};
use sha2::{Digest, Sha256};

use super::*;
use crate::commands::{get_install_plan, start_install, InstallPlanRequest, LauncherKind};
use crate::manifest::fetch::tests::fixture;

thread_local! {
    static EDIT_BEFORE_SWAP: Cell<Option<PathBuf>> = const { Cell::new(None) };
    static COUNT: Cell<usize> = const { Cell::new(0) };
    static STOP: Cell<(usize, bool)> = const { Cell::new((0, false)) };
}

pub(crate) fn step() -> Result<(), String> {
    if let Some(path) = EDIT_BEFORE_SWAP.take() {
        if app_state::pending_setups().unwrap().is_empty() {
            EDIT_BEFORE_SWAP.set(Some(path));
        } else {
            fs::write(path, "player edit").unwrap();
        }
    }
    let n = COUNT.get() + 1;
    COUNT.set(n);
    let (stop, crash) = STOP.get();
    if n == stop {
        STOP.set((0, false));
        if crash {
            // Unwind past the normal error handler and release the process lock.
            panic!("simulated crash");
        }
        return Err("simulated failure".into());
    }
    Ok(())
}

pub(super) fn interrupt<T, E: Into<Problem>>(
    at: usize,
    crash: bool,
    run: impl FnOnce() -> Result<T, E> + std::panic::UnwindSafe,
) {
    COUNT.set(0);
    STOP.set((at, crash));
    let outcome = catch_unwind(run);
    assert_eq!(STOP.get().0, 0, "missed step {at}");
    if crash {
        assert_eq!(
            outcome.err().unwrap().downcast_ref::<&str>(),
            Some(&"simulated crash")
        );
    } else {
        let problem: Problem = outcome.unwrap().err().unwrap().into();
        assert!(problem.message.contains("simulated failure"));
    }
}

fn read_json(path: &Path) -> Value {
    serde_json::from_slice(&fs::read(path).unwrap()).unwrap()
}

const FILES: [&str; 5] = [
    "config/shared.txt",
    "config/old.txt",
    "config/new.txt",
    "minecraft-setup-manager.json",
    "servers.dat",
];

#[derive(Debug, PartialEq)]
struct Snapshot {
    files: Vec<Option<Vec<u8>>>,
    launcher: Value,
    state: Value,
}

impl Snapshot {
    fn read(game: &Path) -> Self {
        Self {
            files: FILES
                .iter()
                .map(|name| {
                    let path = game.join(name);
                    path.try_exists().unwrap().then(|| fs::read(path).unwrap())
                })
                .collect(),
            launcher: read_json(&paths::minecraft_launcher_profiles_file().unwrap()),
            state: read_json(&state_path()),
        }
    }

    fn reset(&self, game: &Path) {
        for (name, bytes) in FILES.iter().zip(&self.files) {
            let path = game.join(name);
            if let Some(bytes) = bytes {
                fs::write(path, bytes).unwrap();
            } else if path.exists() {
                fs::remove_file(path).unwrap();
            }
        }
        fs::write(state_path(), self.state.to_string()).unwrap();
        fs::write(
            paths::minecraft_launcher_profiles_file().unwrap(),
            self.launcher.to_string(),
        )
        .unwrap();
    }

    fn assert_new(&self, game: &Path, id: &str) {
        let mut actual = Self::read(game);
        // Separate successful runs have fresh timestamps and NBT compound order.
        for (a, b) in [
            (
                &mut actual.state["servers"][0]["lastInstalledAt"],
                &self.state["servers"][0]["lastInstalledAt"],
            ),
            (
                &mut actual.launcher["profiles"][id]["created"],
                &self.launcher["profiles"][id]["created"],
            ),
        ] {
            assert!(a.is_string() && b.is_string());
            *a = b.clone();
        }
        let nbt = |s: &Snapshot| {
            fastnbt::from_bytes::<fastnbt::Value>(s.files[4].as_ref().unwrap()).unwrap()
        };
        assert_eq!(nbt(&actual), nbt(self));
        actual.files[4] = self.files[4].clone();
        assert_eq!(&actual, self);
    }
}

fn state_path() -> PathBuf {
    paths::app_support_dir(APP_SUPPORT_NAME)
        .unwrap()
        .join("state.json")
}

fn request(url: &str, name: &str) -> InstallPlanRequest {
    let mut manifest: Value = serde_json::from_slice(&fixture("shared-2026.11.1.json")).unwrap();
    manifest["minecraft"]["loader"] = json!({"kind":"none"});
    manifest["manifestVersion"] = json!(name);
    manifest["install"]["launcherProfileName"] = json!(name);
    manifest["serverEntry"]["name"] = json!(name);
    let resource = |id: &str| {
        json!({
            "id":id, "name":id, "resourceType":"config", "target":"config",
            "fileName":format!("{id}.txt"), "source":{"kind":"direct","url":format!("{url}/{name}")},
            "hashes":{"sha256":managed_resources::hex_digest(&Sha256::digest(name.as_bytes()))}
        })
    };
    manifest["resources"] = json!([resource("shared"), resource(name)]);
    let doc = CheckedManifest::parse(&serde_json::to_vec(&manifest).unwrap(), url).unwrap();
    let server = app_state::upsert_checked_server(url, std::slice::from_ref(&doc)).unwrap();
    InstallPlanRequest {
        server_id: server.id,
        manifest_fingerprint: doc.manifest_fingerprint,
        launcher: LauncherKind::Official,
        profile: if name == "old" { "baseline" } else { "visual" }.into(),
    }
}

fn scenario(
    switch: bool,
    test: impl FnOnce(&Path, &InstallPlanRequest, &Snapshot, &Snapshot, usize),
) {
    launcher::with_test_home("interrupted", |_| {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let address = listener.local_addr().unwrap();
        let server = std::thread::spawn(move || {
            for stream in listener.incoming() {
                let mut stream = stream.unwrap();
                let mut buf = [0; 2048];
                if stream.read(&mut buf).unwrap() == 0 {
                    break;
                }
                let body = if buf.starts_with(b"GET /old ") {
                    "old"
                } else {
                    "new"
                };
                write!(
                    stream,
                    "HTTP/1.1 200 OK\r\nContent-Length: 3\r\nConnection: close\r\n\r\n{body}"
                )
                .unwrap();
            }
        });
        let version = paths::minecraft_version_file("26.3").unwrap();
        fs::create_dir_all(version.parent().unwrap()).unwrap();
        fs::write(version, "{}").unwrap();
        fs::write(
            paths::minecraft_launcher_profiles_file().unwrap(),
            r#"{"profiles":{"other":{"name":"keep"}},"version":6}"#,
        )
        .unwrap();
        let url = format!("http://{address}");
        if switch {
            start_install(request(&url, "old")).unwrap();
        }
        let request = request(&url, "new");
        let game = local_install::game_directory_path(&request.server_id, "MaresmeMC").unwrap();
        let old = Snapshot::read(&game);
        COUNT.set(0);
        start_install(request.clone()).unwrap();
        let steps = COUNT.get();
        let new = Snapshot::read(&game);
        assert_eq!(new.files[0].as_deref(), Some(b"new".as_slice()));
        assert!(new.files[1].is_none());
        assert_eq!(new.files[2].as_deref(), Some(b"new".as_slice()));
        assert_ne!(old.files[3], new.files[3]);
        assert_ne!(old.files[4], new.files[4]);
        assert_eq!(new.launcher["profiles"][&request.server_id]["name"], "new");
        assert!(new.state["servers"][0].get("pending").is_none());
        old.reset(&game);
        test(&game, &request, &old, &new, steps);
        drop(TcpStream::connect(address).unwrap());
        server.join().unwrap();
    });
}

fn exercise(switch: bool) {
    scenario(switch, |game, request, old, new, steps| {
        let install = || start_install(request.clone());
        let retry = || {
            assert_eq!(Snapshot::read(game), *old);
            install().unwrap();
            new.assert_new(game, &request.server_id);
            assert!(!files::setup_dir(game).unwrap().exists());
            old.reset(game);
        };
        for at in 1..steps {
            interrupt(at, false, install);
            retry();
            interrupt(at, true, install);
            drop(lock_and_recover().unwrap());
            retry();
        }
        // A cleanup error after publication is still a successful setup.
        COUNT.set(0);
        STOP.set((steps, false));
        install().unwrap();
        new.assert_new(game, &request.server_id);
        assert!(files::setup_dir(game).unwrap().exists());
        old.reset(game);

        // A crash after publication must retain the new setup.
        interrupt(steps, true, install);
        drop(lock_and_recover().unwrap());
        new.assert_new(game, &request.server_id);
        install().unwrap();
        new.assert_new(game, &request.server_id);
        old.reset(game);

        interrupt(steps - 1, true, install);
        COUNT.set(0);
        drop(lock_and_recover().unwrap());
        let undo_steps = COUNT.get();
        assert!(undo_steps > 0);
        for at in 1..=undo_steps {
            for crash in [false, true] {
                interrupt(steps - 1, true, install);
                interrupt(at, crash, lock_and_recover);
                assert!(!app_state::pending_setups().unwrap().is_empty());
                get_install_plan(request.clone()).unwrap();
                retry();
            }
        }
    });
}

#[test]
fn first_setup_recovers_at_every_step() {
    exercise(false);
}

#[test]
fn switch_recovers_at_every_step() {
    exercise(true);
}

#[test]
fn async_install_downloads_and_publishes_the_same_setup() {
    scenario(false, |game, request, _, new, _| {
        let install = crate::commands::network::start_install(request.clone());
        tauri::async_runtime::block_on(install).unwrap();
        new.assert_new(game, &request.server_id);
    });
}

#[test]
fn recovery_waits_for_the_running_window_and_preserves_later_edits() {
    scenario(true, |game, request, old, _, steps| {
        interrupt(steps - 1, true, || start_install(request.clone()));
        let guard = lock().unwrap();
        let pending = Snapshot::read(game);
        recover_at_startup().unwrap();
        assert!(lock_and_recover().unwrap_err().contains("another window"));
        let other = request.clone();
        std::thread::spawn(move || {
            assert_eq!(crate::commands::list_saved_servers().unwrap().len(), 1);
            assert!(start_install(other)
                .unwrap_err()
                .message
                .contains("another window"));
        })
        .join()
        .unwrap();
        assert_eq!(Snapshot::read(game), pending);
        drop(guard);

        let path = paths::minecraft_launcher_profiles_file().unwrap();
        let mut root = pending.launcher;
        let id = &request.server_id;
        root["profiles"][id]["javaArgs"] = json!("-Xmx8G");
        root["profiles"]["other"]["name"] = json!("edited");
        root["settings"] = json!({"changed":true});
        fs::write(&path, root.to_string()).unwrap();
        for name in [FILES[0], FILES[4]] {
            fs::write(game.join(name), "edited").unwrap();
        }
        drop(lock_and_recover().unwrap());
        root["profiles"][id]["name"] = json!("old");
        assert_eq!(read_json(&path), root);
        for name in [FILES[0], FILES[4]] {
            assert_eq!(fs::read(game.join(name)).unwrap(), b"edited");
        }
        assert_eq!(read_json(&state_path()), old.state);
    });
}

#[test]
fn blocked_recovery_keeps_pending_and_retries_before_validation() {
    scenario(false, |game, request, old, _, steps| {
        interrupt(steps - 1, true, || start_install(request.clone()));
        let path = paths::minecraft_launcher_profiles_file().unwrap();
        let mut launcher = read_json(&path);
        fs::write(&path, "incomplete launcher JSON").unwrap();
        let message = recover_at_startup().unwrap_err();
        for advice in ["Close Minecraft", "disk space", "open the manager again"] {
            assert!(message.contains(advice));
        }
        assert!(!app_state::pending_setups().unwrap().is_empty());

        // The player edited a field we set and added another to our new entry.
        let id = &request.server_id;
        launcher["profiles"][id]["name"] = json!("My setup");
        launcher["profiles"][id]["javaArgs"] = json!("-Xmx8G");
        fs::write(&path, launcher.to_string()).unwrap();
        crate::commands::validate_installation(request.clone()).unwrap();
        let restored = Snapshot::read(game);
        assert_eq!(restored.state, old.state);
        assert_eq!(restored.files, old.files);
        assert_eq!(
            restored.launcher["profiles"][id],
            json!({"name":"My setup", "javaArgs":"-Xmx8G"})
        );
    });
}

#[test]
fn edits_after_the_ownership_check_survive_the_swap() {
    scenario(true, |game, request, old, _, _| {
        // Exercise both an update and a removal after other files have moved.
        for index in [0, 1] {
            EDIT_BEFORE_SWAP.set(Some(game.join(FILES[index])));
            let error = start_install(request.clone()).unwrap_err();
            assert!(error.message.contains("changed during setup"));
            let mut restored = Snapshot::read(game);
            assert_eq!(
                restored.files[index].as_deref(),
                Some(b"player edit".as_slice())
            );
            restored.files[index] = old.files[index].clone();
            assert_eq!(&restored, old);
            old.reset(game);
        }
    });
}

#[test]
fn sklauncher_last_used_does_not_keep_a_new_profile_alive() {
    scenario(false, |game, request, old, _, steps| {
        fs::create_dir_all(paths::default_minecraft_dir().unwrap().join("sklauncher")).unwrap();
        let mut sk = request.clone();
        sk.launcher = LauncherKind::Sklauncher;
        interrupt(steps - 1, true, || start_install(sk));
        let path = paths::minecraft_launcher_profiles_file().unwrap();
        let mut root = read_json(&path);
        let entry = root["profiles"]
            .as_object_mut()
            .unwrap()
            .values_mut()
            .find(|entry| entry["name"] == "new")
            .unwrap();
        entry["lastUsed"] = json!("2026-12-01T10:00:00Z");
        fs::write(path, root.to_string()).unwrap();
        drop(lock_and_recover().unwrap());
        assert_eq!(&Snapshot::read(game), old);
    });
}
