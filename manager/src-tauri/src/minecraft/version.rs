use ring::digest::{digest, SHA1_FOR_LEGACY_USE_ONLY};
use serde::Deserialize;

use crate::commands::InstallPlan;
use crate::manifest::schema::ManifestLoaderKind;
use crate::minecraft::managed_resources::hex_digest;
use crate::system::{atomic_file, path_safety, paths, problem};

const VERSION_MANIFEST: &str = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
const MAX_JSON_BYTES: u64 = 2 * 1024 * 1024;

#[derive(Deserialize)]
struct VersionManifest {
    versions: Vec<VersionEntry>,
}

#[derive(Deserialize)]
struct VersionEntry {
    id: String,
    url: String,
    sha1: String,
}

pub fn ensure_base(
    id: &str,
    get: impl Fn(&str, u64, &str) -> Result<Vec<u8>, String>,
) -> Result<(), String> {
    path_safety::validate_portable_component(id, "Minecraft version")?;
    let path = paths::minecraft_version_file(id)?;
    if path.is_file() {
        return Ok(());
    }

    let download = |url: &str, description: &str| {
        get(url, MAX_JSON_BYTES, description).map_err(|_| {
            let message = format!(
                "Could not download the {description} from Mojang. \
                 Check your connection and try again."
            );
            problem::coded(problem::MOJANG_DOWNLOAD_FAILED, message)
        })
    };
    let index = download(VERSION_MANIFEST, "Minecraft version list")?;
    let manifest: VersionManifest = serde_json::from_slice(&index)
        .map_err(|error| format!("Could not read Mojang's Minecraft version list: {error}"))?;
    let entry = manifest
        .versions
        .into_iter()
        .find(|version| version.id == id)
        .ok_or_else(|| format!("Mojang does not list Minecraft {id}."))?;

    let description = format!("Minecraft {id} version file");
    let bytes = download(&entry.url, &description)?;
    let hash = digest(&SHA1_FOR_LEGACY_USE_ONLY, &bytes);
    if !hex_digest(hash.as_ref()).eq_ignore_ascii_case(&entry.sha1) {
        return Err(problem::coded(
            problem::MOJANG_DOWNLOAD_FAILED,
            format!("The {description} failed Mojang's SHA-1 check. Try setup again."),
        ));
    }
    atomic_file::write(&path, &bytes, &description)
}

pub fn installed_version_id(plan: &InstallPlan) -> String {
    match plan.loader_kind {
        ManifestLoaderKind::None => plan.minecraft_version.clone(),
        ManifestLoaderKind::Fabric => format!(
            "fabric-loader-{}-{}",
            plan.loader_version.as_deref().unwrap_or("unknown"),
            plan.minecraft_version
        ),
    }
}

pub fn version_label(plan: &InstallPlan) -> String {
    match plan.loader_kind {
        ManifestLoaderKind::None => format!("Minecraft {}", plan.minecraft_version),
        ManifestLoaderKind::Fabric => format!(
            "Fabric {} for Minecraft {}",
            plan.loader_version.as_deref().unwrap_or("unknown"),
            plan.minecraft_version
        ),
    }
}
