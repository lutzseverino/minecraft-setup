use std::io;

use serde::Serialize;

// Problems the app explains in the player's language. The frontend looks for
// `errors.<code>`; the attestation codes of the protocol share that space.
pub const ADDRESS_NOT_FOUND: &str = "address_not_found";
pub const NO_CONNECTION: &str = "no_connection";
pub const NO_SETUP: &str = "no_setup";
pub const SETUP_UNREACHABLE: &str = "setup_unreachable";
pub const LAUNCHER_NOT_OPENED: &str = "launcher_not_opened";
pub const DOWNLOAD_FAILED: &str = "download_failed";
pub const MOJANG_DOWNLOAD_FAILED: &str = "mojang_download_failed";
pub const FILES_IN_USE: &str = "files_in_use";
pub const CHALLENGE_INVALID: &str = "challenge_invalid";

// Never part of a path, address or message.
const MARK: char = '\u{1}';

/// Backend errors are strings that callers may wrap in more context. A code
/// travels inside the string until `Problem` separates it at the command.
pub fn coded(code: &str, message: impl std::fmt::Display) -> String {
    format!("{MARK}{code}{MARK}{message}")
}

/// Windows refuses to move or replace a file that a running game keeps open.
pub fn file_error(error: &io::Error, message: String) -> String {
    if cfg!(windows) && is_in_use(error.raw_os_error()) {
        coded(FILES_IN_USE, message)
    } else {
        message
    }
}

// ERROR_ACCESS_DENIED, ERROR_SHARING_VIOLATION and ERROR_LOCK_VIOLATION.
fn is_in_use(windows_error: Option<i32>) -> bool {
    matches!(windows_error, Some(5 | 32 | 33))
}

/// What a command returns to the frontend when it fails.
#[derive(Debug, Serialize)]
pub struct Problem {
    pub code: Option<String>,
    pub message: String,
}

impl From<String> for Problem {
    fn from(message: String) -> Self {
        let mut parts = message.split(MARK);
        let mut text = parts.next().unwrap_or_default().to_string();
        let mut code = None;
        while let (Some(found), Some(rest)) = (parts.next(), parts.next()) {
            code.get_or_insert_with(|| found.to_string());
            text.push_str(rest);
        }
        Self {
            code,
            message: text,
        }
    }
}

impl From<&str> for Problem {
    fn from(message: &str) -> Self {
        message.to_string().into()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_code_survives_added_context_and_leaves_the_message_readable() {
        let inner = coded(NO_CONNECTION, "Could not reach it.");
        let problem = Problem::from(format!("Could not load profile a: {inner}"));
        assert_eq!(problem.code.as_deref(), Some("no_connection"));
        assert_eq!(
            problem.message,
            "Could not load profile a: Could not reach it."
        );

        let plain = Problem::from("Something else.");
        assert_eq!(plain.code, None);
        assert_eq!(plain.message, "Something else.");
    }

    #[test]
    fn recognizes_the_windows_errors_of_an_open_file() {
        for code in [5, 32, 33] {
            assert!(is_in_use(Some(code)));
        }
        assert!(!is_in_use(Some(2)));
        assert!(!is_in_use(None));
    }

    #[cfg(windows)]
    #[test]
    fn a_mod_held_open_by_the_game_asks_to_close_minecraft() {
        use std::os::windows::fs::OpenOptionsExt;

        let mods = std::env::temp_dir().join(format!("msm-open-mod-{}", std::process::id()));
        std::fs::create_dir_all(&mods).unwrap();
        let (open, backup) = (mods.join("open.jar"), mods.join("0.old"));
        std::fs::write(&open, "mod").unwrap();
        // Java shares reading and writing, but not moving or deleting.
        let game = std::fs::OpenOptions::new()
            .read(true)
            .share_mode(1 | 2)
            .open(&open)
            .unwrap();
        let error = crate::system::atomic_file::replace_file(&open, &backup, "mod").unwrap_err();
        assert_eq!(Problem::from(error).code.as_deref(), Some(FILES_IN_USE));
        drop(game);
        std::fs::remove_dir_all(mods).unwrap();
    }
}
