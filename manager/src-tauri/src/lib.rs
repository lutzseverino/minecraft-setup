mod app_state;
mod commands;
mod http_client;
mod launcher;
mod manifest;
mod minecraft;
mod planner;
mod server;
mod setup;
mod system;

#[cfg(feature = "validation-tools")]
pub mod validation_tools;

pub fn run() {
    use tauri_plugin_dialog::{DialogExt, MessageDialogKind};

    tauri::Builder::default()
        .plugin(tauri_plugin_dialog::init())
        .plugin(tauri_plugin_process::init())
        .plugin(tauri_plugin_updater::Builder::new().build())
        .setup(|app| {
            if let Err(message) = setup::recover_at_startup() {
                app.dialog()
                    .message(message)
                    .kind(MessageDialogKind::Warning)
                    .show(|_| {});
            }
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            commands::check_manual_installation,
            commands::pick_game_folder,
            commands::detect_launchers,
            commands::export_diagnostics,
            commands::get_install_plan,
            commands::list_saved_servers,
            commands::redeem_setup_attestation,
            commands::resolve_server_manifest,
            commands::select_manual_profile,
            commands::start_install,
            commands::validate_installation,
        ])
        .run(tauri::generate_context!())
        .expect("error while running Minecraft Setup Manager");
}
