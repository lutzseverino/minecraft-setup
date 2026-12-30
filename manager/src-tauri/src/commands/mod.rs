mod types;

pub use types::*;

use crate::launcher;
use crate::manifest::{self, fetch::CheckedManifest};
use crate::minecraft;
use crate::planner;
use crate::server;
use crate::setup;

#[tauri::command]
pub fn detect_launchers() -> Vec<LauncherDetection> {
    launcher::detect_launchers()
}

#[tauri::command]
pub fn list_saved_servers() -> Result<Vec<SavedServerEntry>, String> {
    crate::app_state::list_saved_servers()
}

#[tauri::command]
pub fn resolve_server_manifest(
    request: ResolveServerManifestRequest,
) -> Result<ResolvedServerManifest, String> {
    let (address, documents) =
        manifest::fetch::discover(&request.address, crate::http_client::setup_document)?;
    let server = crate::app_state::upsert_checked_server(&address, &documents)?;
    let selected = documents
        .iter()
        .find(|doc| doc.contains(&server.selected_profile))
        .ok_or("The selected profile is missing.")?;
    let update_status = update_status_for(&server, &selected.manifest_fingerprint);

    Ok(ResolvedServerManifest {
        server,
        documents,
        update_status,
    })
}

#[tauri::command]
pub fn get_install_plan(request: InstallPlanRequest) -> Result<InstallPlan, String> {
    let (plan, _) = build_plan_context(&request)?;
    Ok(plan)
}

#[tauri::command]
pub fn start_install(request: InstallPlanRequest) -> Result<InstallProgress, String> {
    let (plan, document) = build_plan_context(&request)?;
    planner::ensure_plan_is_supported(&plan)?;
    let client_setup = setup::prepare_client(&plan, &document.manifest)?;
    let validation = setup::validate_client(&plan, &document.manifest)?;
    let validation_result = minecraft::validation::validate_client_setup(&plan, &validation);
    ensure_validation_passed(&validation_result)?;
    let installed_resources = setup::installed_resources(
        &document.manifest,
        &request.profile,
        &client_setup.local_install,
    )?;
    let log = minecraft::install_log(&plan, &client_setup);
    crate::app_state::record_installed_server(
        &request.server_id,
        request.launcher,
        &request.profile,
        client_setup.local_install.game_dir.clone(),
        &document.manifest,
        &document.manifest_fingerprint,
        installed_resources,
    )?;

    Ok(InstallProgress {
        phase: InstallPhase::Complete,
        percent: 100,
        log,
        plan,
    })
}

#[tauri::command]
pub fn validate_installation(request: InstallPlanRequest) -> Result<ValidationResult, String> {
    let (plan, document) = build_plan_context(&request)?;
    let validation = setup::validate_client(&plan, &document.manifest)?;

    Ok(minecraft::validation::validate_client_setup(
        &plan,
        &validation,
    ))
}

#[tauri::command]
pub async fn pick_game_folder(app: tauri::AppHandle) -> Result<Option<std::path::PathBuf>, String> {
    use tauri_plugin_dialog::DialogExt;
    app.dialog()
        .file()
        .blocking_pick_folder()
        .map(|file| file.into_path().map_err(|error| error.to_string()))
        .transpose()
}

#[tauri::command]
pub fn select_manual_profile(request: InstallPlanRequest) -> Result<(), String> {
    let (plan, document) = build_plan_context(&request)?;
    crate::app_state::remember_manual_profile(&plan.server_id, &plan.profile, &document)
}

#[tauri::command]
pub fn check_manual_installation(
    request: InstallPlanRequest,
    game_dir: std::path::PathBuf,
) -> Result<minecraft::manual::ManualCheck, String> {
    let (plan, document) = build_plan_context(&request)?;
    minecraft::manual::check(&plan, &document.manifest, &game_dir)
}

#[tauri::command]
pub fn redeem_setup_attestation(
    request: RedeemSetupAttestationRequest,
) -> Result<SetupAttestationReceipt, crate::http_client::PostError> {
    let install_request = request.install;
    let (plan, document) = build_plan_context(&install_request)?;
    if matches!(plan.launcher, LauncherKind::Manual) {
        let dir = request
            .game_dir
            .ok_or_else(|| "Choose a game folder.".to_string())?;
        let check = minecraft::manual::check(&plan, &document.manifest, &dir)?;
        if !check.mismatched.is_empty() {
            return Err("The files have changed. Check the game folder again."
                .to_string()
                .into());
        }
    } else {
        planner::ensure_plan_is_supported(&plan)?;
        let validation = setup::validate_client(&plan, &document.manifest)?;
        let result = minecraft::validation::validate_client_setup(&plan, &validation);
        ensure_validation_passed(&result)?;
        if result.overall != ValidationStatus::Pass {
            return Err(
                "The local setup has warnings, so it cannot be confirmed to the server yet."
                    .to_string()
                    .into(),
            );
        }
    }
    server::attestation::redeem(
        &document.url,
        &request.challenge,
        &document.manifest_fingerprint,
        &install_request.profile,
    )?;

    Ok(SetupAttestationReceipt {
        manifest_fingerprint: document.manifest_fingerprint,
    })
}

fn build_plan_context(
    request: &InstallPlanRequest,
) -> Result<(InstallPlan, CheckedManifest), String> {
    let server = crate::app_state::saved_server_entry(&request.server_id)?;
    let document = crate::app_state::saved_manifest_snapshot(&server.id, &request.profile)?;
    ensure_manifest_was_approved(
        &request.manifest_fingerprint,
        &document.manifest_fingerprint,
    )?;
    let update_status = update_status_for(&server, &document.manifest_fingerprint);
    let manifest = &document.manifest;
    // A different game directory cannot inherit ownership from an earlier profile.
    let installed = if matches!(request.launcher, LauncherKind::Manual) {
        None
    } else {
        let path = minecraft::local_install::game_directory_path(
            &request.server_id,
            &manifest.install.game_directory_name,
        )?;
        crate::app_state::installed_server_snapshot(&request.server_id, &path)?
    };
    let plan = manifest::build_install_plan(manifest, request, update_status, installed.as_ref())?;
    Ok((plan, document))
}

#[tauri::command]
pub fn export_diagnostics() -> Result<DiagnosticBundle, String> {
    minecraft::local_install::export_install_report()
}

fn ensure_manifest_was_approved(expected: &str, actual: &str) -> Result<(), String> {
    if expected == actual {
        Ok(())
    } else {
        Err(
            "The server setup changed after you reviewed it. Check the server and review the steps again."
                .to_string(),
        )
    }
}

fn ensure_validation_passed(result: &ValidationResult) -> Result<(), String> {
    if result.overall != ValidationStatus::Fail {
        return Ok(());
    }

    let failed = result
        .checks
        .iter()
        .filter(|check| check.status == ValidationStatus::Fail)
        .map(|check| check.label.as_str())
        .collect::<Vec<_>>()
        .join(", ");
    Err(format!(
        "Setup changed the local files, but these checks still failed: {failed}. Run setup again to repair them."
    ))
}

fn update_status_for(server: &SavedServerEntry, manifest_fingerprint: &str) -> ServerUpdateStatus {
    if server.needs_repair {
        return ServerUpdateStatus::UpdateAvailable;
    }

    match (
        &server.installed_manifest_version,
        &server.installed_manifest_fingerprint,
    ) {
        (Some(_), Some(fingerprint)) if fingerprint == manifest_fingerprint => {
            ServerUpdateStatus::UpToDate
        }
        (Some(_), _) => ServerUpdateStatus::UpdateAvailable,
        (None, _) => ServerUpdateStatus::NewSetup,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn update_status_uses_manifest_fingerprint_when_available() {
        let server = saved_server(Some("1"), Some("sha256:old"));
        assert_eq!(
            ServerUpdateStatus::UpdateAvailable,
            update_status_for(&server, "sha256:new")
        );
    }

    #[test]
    fn update_status_requires_legacy_records_to_be_verified_once() {
        let server = saved_server(Some("1"), None);

        assert_eq!(
            ServerUpdateStatus::UpdateAvailable,
            update_status_for(&server, "sha256:new")
        );
    }

    #[test]
    fn update_status_marks_missing_install_as_new_setup() {
        let server = saved_server(None, None);
        assert_eq!(
            ServerUpdateStatus::NewSetup,
            update_status_for(&server, "sha256:new")
        );
    }

    #[test]
    fn update_status_marks_old_install_layouts_for_repair() {
        let mut server = saved_server(Some("1"), Some("sha256:same"));
        server.needs_repair = true;

        assert_eq!(
            ServerUpdateStatus::UpdateAvailable,
            update_status_for(&server, "sha256:same")
        );
    }

    #[test]
    fn apply_requires_the_exact_reviewed_manifest_fingerprint() {
        assert!(ensure_manifest_was_approved("sha256:same", "sha256:same").is_ok());
        assert!(ensure_manifest_was_approved("sha256:old", "sha256:new").is_err());
    }

    #[test]
    fn failed_validation_cannot_be_recorded_as_complete() {
        let result = ValidationResult {
            overall: ValidationStatus::Fail,
            checks: vec![ValidationCheck {
                id: "files".to_string(),
                label: "Setup files".to_string(),
                detail: "Missing".to_string(),
                status: ValidationStatus::Fail,
            }],
        };

        assert!(ensure_validation_passed(&result).is_err());
    }

    fn saved_server(
        installed_manifest_version: Option<&str>,
        installed_manifest_fingerprint: Option<&str>,
    ) -> SavedServerEntry {
        SavedServerEntry {
            id: "example".to_string(),
            address: "play.example.com".to_string(),
            manifest_url:
                "https://play.example.com/.well-known/minecraft-setup-manager/manifest.json"
                    .to_string(),
            display_name: "Example".to_string(),
            last_checked_at: "2026-07-09T00:00:00Z".to_string(),
            last_installed_at: installed_manifest_version
                .map(|_| "2026-07-09T00:00:00Z".to_string()),
            selected_launcher: LauncherKind::Official,
            selected_profile: "balanced".to_string(),
            installed_manifest_version: installed_manifest_version.map(str::to_string),
            installed_manifest_fingerprint: installed_manifest_fingerprint.map(str::to_string),
            needs_repair: false,
        }
    }
}
