use std::collections::HashSet;
use std::fs;
use std::io::Read;
use std::path::{Path, PathBuf};

use sha2::{Digest, Sha256, Sha512};

use crate::commands::{
    InstallPlan, SetupActionIntent, SetupActionKind, SetupActionStatus, SetupActionTarget,
};
use crate::http_client;
use crate::manifest::schema::{
    ManifestResource, ManifestResourceHashes, ManifestResourceSource, ManifestResourceTarget,
    SetupManifest,
};
use crate::minecraft::modrinth;
use crate::setup::{files::Staging, step};
use crate::system::problem;

const MAX_RESOURCE_BYTES: u64 = 512 * 1024 * 1024;
const MAX_TOTAL_RESOURCE_BYTES: u64 = 2 * 1024 * 1024 * 1024;

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ManagedResourceAction {
    Downloaded,
    Verified,
    Removed,
    Missing,
    KeptCurrent,
    SkippedModified,
    SkippedNoFileName,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ManagedResourceResult {
    pub resource_id: String,
    pub action: ManagedResourceAction,
    pub path: Option<PathBuf>,
    pub file_name: Option<String>,
    pub hashes: Option<ManifestResourceHashes>,
}

#[derive(Debug, Clone)]
pub struct ManagedResourcesValidation {
    pub expected: usize,
    pub valid: usize,
    pub issues: Vec<String>,
}

#[derive(Debug)]
pub struct ResolvedManagedResource {
    resource_id: String,
    target: SetupActionTarget,
    url: String,
    file_name: String,
    hashes: ManifestResourceHashes,
    size: Option<u64>,
}

pub fn stage_resources(
    plan: &InstallPlan,
    resources: &[ResolvedManagedResource],
    game_dir: &Path,
    staging: &mut Staging,
) -> Result<Vec<ManagedResourceResult>, String> {
    let known_total = resources
        .iter()
        .filter_map(|resource| resource.size)
        .try_fold(0_u64, |total, size| total.checked_add(size))
        .ok_or_else(|| "The setup download size is too large.".to_string())?;
    if known_total > MAX_TOTAL_RESOURCE_BYTES {
        return Err("The setup requests more than 2 GB of downloads.".to_string());
    }

    let mut results = Vec::with_capacity(resources.len());
    let mut downloads = Vec::new();
    for resource in resources {
        let path = managed_file_path(game_dir, resource.target, &resource.file_name)?;
        let action = if path.is_file() && file_matches_hashes(&path, &resource.hashes)? {
            ManagedResourceAction::Verified
        } else {
            let old = if path.exists() {
                let unowned = || {
                    format!("Cannot update {} because {} was changed or is not owned by this app. Move the file aside and try again.", resource.resource_id, path.display())
                };
                let previous = previous_hashes(plan, resource).ok_or_else(unowned)?;
                if !path.is_file() || !file_matches_hashes(&path, previous)? {
                    return Err(unowned());
                }
                Some(previous.clone())
            } else {
                None
            };
            let staged = staging.add(&path, old, Some(resource.hashes.clone()));
            downloads.push((resource, staged));
            ManagedResourceAction::Downloaded
        };
        results.push(ManagedResourceResult {
            resource_id: resource.resource_id.clone(),
            action,
            path: Some(path),
            file_name: Some(resource.file_name.clone()),
            hashes: Some(resource.hashes.clone()),
        });
    }
    let mut remaining = MAX_TOTAL_RESOURCE_BYTES;
    for (resource, staged) in downloads {
        if remaining == 0 {
            return Err("The setup requests more than 2 GB of downloads.".to_string());
        }
        remaining -= http_client::download_to_path(
            &resource.url,
            &staged,
            MAX_RESOURCE_BYTES.min(remaining),
            "setup resource",
        )?;
        if !file_matches_hashes(&staged, &resource.hashes)? {
            return Err(problem::coded(
                problem::DOWNLOAD_FAILED,
                format!(
                    "Downloaded resource {} did not match its expected hash.",
                    resource.resource_id
                ),
            ));
        }
        step()?;
    }
    let protected_paths = results
        .iter()
        .filter_map(|result| result.path.clone())
        .collect::<HashSet<_>>();
    results.extend(stage_removals(plan, game_dir, &protected_paths, staging)?);

    Ok(results)
}

pub fn validate_plan_resources(
    resources: &[ResolvedManagedResource],
    game_dir: &Path,
) -> Result<ManagedResourcesValidation, String> {
    let mut valid = 0;
    let mut issues = Vec::new();

    for resource in resources {
        let path = managed_file_path(game_dir, resource.target, &resource.file_name)?;
        if !path.is_file() {
            issues.push(format!("{} is missing.", resource.file_name));
            continue;
        }
        if !file_matches_hashes(&path, &resource.hashes)? {
            issues.push(format!(
                "{} does not match its expected hash.",
                resource.file_name
            ));
            continue;
        }
        valid += 1;
    }

    Ok(ManagedResourcesValidation {
        expected: resources.len(),
        valid,
        issues,
    })
}

pub fn resolve_resources(
    plan: &InstallPlan,
    manifest: &SetupManifest,
) -> Result<Vec<ResolvedManagedResource>, String> {
    let resources = manifest
        .resources
        .iter()
        .filter(|resource| {
            plan.actions.iter().any(|action| {
                matches!(action.kind, SetupActionKind::SyncResource)
                    && matches!(
                        action.intent,
                        SetupActionIntent::Add
                            | SetupActionIntent::Update
                            | SetupActionIntent::Verify
                    )
                    && matches!(action.status, SetupActionStatus::Ready)
                    && action.resource_id.as_deref() == Some(resource.id.as_str())
            })
        })
        .map(|resource| resolve_resource(resource, plan))
        .collect::<Result<Vec<_>, _>>()?;
    validate_unique_destinations(&resources)?;
    Ok(resources)
}

fn resolve_resource(
    resource: &ManifestResource,
    plan: &InstallPlan,
) -> Result<ResolvedManagedResource, String> {
    let target = setup_action_target(resource.target.clone());
    match &resource.source {
        ManifestResourceSource::Direct { url } => Ok(ResolvedManagedResource {
            resource_id: resource.id.clone(),
            target,
            url: url.clone(),
            file_name: managed_file_name(resource)
                .ok_or_else(|| format!("Direct resource {} has no safe file name.", resource.id))?,
            hashes: resource.hashes.clone(),
            size: None,
        }),
        ManifestResourceSource::Modrinth { .. } => {
            let resolved = modrinth::resolve_resource(resource, plan)?;
            Ok(ResolvedManagedResource {
                resource_id: resource.id.clone(),
                target,
                url: resolved.url,
                file_name: resolved.file_name,
                hashes: resolved.hashes,
                size: Some(resolved.size),
            })
        }
    }
}

fn validate_unique_destinations(resources: &[ResolvedManagedResource]) -> Result<(), String> {
    let mut destinations = HashSet::new();
    for resource in resources {
        if !destinations.insert((resource.target, resource.file_name.to_lowercase())) {
            return Err(format!(
                "More than one selected resource resolves to {}/{}.",
                target_dir_name(resource.target),
                resource.file_name
            ));
        }
    }
    Ok(())
}

fn previous_hashes<'a>(
    plan: &'a InstallPlan,
    resource: &ResolvedManagedResource,
) -> Option<&'a ManifestResourceHashes> {
    plan.actions.iter().find_map(|action| {
        (matches!(action.kind, SetupActionKind::RemoveResource)
            && matches!(action.status, SetupActionStatus::Ready)
            && action.resource_id.as_deref() == Some(resource.resource_id.as_str())
            && action.target == Some(resource.target)
            && action.file_name.as_deref() == Some(resource.file_name.as_str()))
        .then_some(action.expected_hashes.as_ref())
        .flatten()
    })
}

fn stage_removals(
    plan: &InstallPlan,
    game_dir: &Path,
    protected_paths: &HashSet<PathBuf>,
    staging: &mut Staging,
) -> Result<Vec<ManagedResourceResult>, String> {
    plan.actions
        .iter()
        .filter(|action| matches!(action.kind, SetupActionKind::RemoveResource))
        .filter(|action| matches!(action.status, SetupActionStatus::Ready))
        .map(|action| {
            let resource_id = action.resource_id.clone().ok_or_else(|| {
                "A managed resource removal is missing its resource id.".to_string()
            })?;
            let Some(file_name) = &action.file_name else {
                return Ok(ManagedResourceResult {
                    resource_id,
                    action: ManagedResourceAction::SkippedNoFileName,
                    path: None,
                    file_name: None,
                    hashes: None,
                });
            };
            let target = action
                .target
                .ok_or_else(|| format!("Managed resource {resource_id} is missing its target."))?;
            let path = managed_file_path(game_dir, target, file_name)?;

            if !path.is_file() {
                return Ok(ManagedResourceResult {
                    resource_id,
                    action: ManagedResourceAction::Missing,
                    path: Some(path),
                    file_name: Some(file_name.clone()),
                    hashes: None,
                });
            }

            if protected_paths.contains(&path) {
                return Ok(ManagedResourceResult {
                    resource_id,
                    action: ManagedResourceAction::KeptCurrent,
                    path: Some(path),
                    file_name: Some(file_name.clone()),
                    hashes: action.expected_hashes.clone(),
                });
            }

            let Some(expected_hashes) = &action.expected_hashes else {
                return Ok(ManagedResourceResult {
                    resource_id,
                    action: ManagedResourceAction::SkippedModified,
                    path: Some(path),
                    file_name: Some(file_name.clone()),
                    hashes: None,
                });
            };
            if !file_matches_hashes(&path, expected_hashes)? {
                return Ok(ManagedResourceResult {
                    resource_id,
                    action: ManagedResourceAction::SkippedModified,
                    path: Some(path),
                    file_name: Some(file_name.clone()),
                    hashes: Some(expected_hashes.clone()),
                });
            }

            staging.add(&path, Some(expected_hashes.clone()), None);

            Ok(ManagedResourceResult {
                resource_id,
                action: ManagedResourceAction::Removed,
                path: Some(path),
                file_name: Some(file_name.clone()),
                hashes: Some(expected_hashes.clone()),
            })
        })
        .collect()
}

fn has_expected_hash(hashes: &ManifestResourceHashes) -> bool {
    hashes.sha512.is_some() || hashes.sha256.is_some()
}

pub fn file_matches_hashes(path: &Path, hashes: &ManifestResourceHashes) -> Result<bool, String> {
    let mut checked = false;
    if let Some(expected) = &hashes.sha512 {
        checked = true;
        if file_digest::<Sha512>(path)? != expected.to_ascii_lowercase() {
            return Ok(false);
        }
    }

    if let Some(expected) = &hashes.sha256 {
        checked = true;
        if file_digest::<Sha256>(path)? != expected.to_ascii_lowercase() {
            return Ok(false);
        }
    }

    Ok(checked)
}

pub(super) fn file_digest<D>(path: &Path) -> Result<String, String>
where
    D: Digest + Default,
{
    let mut file = fs::File::open(path).map_err(|error| {
        format!(
            "Could not read managed resource at {}: {error}",
            path.display()
        )
    })?;
    let mut digest = D::new();
    let mut buffer = [0_u8; 64 * 1024];

    loop {
        let read = file.read(&mut buffer).map_err(|error| {
            format!(
                "Could not read managed resource at {}: {error}",
                path.display()
            )
        })?;
        if read == 0 {
            break;
        }
        digest.update(&buffer[..read]);
    }

    Ok(hex_digest(&digest.finalize()))
}

pub(crate) fn hex_digest(bytes: &[u8]) -> String {
    let mut output = String::with_capacity(bytes.len() * 2);

    for byte in bytes {
        output.push_str(&format!("{byte:02x}"));
    }

    output
}

pub fn managed_file_name(resource: &ManifestResource) -> Option<String> {
    resource
        .file_name
        .clone()
        .filter(|file_name| is_safe_file_name(file_name))
}

pub fn can_sync_resource(resource: &ManifestResource) -> bool {
    match resource.source {
        ManifestResourceSource::Direct { .. } => {
            managed_file_name(resource).is_some() && has_expected_hash(&resource.hashes)
        }
        ManifestResourceSource::Modrinth { .. } => managed_file_name(resource).is_some(),
    }
}

fn managed_file_path(
    game_dir: &Path,
    target: SetupActionTarget,
    file_name: &str,
) -> Result<PathBuf, String> {
    crate::system::path_safety::validate_portable_component(
        file_name,
        "managed resource file name",
    )?;
    let target_dir = game_dir.join(target_dir_name(target));
    crate::system::path_safety::reject_symlink(&target_dir, "managed resource folder")?;
    crate::system::path_safety::safe_child_path(&target_dir, file_name, "managed resource file")
}

fn is_safe_file_name(file_name: &str) -> bool {
    crate::system::path_safety::validate_portable_component(file_name, "managed resource file name")
        .is_ok()
}

pub(super) fn target_dir_name(target: SetupActionTarget) -> &'static str {
    match target {
        SetupActionTarget::Mods => "mods",
        SetupActionTarget::Resourcepacks => "resourcepacks",
        SetupActionTarget::Shaderpacks => "shaderpacks",
        SetupActionTarget::Config => "config",
    }
}

pub fn setup_action_target(target: ManifestResourceTarget) -> SetupActionTarget {
    match target {
        ManifestResourceTarget::Mods => SetupActionTarget::Mods,
        ManifestResourceTarget::Resourcepacks => SetupActionTarget::Resourcepacks,
        ManifestResourceTarget::Shaderpacks => SetupActionTarget::Shaderpacks,
        ManifestResourceTarget::Config => SetupActionTarget::Config,
    }
}

#[cfg(test)]
mod tests {
    use std::env;
    use std::io::{Read, Write};
    use std::net::TcpListener;
    use std::time::{SystemTime, UNIX_EPOCH};

    use crate::commands::{
        InstallPlan, LauncherKind, ServerUpdateStatus, SetupActionIntent, SetupActionPreview,
        SetupActionStatus,
    };
    use crate::manifest::schema::{
        ManifestInstall, ManifestLoader, ManifestLoaderKind, ManifestMinecraft, ManifestResource,
        ManifestResourceHashes, ManifestResourceSource, ManifestResourceTarget,
        ManifestResourceType, ManifestServer,
    };

    use super::*;

    fn apply_plan_resource_actions(
        plan: &InstallPlan,
        manifest: &SetupManifest,
        game: &Path,
    ) -> Result<Vec<ManagedResourceResult>, String> {
        let mut staging = Staging::begin(game.join("stage"))?;
        fs::create_dir_all(game.join("mods")).unwrap();
        let resources = resolve_resources(plan, manifest)?;
        let results = stage_resources(plan, &resources, game, &mut staging)?;
        staging.check()?;
        staging.swap()?;
        Ok(results)
    }

    #[test]
    fn applies_stale_resource_removal_inside_managed_target_dir() {
        let game_dir = test_dir("remove-managed-resource");
        let mods_dir = game_dir.join("mods");
        fs::create_dir_all(&mods_dir).expect("create mods dir");
        let file_path = mods_dir.join("old.jar");
        fs::write(&file_path, "old").expect("write managed file");

        let results = apply_plan_resource_actions(
            &plan_with_removal(Some("old.jar")),
            &empty_manifest(),
            &game_dir,
        )
        .expect("apply resource actions");

        assert!(!file_path.exists());
        assert_eq!(
            results,
            vec![ManagedResourceResult {
                resource_id: "old-mod".to_string(),
                action: ManagedResourceAction::Removed,
                path: Some(file_path),
                file_name: Some("old.jar".to_string()),
                hashes: Some(hashes_for_bytes(b"old")),
            }]
        );
    }

    #[test]
    fn keeps_a_stale_resource_that_the_user_modified() {
        let game_dir = test_dir("keep-modified-resource");
        let mods_dir = game_dir.join("mods");
        fs::create_dir_all(&mods_dir).expect("create mods dir");
        let file_path = mods_dir.join("old.jar");
        fs::write(&file_path, "user replacement").expect("write changed file");

        let results = apply_plan_resource_actions(
            &plan_with_removal(Some("old.jar")),
            &empty_manifest(),
            &game_dir,
        )
        .expect("apply resource actions");

        assert!(file_path.exists());
        assert_eq!(results[0].action, ManagedResourceAction::SkippedModified);
    }

    #[test]
    fn rejects_path_like_resource_file_names() {
        let game_dir = test_dir("reject-path-resource");

        let error = apply_plan_resource_actions(
            &plan_with_removal(Some("../outside.jar")),
            &empty_manifest(),
            &game_dir,
        )
        .expect_err("expected unsafe path error");

        assert!(error.contains("managed resource file name"));
    }

    #[test]
    fn rejects_windows_style_path_like_resource_file_names() {
        let game_dir = test_dir("reject-windows-path-resource");

        let error = apply_plan_resource_actions(
            &plan_with_removal(Some("folder\\outside.jar")),
            &empty_manifest(),
            &game_dir,
        )
        .expect_err("expected unsafe path error");

        assert!(error.contains("managed resource file name"));
    }

    #[test]
    fn skips_resource_removal_without_file_name() {
        let game_dir = test_dir("skip-missing-resource-file-name");

        let results =
            apply_plan_resource_actions(&plan_with_removal(None), &empty_manifest(), &game_dir)
                .expect("apply resource actions");

        assert_eq!(
            results,
            vec![ManagedResourceResult {
                resource_id: "old-mod".to_string(),
                action: ManagedResourceAction::SkippedNoFileName,
                path: None,
                file_name: None,
                hashes: None,
            }]
        );
    }

    #[test]
    fn verifies_existing_direct_resource_with_matching_hash() {
        let game_dir = test_dir("verify-existing-direct-resource");
        let mods_dir = game_dir.join("mods");
        fs::create_dir_all(&mods_dir).expect("create mods dir");
        let file_path = mods_dir.join("direct.jar");
        fs::write(&file_path, "direct file").expect("write managed file");
        let resource = direct_resource(
            "direct-mod",
            "direct.jar",
            ManifestResourceHashes {
                sha512: None,
                sha256: Some(
                    "2c735545895a65a94dd6f3b3fc3624280771fa64a263d6ed182a602ee7c04d6c".to_string(),
                ),
            },
        );

        let results = apply_plan_resource_actions(
            &plan_with_sync("direct-mod", "direct.jar"),
            &manifest_with_resources(vec![resource]),
            &game_dir,
        )
        .expect("apply resource actions");

        assert_eq!(
            results,
            vec![ManagedResourceResult {
                resource_id: "direct-mod".to_string(),
                action: ManagedResourceAction::Verified,
                path: Some(file_path),
                file_name: Some("direct.jar".to_string()),
                hashes: Some(ManifestResourceHashes {
                    sha512: None,
                    sha256: Some(
                        "2c735545895a65a94dd6f3b3fc3624280771fa64a263d6ed182a602ee7c04d6c"
                            .to_string(),
                    ),
                }),
            }]
        );
    }

    #[test]
    fn records_a_verified_download_for_removal_on_profile_switch() {
        use crate::app_state::{installed_server_snapshot, upsert_checked_server};
        use crate::commands::{start_install, InstallPlanRequest};
        use crate::manifest::fetch::{tests::fixture, CheckedManifest};
        use crate::minecraft::local_install::game_directory_path;
        use crate::system::paths;
        use serde_json::json;

        crate::launcher::with_test_home("retry-switch", |_| {
            let version = paths::minecraft_version_file("26.3").unwrap();
            fs::create_dir_all(version.parent().unwrap()).unwrap();
            fs::write(version, "{}").unwrap();
            fs::write(
                paths::minecraft_launcher_profiles_file().unwrap(),
                r#"{"profiles":{},"version":6}"#,
            )
            .unwrap();

            let url = serve_once(b"approved");
            let mut manifest: serde_json::Value =
                serde_json::from_slice(&fixture("shared-2026.11.1.json")).unwrap();
            manifest["minecraft"]["loader"] = json!({"kind":"none"});
            manifest["resources"] = json!([{
                "id":"visual-settings", "name":"Visual settings", "profiles":["visual"],
                "resourceType":"config", "target":"config", "fileName":"visual.txt",
                "source":{"kind":"direct","url":url}, "hashes":hashes_for_bytes(b"approved")
            }]);
            let document =
                CheckedManifest::parse(&serde_json::to_vec(&manifest).unwrap(), &url).unwrap();
            let server = upsert_checked_server(&url, std::slice::from_ref(&document)).unwrap();
            let game =
                game_directory_path(&server.id, &document.manifest.install.game_directory_name)
                    .unwrap();
            let mut request = InstallPlanRequest {
                server_id: server.id.clone(),
                manifest_fingerprint: document.manifest_fingerprint,
                launcher: LauncherKind::Official,
                profile: "visual".into(),
            };

            // A broken server list stops setup after the only available download.
            fs::create_dir_all(&game).unwrap();
            let list = game.join("servers.dat");
            fs::write(&list, b"invalid NBT").unwrap();
            assert!(start_install(request.clone()).is_err());
            let file = game.join("config/visual.txt");
            assert!(!file.exists());
            assert!(installed_server_snapshot(&server.id, &game)
                .unwrap()
                .is_none());

            fs::remove_file(list).unwrap();
            // A matching file already present on retry must still be tracked.
            fs::write(&file, b"approved").unwrap();
            start_install(request.clone()).unwrap();
            let installed = installed_server_snapshot(&server.id, &game)
                .unwrap()
                .unwrap();
            assert_eq!(installed.resources.len(), 1);
            assert_eq!(installed.resources[0].id, "visual-settings");
            assert_eq!(installed.resources[0].hashes, hashes_for_bytes(b"approved"));

            request.profile = "baseline".into();
            start_install(request).unwrap();
            assert!(!file.exists());
        });
    }

    #[test]
    fn downloads_and_verifies_a_direct_resource() {
        let body = b"downloaded direct file";
        let url = serve_once(body);
        let game_dir = test_dir("download-direct-resource");
        let hash = hex_digest(&Sha256::digest(body));
        let resource = direct_resource_at("direct-mod", "direct.jar", &url, hashes(&hash));

        let results = apply_plan_resource_actions(
            &plan_with_sync("direct-mod", "direct.jar"),
            &manifest_with_resources(vec![resource]),
            &game_dir,
        )
        .expect("apply resource actions");
        let installed_path = game_dir.join("mods/direct.jar");

        assert_eq!(
            fs::read(&installed_path).expect("read installed file"),
            body
        );
        assert_eq!(
            results,
            vec![ManagedResourceResult {
                resource_id: "direct-mod".to_string(),
                action: ManagedResourceAction::Downloaded,
                path: Some(installed_path),
                file_name: Some("direct.jar".to_string()),
                hashes: Some(hashes(&hash)),
            }]
        );
    }

    #[test]
    fn rejects_a_bad_download_without_replacing_the_existing_resource() {
        let url = serve_once(b"wrong file");
        let game_dir = test_dir("reject-bad-direct-resource");
        let mods_dir = game_dir.join("mods");
        fs::create_dir_all(&mods_dir).expect("create mods dir");
        let installed_path = mods_dir.join("direct.jar");
        fs::write(&installed_path, b"existing file").expect("write existing file");
        let expected_hash = hex_digest(&Sha256::digest(b"expected file"));
        let resource = direct_resource_at("direct-mod", "direct.jar", &url, hashes(&expected_hash));

        let error = apply_plan_resource_actions(
            &plan_with_owned_update("direct-mod", "direct.jar", b"existing file"),
            &manifest_with_resources(vec![resource]),
            &game_dir,
        )
        .expect_err("reject mismatched download");

        assert!(error.contains("did not match its expected hash"));
        let code = problem::Problem::from(error).code;
        assert_eq!(code.as_deref(), Some(problem::DOWNLOAD_FAILED));
        assert_eq!(
            fs::read(installed_path).expect("read existing file"),
            b"existing file"
        );
    }

    #[test]
    fn rejects_an_existing_file_the_app_does_not_own() {
        let game_dir = test_dir("reject-unowned-direct-resource");
        let mods_dir = game_dir.join("mods");
        fs::create_dir_all(&mods_dir).expect("create mods dir");
        let installed_path = mods_dir.join("direct.jar");
        fs::write(&installed_path, b"user file").expect("write existing file");
        let resource =
            direct_resource("direct-mod", "direct.jar", hashes_for_bytes(b"server file"));

        let error = apply_plan_resource_actions(
            &plan_with_sync("direct-mod", "direct.jar"),
            &manifest_with_resources(vec![resource]),
            &game_dir,
        )
        .expect_err("reject unowned destination");

        assert!(error.contains("not owned by this app"));
        assert_eq!(
            fs::read(installed_path).expect("read existing file"),
            b"user file"
        );
    }

    fn plan_with_removal(file_name: Option<&str>) -> InstallPlan {
        plan_with_actions(vec![SetupActionPreview {
            id: "remove_resource_old-mod".to_string(),
            kind: SetupActionKind::RemoveResource,
            intent: SetupActionIntent::Remove,
            status: SetupActionStatus::Ready,
            required: false,
            resource_id: Some("old-mod".to_string()),
            subject: Some("Old Mod".to_string()),
            target: Some(SetupActionTarget::Mods),
            file_name: file_name.map(str::to_string),
            expected_hashes: Some(hashes_for_bytes(b"old")),
        }])
    }

    fn plan_with_sync(resource_id: &str, file_name: &str) -> InstallPlan {
        plan_with_actions(vec![SetupActionPreview {
            id: format!("resource_{resource_id}"),
            kind: SetupActionKind::SyncResource,
            intent: SetupActionIntent::Add,
            status: SetupActionStatus::Ready,
            required: true,
            resource_id: Some(resource_id.to_string()),
            subject: Some(resource_id.to_string()),
            target: Some(SetupActionTarget::Mods),
            file_name: Some(file_name.to_string()),
            expected_hashes: None,
        }])
    }

    fn plan_with_owned_update(
        resource_id: &str,
        file_name: &str,
        previous_bytes: &[u8],
    ) -> InstallPlan {
        plan_with_actions(vec![
            SetupActionPreview {
                id: format!("resource_{resource_id}"),
                kind: SetupActionKind::SyncResource,
                intent: SetupActionIntent::Update,
                status: SetupActionStatus::Ready,
                required: true,
                resource_id: Some(resource_id.to_string()),
                subject: Some(resource_id.to_string()),
                target: Some(SetupActionTarget::Mods),
                file_name: Some(file_name.to_string()),
                expected_hashes: None,
            },
            SetupActionPreview {
                id: format!("remove_replaced_resource_{resource_id}"),
                kind: SetupActionKind::RemoveResource,
                intent: SetupActionIntent::Remove,
                status: SetupActionStatus::Ready,
                required: false,
                resource_id: Some(resource_id.to_string()),
                subject: Some(resource_id.to_string()),
                target: Some(SetupActionTarget::Mods),
                file_name: Some(file_name.to_string()),
                expected_hashes: Some(hashes_for_bytes(previous_bytes)),
            },
        ])
    }

    fn plan_with_actions(actions: Vec<SetupActionPreview>) -> InstallPlan {
        InstallPlan {
            server_id: "example".to_string(),
            update_status: ServerUpdateStatus::UpdateAvailable,
            minecraft_version: "1.21.6".to_string(),
            loader_kind: ManifestLoaderKind::Fabric,
            loader_version: Some("0.16.14".to_string()),
            game_directory_name: "Example".to_string(),
            server_name: "Example".to_string(),
            server_address: "play.example.com".to_string(),
            launcher_profile_name: "Example".to_string(),
            launcher: LauncherKind::Official,
            profile: "balanced".to_string(),
            profile_label: "Balanced".to_string(),
            recommended_memory_mb: 4096,
            actions,
            resources: vec![],
            required_mods: vec![],
            optional_mods: vec![],
            warnings: vec![],
        }
    }

    fn empty_manifest() -> SetupManifest {
        manifest_with_resources(vec![])
    }

    fn manifest_with_resources(resources: Vec<ManifestResource>) -> SetupManifest {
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
                    kind: ManifestLoaderKind::None,
                    version: None,
                },
            },
            install: ManifestInstall {
                game_directory_name: "Example".to_string(),
                launcher_profile_name: "Example".to_string(),
            },
            profiles: vec![],
            resources,
            server_entry: None,
        }
    }

    fn direct_resource(
        id: &str,
        file_name: &str,
        hashes: ManifestResourceHashes,
    ) -> ManifestResource {
        direct_resource_at(
            id,
            file_name,
            &format!("https://example.com/{file_name}"),
            hashes,
        )
    }

    fn direct_resource_at(
        id: &str,
        file_name: &str,
        url: &str,
        hashes: ManifestResourceHashes,
    ) -> ManifestResource {
        ManifestResource {
            id: id.to_string(),
            name: id.to_string(),
            resource_type: ManifestResourceType::Mod,
            target: ManifestResourceTarget::Mods,
            required: true,
            profiles: vec![],
            file_name: Some(file_name.to_string()),
            source: ManifestResourceSource::Direct {
                url: url.to_string(),
            },
            hashes,
        }
    }

    fn hashes(sha256: &str) -> ManifestResourceHashes {
        ManifestResourceHashes {
            sha512: None,
            sha256: Some(sha256.to_string()),
        }
    }

    fn hashes_for_bytes(bytes: &[u8]) -> ManifestResourceHashes {
        hashes(&hex_digest(&Sha256::digest(bytes)))
    }

    fn serve_once(body: &'static [u8]) -> String {
        let listener = TcpListener::bind("127.0.0.1:0").expect("bind test server");
        let address = listener.local_addr().expect("read test server address");

        std::thread::spawn(move || {
            let (mut stream, _) = listener.accept().expect("accept request");
            let mut request = [0_u8; 1024];
            let _ = stream.read(&mut request).expect("read request");
            write!(
                stream,
                "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
                body.len()
            )
            .expect("write response headers");
            stream.write_all(body).expect("write response body");
        });

        format!("http://{address}/resource.jar")
    }

    fn test_dir(name: &str) -> PathBuf {
        let unique = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .expect("system clock before epoch")
            .as_nanos();
        let path = env::temp_dir().join(format!("minecraft-setup-manager-{name}-{unique}"));
        fs::create_dir_all(&path).expect("create test dir");
        path
    }
}
