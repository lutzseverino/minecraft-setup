use serde::{Deserialize, Serialize};
use std::fs;
use std::path::{Path, PathBuf};

use serde_json::{Map, Value};
use time::format_description::well_known::Rfc3339;
use time::OffsetDateTime;

use crate::commands::{InstallPlan, LauncherKind};
use crate::minecraft::version;
use crate::system::paths;
use crate::system::{atomic_file, path_safety, problem};

use super::{LauncherProfileAction, LauncherProfileResult, LauncherProfileValidation};

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PendingProfile {
    launcher: LauncherKind,
    profile_id: String,
    previous: Option<Map<String, Value>>,
    written: Map<String, Value>,
}

impl PendingProfile {
    pub fn undo(&self) -> Result<(), String> {
        let path = paths::minecraft_launcher_profiles_file()?;
        path_safety::reject_symlink(&path, "launcher profiles file")?;
        let original = read_launcher_profiles(&path)?;
        let mut root = original.clone();
        let profiles = profiles_object_mut(&mut root)?;
        let Some(current) = profiles
            .get_mut(&self.profile_id)
            .and_then(Value::as_object_mut)
        else {
            return atomic_file::sync_parent(&path);
        };
        let mut changed = false;
        for (key, installed) in &self.written {
            if current.get(key) != Some(installed) {
                continue;
            }
            if let Some(old) = self.previous.as_ref().and_then(|p| p.get(key)) {
                current.insert(key.clone(), old.clone());
            } else {
                current.remove(key);
            }
            changed = true;
        }
        if changed {
            // Launchers can stamp a newly created entry before recovery runs.
            if self.previous.is_none() && current.keys().all(|key| key == "lastUsed") {
                profiles.remove(&self.profile_id);
            }
            return publish_if_unchanged(&original, prepare_launcher_profiles(&path, &root)?);
        }
        atomic_file::sync_parent(&path)
    }
}

pub struct PreparedProfile {
    pub pending: Option<PendingProfile>,
    update: Option<(Value, atomic_file::PreparedWrite)>,
    result: LauncherProfileResult,
}

impl PreparedProfile {
    pub fn apply(self) -> Result<LauncherProfileResult, String> {
        if let Some((original, write)) = self.update {
            publish_if_unchanged(&original, write)?;
        }
        Ok(self.result)
    }
}

fn publish_if_unchanged(original: &Value, write: atomic_file::PreparedWrite) -> Result<(), String> {
    let path = paths::minecraft_launcher_profiles_file()?;
    if &read_launcher_profiles(&path)? != original {
        return Err(
            "Launcher profiles changed during setup. Close the launcher and try again.".into(),
        );
    }
    write.publish()
}

pub fn prepare_profile(
    plan: &InstallPlan,
    game_dir: &Path,
    profile_id: &str,
    launcher_name: &str,
) -> Result<PreparedProfile, String> {
    validate_profile_prerequisites(plan, launcher_name)?;
    let path = paths::minecraft_launcher_profiles_file()?;
    path_safety::reject_symlink(&path, "launcher profiles file")?;
    let original = read_launcher_profiles(&path)?;
    let mut root = original.clone();
    let profiles = profiles_object_mut(&mut root)?;
    let version_id = version::installed_version_id(plan);
    let previous = profiles
        .get(profile_id)
        .map(|p| p.as_object().cloned().ok_or("Invalid launcher profile."))
        .transpose()?;
    let mut next = previous.clone().unwrap_or_default();
    let mut written = Map::from_iter([
        (
            "gameDir".into(),
            Value::String(game_dir.display().to_string()),
        ),
        ("lastVersionId".into(), Value::String(version_id.clone())),
        (
            "name".into(),
            Value::String(plan.launcher_profile_name.clone()),
        ),
        ("type".into(), Value::String("custom".into())),
    ]);
    if !next.get("created").is_some_and(Value::is_string) {
        written.insert("created".into(), Value::String(current_timestamp()));
    }
    if !next.get("icon").is_some_and(Value::is_string) {
        written.insert("icon".into(), Value::String("Grass".into()));
    }
    written.retain(|key, value| next.get(key) != Some(value));
    let (action, backup_path, pending, update) = if written.is_empty() {
        (LauncherProfileAction::Unchanged, None, None, None)
    } else {
        let action = if previous.is_some() {
            LauncherProfileAction::Updated
        } else {
            LauncherProfileAction::Created
        };
        next.extend(written.clone());
        profiles.insert(profile_id.into(), Value::Object(next));
        let pending = PendingProfile {
            launcher: plan.launcher,
            profile_id: profile_id.into(),
            previous,
            written,
        };
        let backup = backup_launcher_profiles(&path)?;
        let write = prepare_launcher_profiles(&path, &root)?;
        (action, Some(backup), Some(pending), Some((original, write)))
    };
    Ok(PreparedProfile {
        pending,
        update,
        result: LauncherProfileResult {
            profile_id: profile_id.to_string(),
            launcher_profiles_path: Some(path),
            backup_path,
            game_dir: game_dir.to_path_buf(),
            version_id,
            log: vec![profile_log_line(&action, launcher_name)],
            action,
        },
    })
}

pub fn validate_profile(
    plan: &InstallPlan,
    game_dir: &Path,
    profile_id: &str,
) -> Result<LauncherProfileValidation, String> {
    let launcher_profiles_path = paths::minecraft_launcher_profiles_file()?;
    let version_id = version::installed_version_id(plan);
    let version_exists = paths::minecraft_version_file(&version_id)?.is_file();
    let launcher_profiles_exists = launcher_profiles_path.is_file();
    let root = if launcher_profiles_exists {
        read_launcher_profiles(&launcher_profiles_path).ok()
    } else {
        None
    };
    let profile = root
        .as_ref()
        .and_then(|value| value.get("profiles"))
        .and_then(Value::as_object)
        .and_then(|profiles| profiles.get(profile_id));
    let expected_game_dir = game_dir.display().to_string();
    let profile_exists = profile.is_some();
    let game_dir_matches = profile
        .and_then(|value| value.get("gameDir"))
        .and_then(Value::as_str)
        == Some(expected_game_dir.as_str());
    let version_matches = profile
        .and_then(|value| value.get("lastVersionId"))
        .and_then(Value::as_str)
        == Some(version_id.as_str());

    Ok(LauncherProfileValidation {
        required: true,
        launcher_profiles_path: Some(launcher_profiles_path),
        launcher_profiles_exists,
        version_exists,
        profile_exists,
        game_dir_matches,
        version_matches,
        profile_id: profile_id.to_string(),
        expected_game_dir: game_dir.to_path_buf(),
        expected_version_id: version_id,
    })
}

fn validate_profile_prerequisites(plan: &InstallPlan, launcher_name: &str) -> Result<(), String> {
    validate_launcher_profiles_file(launcher_name)?;

    let version_id = version::installed_version_id(plan);
    let version_path = paths::minecraft_version_file(&version_id)?;
    if !version_path.is_file() {
        return Err(format!(
            "{} is missing its version file. Run setup again to restore it.",
            version::version_label(plan)
        ));
    }

    Ok(())
}

pub fn validate_launcher_profiles_file(launcher_name: &str) -> Result<(), String> {
    let launcher_profiles_path = paths::minecraft_launcher_profiles_file()?;
    if !launcher_profiles_path.is_file() {
        return Err(problem::coded(
            problem::LAUNCHER_NOT_OPENED,
            format!(
                "Could not find launcher profiles at {}. Open {launcher_name} once, then try again.",
                launcher_profiles_path.display()
            ),
        ));
    }

    Ok(())
}

pub(super) fn read_launcher_profiles(path: &Path) -> Result<Value, String> {
    let contents = fs::read_to_string(path).map_err(|error| {
        let message = format!(
            "Could not read launcher profiles at {}: {error}",
            path.display()
        );
        if error.kind() == std::io::ErrorKind::NotFound {
            problem::coded(problem::LAUNCHER_NOT_OPENED, message)
        } else {
            message
        }
    })?;

    serde_json::from_str(&contents).map_err(|error| {
        format!(
            "Could not parse launcher profiles at {}: {error}",
            path.display()
        )
    })
}

pub(super) fn profiles_object_mut(root: &mut Value) -> Result<&mut Map<String, Value>, String> {
    let object = root
        .as_object_mut()
        .ok_or_else(|| "Launcher profiles file is not a JSON object.".to_string())?;
    let profiles = object
        .entry("profiles")
        .or_insert_with(|| Value::Object(Map::new()));

    profiles
        .as_object_mut()
        .ok_or_else(|| "Launcher profiles entry is not a JSON object.".to_string())
}

fn backup_launcher_profiles(path: &Path) -> Result<PathBuf, String> {
    path_safety::reject_symlink(path, "launcher profiles file")?;
    let backup_path = path.with_file_name(format!(
        "launcher_profiles.minecraft-setup-manager-{}.json.bak",
        backup_timestamp()
    ));

    let bytes = fs::read(path).map_err(|e| format!("Could not read launcher profiles: {e}"))?;
    atomic_file::write(&backup_path, &bytes, "launcher profiles backup")?;
    Ok(backup_path)
}

fn prepare_launcher_profiles(
    path: &Path,
    root: &Value,
) -> Result<atomic_file::PreparedWrite, String> {
    let json = serde_json::to_string_pretty(root)
        .map_err(|error| format!("Could not prepare launcher profiles: {error}"))?;
    atomic_file::prepare(
        path,
        format!("{json}\n").as_bytes(),
        "launcher profiles file",
    )
}

fn profile_log_line(action: &LauncherProfileAction, launcher_name: &str) -> String {
    match action {
        LauncherProfileAction::Created => format!("Created the {launcher_name} profile."),
        LauncherProfileAction::Updated => format!("Updated the {launcher_name} profile."),
        LauncherProfileAction::Unchanged => {
            format!("{launcher_name} profile was already ready.")
        }
    }
}

fn current_timestamp() -> String {
    OffsetDateTime::now_utc()
        .format(&Rfc3339)
        .unwrap_or_else(|_| "1970-01-01T00:00:00Z".to_string())
}

fn backup_timestamp() -> String {
    current_timestamp().replace([':', '-', '.', 'Z'], "")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_launcher_without_profiles_has_not_been_opened() {
        crate::launcher::with_test_home("unopened", |_| {
            let error = validate_launcher_profiles_file("Minecraft Launcher").unwrap_err();
            let code = problem::Problem::from(error).code;
            assert_eq!(code.as_deref(), Some(problem::LAUNCHER_NOT_OPENED));
        });
    }
}
