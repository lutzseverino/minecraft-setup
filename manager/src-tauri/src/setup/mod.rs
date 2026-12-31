pub mod files;
#[cfg(test)]
mod interruptions;
#[cfg(test)]
mod versions;

use crate::app_state::{self, InstalledResourceSnapshot};
use crate::commands::InstallPlan;
use crate::launcher::{self, LauncherProfileResult, LauncherProfileValidation};
use crate::manifest::fetch::CheckedManifest;
use crate::manifest::schema::SetupManifest;
use crate::minecraft::fabric_installer::{self, LoaderInstallResult};
use crate::minecraft::local_install::{self, LocalInstallResult, LocalValidationResult};
use crate::minecraft::managed_resources::{
    self, ManagedResourceAction, ManagedResourcesValidation,
};
use crate::minecraft::servers_dat::{self, ServerEntryResult, ServerEntryValidation};
use crate::system::{path_safety, paths, problem::Problem, APP_SUPPORT_NAME};
use files::Staging;
use serde::{Deserialize, Serialize};
use std::fs::{self, File};
use std::path::PathBuf;

#[derive(Debug, Clone)]
pub struct ClientSetupResult {
    pub loader_install: LoaderInstallResult,
    pub local_install: LocalInstallResult,
    pub server_entry: ServerEntryResult,
    pub launcher_profile: LauncherProfileResult,
}

#[derive(Debug, Clone)]
pub struct ClientSetupValidation {
    pub local_install: LocalValidationResult,
    pub server_entry: ServerEntryValidation,
    pub managed_resources: ManagedResourcesValidation,
    pub launcher_profile: LauncherProfileValidation,
}

#[derive(Debug, Clone, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Pending {
    game_dir: PathBuf,
    changes: Vec<files::Change>,
    profile: Option<launcher::PendingProfile>,
}

fn try_lock() -> Result<Option<File>, String> {
    let root = paths::app_support_dir(APP_SUPPORT_NAME)?;
    path_safety::reject_symlink(&root, "app data folder")?;
    fs::create_dir_all(&root).map_err(|e| format!("Could not create the app data folder: {e}"))?;
    let path = path_safety::safe_child_path(&root, "setup.lock", "setup lock")?;
    let file = File::options()
        .create(true)
        .truncate(false)
        .write(true)
        .open(path)
        .map_err(|e| format!("Could not open the setup lock: {e}"))?;
    match file.try_lock() {
        Ok(()) => Ok(Some(file)),
        Err(fs::TryLockError::WouldBlock) => Ok(None),
        Err(fs::TryLockError::Error(error)) => Err(format!("Could not lock setup: {error}")),
    }
}

pub fn lock() -> Result<File, String> {
    try_lock()?
        .ok_or_else(|| "Setup is running in another window. Try again when it finishes.".into())
}

pub fn recover_at_startup() -> Result<(), String> {
    if let Some(_lock) = try_lock()? {
        // This text goes to a system dialog, which has no use for a code.
        recover().map_err(|error| Problem::from(error).message)?;
    }
    Ok(())
}

pub fn lock_and_recover() -> Result<File, String> {
    let lock = lock()?;
    recover()?;
    Ok(lock)
}

fn recover() -> Result<(), String> {
    undo_pending().map_err(|error| format!("Could not finish restoring setup. Close Minecraft and the launcher, free some disk space and open the manager again. {error}"))
}

fn undo_pending() -> Result<(), String> {
    for (id, pending) in app_state::pending_setups()? {
        let game = pending.game_dir;
        let name = game
            .file_name()
            .and_then(|n| n.to_str())
            .ok_or("Missing game folder name.")?;
        if local_install::game_directory_path(&id, name)? != game {
            return Err("The saved game folder has moved.".into());
        }
        let staging = Staging {
            dir: files::setup_dir(&game)?,
            changes: pending.changes,
        };
        staging.undo(&game)?;
        if let Some(profile) = pending.profile {
            profile.undo()?;
            step()?;
        }
        step()?;
        app_state::set_pending(&id, None)?;
        let _ = fs::remove_dir_all(staging.dir);
    }
    Ok(())
}

pub fn install(
    plan: &InstallPlan,
    document: &CheckedManifest,
    get_version: impl Fn(&str, u64, &str) -> Result<Vec<u8>, String>,
) -> Result<Vec<String>, String> {
    launcher::validate_prerequisites(plan.launcher)?;
    crate::minecraft::version::ensure_base(&plan.minecraft_version, &get_version)?;
    let loader_install = fabric_installer::ensure_loader(plan, get_version)?;
    let game = local_install::game_directory_path(&plan.server_id, &plan.game_directory_name)?;
    let dir = files::setup_dir(&game)?;
    // A previous commit may still be waiting for its directory sync.
    app_state::sync_state_directory()?;
    let mut staging = Staging::begin(dir.clone())?;
    let mut result = run(plan, document, game, &mut staging, loader_install);
    match &mut result {
        Err(_) => recover()?,
        Ok(log) => {
            if let Err(error) = app_state::sync_state_directory() {
                log.push(format!("Setup was saved but the disk could not confirm it. Kept recovery files. {error}"));
                return result;
            }
        }
    }
    // Past the commit point, cleanup failures cannot fail setup.
    if step().is_ok() {
        let _ = fs::remove_dir_all(dir);
    }
    result
}

fn run(
    plan: &InstallPlan,
    document: &CheckedManifest,
    game: PathBuf,
    staging: &mut Staging,
    loader_install: LoaderInstallResult,
) -> Result<Vec<String>, String> {
    let manifest = &document.manifest;
    let resources = managed_resources::resolve_resources(plan, manifest)?;
    step()?;
    let local_install =
        local_install::prepare_local_install(plan, manifest, &resources, game, staging)?;
    let game = &local_install.game_dir;
    let server_entry =
        servers_dat::stage_server_entry(staging, game, manifest.server_entry.as_ref())?;
    let profile = launcher::prepare_profile(plan, game)?;
    let installed = installed_resources(manifest, &plan.profile, &local_install)?;
    let commit = app_state::prepare_installed_server(
        &plan.server_id,
        plan.launcher,
        &plan.profile,
        game.clone(),
        manifest,
        &document.manifest_fingerprint,
        installed,
    )?;
    staging.check()?;
    step()?;
    app_state::set_pending(
        &plan.server_id,
        Some(Pending {
            game_dir: game.clone(),
            changes: staging.changes.clone(),
            profile: profile.pending.clone(),
        }),
    )?;
    step()?;
    staging.swap()?;
    let launcher_profile = profile.apply()?;
    step()?;
    let validation = validate_resolved(plan, manifest, &resources)?;
    crate::commands::ensure_validation_passed(
        &crate::minecraft::validation::validate_client_setup(plan, &validation),
    )?;
    let result = ClientSetupResult {
        loader_install,
        local_install,
        server_entry,
        launcher_profile,
    };
    let log = crate::minecraft::install_log(plan, &result);
    step()?;
    app_state::record_installed_server(commit)?;
    Ok(log)
}

#[cfg(not(test))]
pub(crate) fn step() -> Result<(), String> {
    Ok(())
}

#[cfg(test)]
pub(crate) use interruptions::step;

pub fn validate_client(
    plan: &InstallPlan,
    manifest: &SetupManifest,
) -> Result<ClientSetupValidation, String> {
    let resources = managed_resources::resolve_resources(plan, manifest)?;
    validate_resolved(plan, manifest, &resources)
}

fn validate_resolved(
    plan: &InstallPlan,
    manifest: &SetupManifest,
    resources: &[managed_resources::ResolvedManagedResource],
) -> Result<ClientSetupValidation, String> {
    let local_install = local_install::validate_local_install(plan, manifest)?;
    let managed_resources =
        managed_resources::validate_plan_resources(resources, &local_install.game_dir)?;
    let server_entry = servers_dat::validate_server_entry(
        &local_install.game_dir,
        manifest.server_entry.as_ref(),
    )?;
    let launcher_profile = launcher::validate_profile(plan, &local_install.game_dir)?;

    Ok(ClientSetupValidation {
        local_install,
        server_entry,
        managed_resources,
        launcher_profile,
    })
}

pub fn installed_resources(
    manifest: &SetupManifest,
    profile: &str,
    local_install: &LocalInstallResult,
) -> Result<Vec<InstalledResourceSnapshot>, String> {
    crate::manifest::selected_resources(manifest, profile)
        .into_iter()
        .map(|resource| {
            let result = local_install
                .resource_results
                .iter()
                .find(|result| {
                    result.resource_id == resource.id
                        && matches!(
                            result.action,
                            ManagedResourceAction::Downloaded | ManagedResourceAction::Verified
                        )
                })
                .ok_or_else(|| {
                    format!(
                        "Managed resource {} was not verified after setup.",
                        resource.id
                    )
                })?;
            let file_name = result.file_name.clone().ok_or_else(|| {
                format!(
                    "Managed resource {} has no installed file name.",
                    resource.id
                )
            })?;
            let hashes = result.hashes.clone().ok_or_else(|| {
                format!(
                    "Managed resource {} has no verified file hash.",
                    resource.id
                )
            })?;

            Ok(InstalledResourceSnapshot {
                id: resource.id.clone(),
                name: resource.name.clone(),
                target: resource.target.clone(),
                file_name: Some(file_name),
                source: resource.source.clone(),
                hashes,
            })
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use std::path::PathBuf;

    use super::*;
    use crate::manifest::schema::{
        ManifestInstall, ManifestLoader, ManifestLoaderKind, ManifestMinecraft,
        ManifestPerformanceProfile, ManifestResource, ManifestResourceHashes,
        ManifestResourceSource, ManifestResourceTarget, ManifestResourceType, ManifestServer,
    };
    use crate::minecraft::managed_resources::ManagedResourceResult;

    #[test]
    fn installed_state_uses_resolved_file_metadata() {
        let hashes = ManifestResourceHashes {
            sha512: Some("a".repeat(128)),
            sha256: None,
        };
        let local_install = LocalInstallResult {
            game_dir: PathBuf::from("game"),
            receipt_path: PathBuf::from("receipt"),
            resource_results: vec![ManagedResourceResult {
                resource_id: "fabric-api".to_string(),
                action: ManagedResourceAction::Downloaded,
                path: Some(PathBuf::from("game/mods/resolved.jar")),
                file_name: Some("resolved.jar".to_string()),
                hashes: Some(hashes.clone()),
            }],
            log: vec![],
        };

        let resources = installed_resources(&manifest(), "balanced", &local_install)
            .expect("build installed state");

        assert_eq!(resources[0].file_name.as_deref(), Some("resolved.jar"));
        assert_eq!(resources[0].hashes, hashes);
    }

    fn manifest() -> SetupManifest {
        SetupManifest {
            schema_version: 1,
            manifest_version: "1".to_string(),
            id: "example".to_string(),
            display_name: "Example".to_string(),
            server: ManifestServer {
                name: "Example".to_string(),
                address: "play.example.com".to_string(),
            },
            minecraft: ManifestMinecraft {
                version: "1.21.6".to_string(),
                loader: ManifestLoader {
                    kind: ManifestLoaderKind::Fabric,
                    version: Some("0.16.14".to_string()),
                },
            },
            install: ManifestInstall {
                game_directory_name: "Example".to_string(),
                launcher_profile_name: "Example".to_string(),
            },
            profiles: vec![ManifestPerformanceProfile {
                id: "balanced".to_string(),
                label: "Balanced".to_string(),
                recommended_memory_mb: 4096,
                includes_shaders: false,
            }],
            resources: vec![ManifestResource {
                id: "fabric-api".to_string(),
                name: "Fabric API".to_string(),
                resource_type: ManifestResourceType::Mod,
                target: ManifestResourceTarget::Mods,
                required: true,
                profiles: vec![],
                file_name: None,
                source: ManifestResourceSource::Modrinth {
                    project: "P7dR8mSH".to_string(),
                    version: "F5TVHWcE".to_string(),
                },
                hashes: ManifestResourceHashes::default(),
            }],
            server_entry: None,
        }
    }
}
