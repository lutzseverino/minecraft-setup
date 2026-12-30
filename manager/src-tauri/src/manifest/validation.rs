use std::collections::{HashMap, HashSet};
use std::net::{IpAddr, Ipv4Addr, Ipv6Addr};

use reqwest::Url;
use unicode_normalization::UnicodeNormalization;

use super::schema::{
    ManifestLoaderKind, ManifestResource, ManifestResourceSource, ManifestResourceTarget,
    ManifestResourceType, SetupManifest,
};
use crate::system::path_safety;

const SUPPORTED_SCHEMA_VERSION: u16 = 1;
const MAX_PROFILES: usize = 16;
const MAX_RESOURCES: usize = 512;
const MAX_ID_LENGTH: usize = 80;
const MAX_LABEL_LENGTH: usize = 160;

pub fn validate_manifest(manifest: &SetupManifest, source_url: &str) -> Result<(), String> {
    if manifest.schema_version != SUPPORTED_SCHEMA_VERSION {
        return Err(format!(
            "This setup file uses version {}. This app supports version {SUPPORTED_SCHEMA_VERSION}.",
            manifest.schema_version
        ));
    }

    validate_id(&manifest.id, "setup ID")?;
    validate_text(&manifest.manifest_version, "setup version", MAX_ID_LENGTH)?;
    validate_text(&manifest.display_name, "server name", MAX_LABEL_LENGTH)?;
    validate_text(&manifest.server.name, "server name", MAX_LABEL_LENGTH)?;
    validate_server_address(&manifest.server.address, "server address")?;
    validate_text(
        &manifest.minecraft.version,
        "Minecraft version",
        MAX_ID_LENGTH,
    )?;
    validate_text(
        &manifest.install.launcher_profile_name,
        "launcher profile name",
        MAX_LABEL_LENGTH,
    )?;
    validate_text(
        &manifest.install.game_directory_name,
        "game folder name",
        MAX_ID_LENGTH,
    )?;
    path_safety::validate_portable_component(
        &manifest.install.game_directory_name,
        "game folder name",
    )?;

    match manifest.minecraft.loader.kind {
        ManifestLoaderKind::None if manifest.minecraft.loader.version.is_some() => {
            return Err("A setup without a loader must not include a loader version.".to_string());
        }
        ManifestLoaderKind::Fabric => validate_text(
            manifest
                .minecraft
                .loader
                .version
                .as_deref()
                .unwrap_or_default(),
            "Fabric version",
            MAX_ID_LENGTH,
        )?,
        ManifestLoaderKind::None => {}
    }

    if manifest.profiles.is_empty() {
        return Err("The server setup must provide at least one setup option.".to_string());
    }
    if manifest.profiles.len() > MAX_PROFILES {
        return Err(format!(
            "The server setup has too many setup options. The limit is {MAX_PROFILES}."
        ));
    }
    if manifest.resources.len() > MAX_RESOURCES {
        return Err(format!(
            "The server setup has too many files. The limit is {MAX_RESOURCES}."
        ));
    }

    let mut profile_ids = HashSet::new();
    for profile in &manifest.profiles {
        validate_id(&profile.id, "setup option ID")?;
        validate_text(&profile.label, "setup option name", MAX_LABEL_LENGTH)?;
        if !(512..=65_536).contains(&profile.recommended_memory_mb) {
            return Err(format!(
                "Setup option {} must recommend between 512 MB and 65536 MB of memory.",
                profile.id
            ));
        }
        if !profile_ids.insert(profile.id.as_str()) {
            return Err(format!(
                "Setup option ID {} is used more than once.",
                profile.id
            ));
        }
    }

    let source_is_loopback = is_loopback_url(source_url)?;
    validate_resources(manifest, &profile_ids, source_is_loopback)?;

    if let Some(entry) = &manifest.server_entry {
        validate_text(&entry.name, "saved server name", MAX_LABEL_LENGTH)?;
        validate_server_address(&entry.address, "saved server address")?;
    }

    Ok(())
}

fn validate_resources(
    manifest: &SetupManifest,
    profile_ids: &HashSet<&str>,
    source_is_loopback: bool,
) -> Result<(), String> {
    let mut resource_ids = HashSet::new();
    let mut destinations: HashMap<(ManifestResourceTarget, String), &str> = HashMap::new();

    for resource in &manifest.resources {
        validate_id(&resource.id, "resource ID")?;
        validate_text(&resource.name, "resource name", MAX_LABEL_LENGTH)?;
        if !resource_ids.insert(resource.id.as_str()) {
            return Err(format!(
                "Resource ID {} is used more than once.",
                resource.id
            ));
        }

        validate_resource_target(resource)?;
        if matches!(resource.resource_type, ManifestResourceType::Mod)
            && matches!(manifest.minecraft.loader.kind, ManifestLoaderKind::None)
        {
            return Err(format!(
                "Resource {} is a mod, but this setup does not choose a mod loader.",
                resource.id
            ));
        }
        validate_resource_profiles(resource, profile_ids)?;
        validate_resource_source(resource, source_is_loopback)?;

        let file_name = resource
            .file_name
            .as_deref()
            .ok_or_else(|| format!("Resource {} must provide its exact file name.", resource.id))?;
        path_safety::validate_portable_component(file_name, "resource file name")?;
        let destination = (resource.target.clone(), file_name.to_lowercase());
        if let Some(existing_id) = destinations.insert(destination, resource.id.as_str()) {
            return Err(format!(
                "Resources {existing_id} and {} use the same destination file.",
                resource.id
            ));
        }
    }

    Ok(())
}

fn validate_resource_target(resource: &ManifestResource) -> Result<(), String> {
    let matches = matches!(
        (&resource.resource_type, &resource.target),
        (ManifestResourceType::Mod, ManifestResourceTarget::Mods)
            | (
                ManifestResourceType::ResourcePack,
                ManifestResourceTarget::Resourcepacks
            )
            | (
                ManifestResourceType::ShaderPack,
                ManifestResourceTarget::Shaderpacks
            )
            | (ManifestResourceType::Config, ManifestResourceTarget::Config)
    );

    if matches {
        Ok(())
    } else {
        Err(format!(
            "Resource {} uses a folder that does not match its type.",
            resource.id
        ))
    }
}

fn validate_resource_profiles(
    resource: &ManifestResource,
    profile_ids: &HashSet<&str>,
) -> Result<(), String> {
    let mut seen = HashSet::new();
    for profile in &resource.profiles {
        if !profile_ids.contains(profile.as_str()) {
            return Err(format!(
                "Resource {} refers to unknown setup option {}.",
                resource.id, profile
            ));
        }
        if !seen.insert(profile) {
            return Err(format!(
                "Resource {} lists setup option {} more than once.",
                resource.id, profile
            ));
        }
    }
    Ok(())
}

fn validate_resource_source(
    resource: &ManifestResource,
    source_is_loopback: bool,
) -> Result<(), String> {
    match &resource.source {
        ManifestResourceSource::Direct { url } => {
            validate_direct_url(url, source_is_loopback)?;
            if resource.hashes.sha512.is_none() && resource.hashes.sha256.is_none() {
                return Err(format!(
                    "Direct resource {} must include a SHA-256 or SHA-512 hash.",
                    resource.id
                ));
            }
        }
        ManifestResourceSource::Modrinth { project, version } => {
            validate_id(project, "Modrinth project")?;
            validate_id(version, "Modrinth version")?;
        }
    }

    if let Some(hash) = &resource.hashes.sha512 {
        validate_hash(hash, 128, "SHA-512", &resource.id)?;
    }
    if let Some(hash) = &resource.hashes.sha256 {
        validate_hash(hash, 64, "SHA-256", &resource.id)?;
    }
    if let Some(file_name) = &resource.file_name {
        path_safety::validate_portable_component(file_name, "resource file name")?;
    }

    Ok(())
}

pub(super) fn validate_direct_url(url: &str, source_is_loopback: bool) -> Result<(), String> {
    let invalid = "A direct resource URL is not valid.";
    let Some((scheme @ ("http" | "https"), rest)) = url.split_once("://") else {
        return Err(invalid.to_string());
    };
    let end = rest.find(['/', '?', '#']).unwrap_or(rest.len());
    let (authority, tail) = rest.split_at(end);
    if authority.contains('@') {
        return Err("Direct resource URLs must not contain a username or password.".to_string());
    }
    if !valid_uri_tail(tail) {
        return Err(invalid.to_string());
    }
    let host = direct_host(authority).ok_or(invalid)?;
    if allowed_host(scheme, &host, source_is_loopback) {
        return Ok(());
    }

    Err("Direct resource URLs must use public HTTPS. Local URLs are only allowed for a local setup file.".to_string())
}

// Url::parse may strip controls, escape raw characters or retain broken escapes.
// The schema requires URI characters and complete escapes in every component.
fn valid_uri_component(value: &str, extra: &[u8]) -> bool {
    let mut bytes = value.bytes();
    while let Some(byte) = bytes.next() {
        if byte == b'%' {
            for _ in 0..2 {
                if !bytes.next().is_some_and(|digit| digit.is_ascii_hexdigit()) {
                    return false;
                }
            }
        } else if !byte.is_ascii_alphanumeric()
            && !b"-._~!$&'()*+,;=".contains(&byte)
            && !extra.contains(&byte)
        {
            return false;
        }
    }
    true
}

fn valid_uri_tail(tail: &str) -> bool {
    let (path_query, fragment) = tail.split_once('#').unwrap_or((tail, ""));
    valid_uri_component(path_query, b":@/?") && valid_uri_component(fragment, b":@/?")
}

fn direct_host(authority: &str) -> Option<String> {
    let (host, port) = match authority.rsplit_once(':') {
        Some((host, port)) if !authority.ends_with(']') => (host, port),
        _ => (authority, ""),
    };
    if !port.is_empty() {
        if !port.bytes().all(|b| b.is_ascii_digit()) {
            return None;
        }
        port.parse::<u16>().ok()?;
    }
    if let Some(literal) = host.strip_prefix('[') {
        let address = literal.strip_suffix(']')?.parse::<Ipv6Addr>().ok()?;
        return Some(address.to_string());
    }
    if !valid_uri_component(host, b"") {
        return None;
    }
    let domain = normalized_domain(host)?;
    let name = domain.strip_suffix('.').unwrap_or(&domain);
    let last = name.rsplit('.').next()?;
    let numeric = !last.is_empty() && last.bytes().all(|b| b.is_ascii_digit());
    let hex = last
        .strip_prefix("0x")
        .is_some_and(|digits| digits.bytes().all(|b| b.is_ascii_hexdigit()));
    if numeric || hex {
        // Require canonical dotted decimal before even the loopback exception.
        return Some(host.parse::<Ipv4Addr>().ok()?.to_string());
    }
    Some(domain)
}

fn normalized_domain(host: &str) -> Option<String> {
    let bytes = percent_encoding::percent_decode_str(host);
    let decoded = bytes.decode_utf8().ok()?;
    // Node's 16 KiB limit applies only to names sent through domain conversion.
    let convert =
        host.contains('%') || host.contains("xn-") || host.bytes().any(|b| b.is_ascii_uppercase());
    if convert && decoded.len() > 16 * 1024 {
        return None;
    }
    // Node lowercases ASCII directly and checks bidi within each Unicode label.
    let domain = if decoded.is_ascii() {
        decoded.to_ascii_lowercase()
    } else {
        decoded
            .split(['.', '\u{3002}', '\u{ff0e}', '\u{ff61}'])
            .map(idna::domain_to_ascii)
            .collect::<Result<Vec<_>, _>>()
            .ok()?
            .join(".")
    };
    let forbidden = |b| b <= b' ' || b == 127 || b"#%/:<>?@[\\]^|".contains(&b);
    if domain.is_empty() || domain.bytes().any(forbidden) {
        return None;
    }
    Some(domain)
}

pub(super) fn validate_hash(
    hash: &str,
    length: usize,
    kind: &str,
    resource_id: &str,
) -> Result<(), String> {
    if hash.len() == length
        && hash
            .bytes()
            .all(|byte| byte.is_ascii_digit() || matches!(byte, b'a'..=b'f'))
    {
        Ok(())
    } else {
        Err(format!(
            "Resource {resource_id} has an invalid {kind} hash."
        ))
    }
}

pub(super) fn validate_id(value: &str, label: &str) -> Result<(), String> {
    validate_text(value, label, MAX_ID_LENGTH)?;
    if value
        .bytes()
        .all(|byte| byte.is_ascii_alphanumeric() || matches!(byte, b'-' | b'_' | b'.'))
    {
        Ok(())
    } else {
        Err(format!(
            "The {label} may only use letters, numbers, dots, dashes, and underscores."
        ))
    }
}

fn validate_text(value: &str, label: &str, max_length: usize) -> Result<(), String> {
    if value.trim().is_empty() {
        return Err(format!("The {label} must not be empty."));
    }
    if value.chars().count() > max_length {
        return Err(format!("The {label} is too long."));
    }
    if value.chars().any(char::is_control) {
        return Err(format!(
            "The {label} contains unsupported control characters."
        ));
    }
    if value != value.nfc().collect::<String>() {
        return Err(format!("The {label} must use normalized Unicode text."));
    }
    Ok(())
}

fn validate_server_address(value: &str, label: &str) -> Result<(), String> {
    validate_text(value, label, MAX_LABEL_LENGTH)?;
    if value.contains("://") || value.contains('/') || value.chars().any(char::is_whitespace) {
        return Err(format!(
            "The {label} must look like play.example.com or play.example.com:25565."
        ));
    }
    Ok(())
}

fn is_loopback_url(url: &str) -> Result<bool, String> {
    let parsed = Url::parse(url).map_err(|_| "The setup file URL is not valid.".to_string())?;
    let loopback = parsed.host_str().is_some_and(is_loopback_host);
    Ok(loopback && has_valid_authority(url, &parsed))
}

// URL parsing normalizes abbreviated, encoded and non-decimal IPv4 spellings.
// Compare the original host before allowing even a development exception.
fn has_valid_authority(value: &str, parsed: &Url) -> bool {
    let Some(("http" | "https", rest)) = value.split_once("://") else {
        return false;
    };
    let authority = rest.split(['/', '?', '#']).next().unwrap_or_default();
    if authority.is_empty() || authority.contains('@') {
        return false;
    }
    let Some(host) = parsed.host_str() else {
        return false;
    };
    host.parse::<Ipv4Addr>().is_err() || authority.split(':').next() == Some(host)
}

pub(crate) fn is_loopback_host(host: &str) -> bool {
    let name = host.strip_suffix('.').unwrap_or(host);
    name.eq_ignore_ascii_case("localhost")
        || name.ends_with(".localhost")
        || literal_ip(host).is_some_and(|ip| ip.is_loopback())
}

fn literal_ip(host: &str) -> Option<IpAddr> {
    host.trim_matches(['[', ']']).parse().ok()
}

pub(crate) fn is_allowed_download(url: &Url, allow_loopback: bool) -> bool {
    let Some(host) = url.host_str() else {
        return false;
    };
    allowed_host(url.scheme(), host, allow_loopback)
}

fn allowed_host(scheme: &str, host: &str, allow_loopback: bool) -> bool {
    if is_loopback_host(host) {
        return allow_loopback && matches!(scheme, "http" | "https");
    }
    scheme == "https"
        && !host.strip_suffix('.').unwrap_or(host).ends_with(".local")
        && !literal_ip(host).is_some_and(is_non_public_ip)
}

pub(crate) fn is_non_public_ip(ip: IpAddr) -> bool {
    match ip {
        IpAddr::V4(ip) => is_non_public_ipv4(ip),
        IpAddr::V6(ip) => is_non_public_ipv6(ip),
    }
}

// Only prefixes changing the enclosing verdict in protocol/spec/v1/public-addresses.md.
fn is_non_public_ipv4(ip: Ipv4Addr) -> bool {
    if let [192, 0, 0, last] = ip.octets() {
        return !matches!(last, 9 | 10);
    }
    matches!(
        ip.octets(),
        [0 | 10 | 127 | 224..=255, ..]
            | [100, 64..=127, ..]
            | [169, 254, ..]
            | [172, 16..=31, ..]
            | [192, 0, 2, _]
            | [192, 88, 99, _]
            | [192, 168, ..]
            | [198, 18 | 19, ..]
            | [198, 51, 100, _]
            | [203, 0, 113, _]
    )
}

fn is_non_public_ipv6(ip: Ipv6Addr) -> bool {
    if let Some(mapped) = ip.to_ipv4_mapped() {
        return is_non_public_ipv4(mapped);
    }
    let segments = ip.segments();
    if matches!(
        segments,
        [0x64, 0xff9b, 0, 0, 0, 0, ..]
            | [0x2001, 1, 0, 0, 0, 0, 0, 1..=3]
            | [0x2001, 3 | 0x20..=0x3f, ..]
            | [0x2001, 4, 0x112, ..]
    ) {
        return false;
    }
    let [first, second, ..] = segments;
    !(0x2000..=0x3fff).contains(&first)
        || (first == 0x2001 && (second < 0x200 || second == 0xdb8))
        || first == 0x2002
        || (first == 0x3fff && second < 0x1000)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::manifest::schema::{
        ManifestInstall, ManifestLoader, ManifestMinecraft, ManifestPerformanceProfile,
        ManifestResourceHashes, ManifestServer,
    };

    #[test]
    fn accepts_a_valid_manifest() {
        assert!(validate_manifest(&manifest(), "https://setup.example.com/manifest.json").is_ok());
    }

    #[test]
    fn rejects_a_game_directory_that_can_escape_the_managed_root() {
        let mut manifest = manifest();
        manifest.install.game_directory_name = "../outside".to_string();

        let error = validate_manifest(&manifest, "https://setup.example.com/manifest.json")
            .expect_err("unsafe path must fail");

        assert!(error.contains("game folder name"));
    }

    #[test]
    fn rejects_duplicate_destinations_for_overlapping_profiles() {
        let mut manifest = manifest();
        let mut duplicate = manifest.resources[0].clone();
        duplicate.id = "second".to_string();
        manifest.resources.push(duplicate);

        let error = validate_manifest(&manifest, "https://setup.example.com/manifest.json")
            .expect_err("duplicate destination must fail");

        assert!(error.contains("same destination file"));
    }

    #[test]
    fn rejects_duplicate_destinations_for_disjoint_profiles() {
        let mut manifest = manifest();
        manifest.resources[0].profiles = vec!["light".to_string()];
        let mut alternative = manifest.resources[0].clone();
        alternative.id = "visual-file".to_string();
        alternative.profiles = vec!["visual".to_string()];
        manifest.resources.push(alternative);

        let error = validate_manifest(&manifest, "https://setup.example.com/manifest.json")
            .expect_err("profile changes must not transfer file ownership");

        assert!(error.contains("same destination file"));
    }

    #[test]
    fn remote_manifests_cannot_request_local_urls() {
        let mut manifest = manifest();
        manifest.resources[0].source = ManifestResourceSource::Direct {
            url: "http://127.0.0.1:8080/file.jar".to_string(),
        };

        let error = validate_manifest(&manifest, "https://setup.example.com/manifest.json")
            .expect_err("remote-to-local request must fail");

        assert!(error.contains("public HTTPS"));
    }

    #[test]
    fn local_manifests_can_use_local_urls_for_development() {
        let mut manifest = manifest();
        manifest.resources[0].source = ManifestResourceSource::Direct {
            url: "http://127.0.0.1:8080/file.jar".to_string(),
        };

        assert!(validate_manifest(&manifest, "http://127.0.0.1:8080/manifest.json").is_ok());
    }

    #[test]
    fn only_literal_loopback_gets_the_development_exception() {
        let mut manifest = manifest();
        let local = "http://Dev.Localhost.:8080/manifest.json";
        for url in [
            "http://localhost/x",
            "https://cdn.localhost./x",
            "http://127.42.0.1/x",
            "https://[::1]/x",
        ] {
            manifest.resources[0].source = ManifestResourceSource::Direct {
                url: url.to_string(),
            };
            assert!(validate_manifest(&manifest, local).is_ok(), "{url}");
            assert!(validate_manifest(&manifest, "https://example.com/x").is_err());
        }
        for url in [
            "http://server.local/x",
            "https://10.0.0.1/x",
            "https://[fc00::1]/x",
            "http://8.8.8.8/x",
            "https://127.1/x",
            "https://user@localhost/x",
            "https://[::ffff:127.0.0.1]/x",
        ] {
            manifest.resources[0].source = ManifestResourceSource::Direct {
                url: url.to_string(),
            };
            assert!(validate_manifest(&manifest, local).is_err(), "{url}");
        }
    }

    #[test]
    fn rejects_invalid_hashes() {
        let mut manifest = manifest();
        manifest.resources[0].hashes.sha256 = Some("not-a-hash".to_string());

        let error = validate_manifest(&manifest, "https://setup.example.com/manifest.json")
            .expect_err("invalid hash must fail");

        assert!(error.contains("invalid SHA-256"));
    }

    #[test]
    fn schema_rejects_unknown_fields() {
        let mut value = serde_json::to_value(manifest()).expect("serialize manifest");
        value
            .as_object_mut()
            .expect("manifest object")
            .insert("runThis".to_string(), serde_json::json!("anything"));

        let error = serde_json::from_value::<SetupManifest>(value)
            .expect_err("unknown field must fail")
            .to_string();

        assert!(error.contains("unknown field"));
    }

    fn manifest() -> SetupManifest {
        SetupManifest {
            schema_version: 1,
            manifest_version: "1".to_string(),
            id: "example".to_string(),
            display_name: "Example Server".to_string(),
            server: ManifestServer {
                name: "Example Server".to_string(),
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
                game_directory_name: "Example Server".to_string(),
                launcher_profile_name: "Example Server".to_string(),
            },
            profiles: vec![
                ManifestPerformanceProfile {
                    id: "light".to_string(),
                    label: "Light".to_string(),
                    recommended_memory_mb: 3072,
                    includes_shaders: false,
                },
                ManifestPerformanceProfile {
                    id: "visual".to_string(),
                    label: "Visual".to_string(),
                    recommended_memory_mb: 6144,
                    includes_shaders: true,
                },
            ],
            resources: vec![ManifestResource {
                id: "fabric-api".to_string(),
                name: "Fabric API".to_string(),
                resource_type: ManifestResourceType::Mod,
                target: ManifestResourceTarget::Mods,
                required: true,
                profiles: vec![],
                file_name: Some("fabric-api.jar".to_string()),
                source: ManifestResourceSource::Direct {
                    url: "https://cdn.example.com/fabric-api.jar".to_string(),
                },
                hashes: ManifestResourceHashes {
                    sha512: None,
                    sha256: Some("00".repeat(32)),
                },
            }],
            server_entry: None,
        }
    }
}
