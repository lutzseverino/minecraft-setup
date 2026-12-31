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

fn updater(config: &tauri::Config) -> Option<tauri_plugin_updater::Builder> {
    let plugins = &config.plugins.0;
    plugins
        .get("updater")
        .is_some_and(serde_json::Value::is_object)
        .then(tauri_plugin_updater::Builder::new)
}

pub fn run() {
    use tauri_plugin_dialog::{DialogExt, MessageDialogKind};

    let context = tauri::generate_context!();
    let mut builder = tauri::Builder::default()
        .plugin(tauri_plugin_dialog::init())
        .plugin(tauri_plugin_process::init());
    if let Some(updater) = updater(context.config()) {
        builder = builder.plugin(updater.build());
    }
    builder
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
            commands::network::check_manual_installation,
            commands::pick_game_folder,
            commands::detect_launchers,
            commands::export_diagnostics,
            commands::get_install_plan,
            commands::list_saved_servers,
            commands::network::redeem_setup_attestation,
            commands::network::resolve_server_manifest,
            commands::select_manual_profile,
            commands::network::start_install,
            commands::network::validate_installation,
        ])
        .run(context)
        .expect("error while running Minecraft Setup Manager");
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_the_release_configuration_loads_the_updater() {
        let mut config: tauri::Config =
            serde_json::from_str(include_str!("../tauri.conf.json")).unwrap();
        assert!(updater(&config).is_none());

        let release: serde_json::Value =
            serde_json::from_str(include_str!("../tauri.release.conf.json")).unwrap();
        config.plugins = serde_json::from_value(release["plugins"].clone()).unwrap();
        assert!(updater(&config).is_some());
    }
}
