use super::*;

// Tauri's async commands run on Tokio. reqwest::blocking can panic there,
// so keep the whole operation (including its setup lock) on a blocking worker.
async fn blocking<T: Send + 'static>(
    work: impl FnOnce() -> Result<T, Problem> + Send + 'static,
) -> Result<T, Problem> {
    tauri::async_runtime::spawn_blocking(work)
        .await
        .map_err(|error| format!("The background task stopped: {error}"))?
}

#[tauri::command]
pub async fn resolve_server_manifest(
    request: ResolveServerManifestRequest,
) -> Result<ResolvedServerManifest, Problem> {
    blocking(move || super::resolve_server_manifest(request)).await
}

#[tauri::command]
pub async fn start_install(request: InstallPlanRequest) -> Result<InstallProgress, Problem> {
    blocking(move || super::start_install(request)).await
}

#[tauri::command]
pub async fn validate_installation(
    request: InstallPlanRequest,
) -> Result<ValidationResult, Problem> {
    blocking(move || super::validate_installation(request)).await
}

#[tauri::command]
pub async fn check_manual_installation(
    request: InstallPlanRequest,
    game_dir: std::path::PathBuf,
) -> Result<minecraft::manual::ManualCheck, Problem> {
    blocking(move || super::check_manual_installation(request, game_dir)).await
}

#[tauri::command]
pub async fn redeem_setup_attestation(
    request: RedeemSetupAttestationRequest,
) -> Result<SetupAttestationReceipt, Problem> {
    blocking(move || super::redeem_setup_attestation(request)).await
}
