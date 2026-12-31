use std::fs;
use std::io::Read;
use std::net::{SocketAddr, ToSocketAddrs};
use std::path::Path;
use std::time::Duration;

use reqwest::blocking::{Client, Response};
use reqwest::redirect::{Action, Attempt, Policy};
use reqwest::Url;
use serde::de::DeserializeOwned;
use serde::Serialize;

use crate::manifest::validation::{is_allowed_download, is_loopback_host, is_non_public_ip};
use crate::system::problem::{self, Problem};

const CONNECT_TIMEOUT: Duration = Duration::from_secs(15);
const REQUEST_TIMEOUT: Duration = Duration::from_secs(5 * 60);

// Only an actual HTTP 404 means absence. Always revalidate discovery as a
// whole, without a conditional request or reuse of stale cached documents.
pub fn setup_document(url: &str) -> Result<Option<Vec<u8>>, String> {
    let (url, addresses) = prepare_url(url, problem::ADDRESS_NOT_FOUND)?;
    // A website that redirects elsewhere or answers with a page is not a setup.
    // Most Minecraft servers have no website at all, so a failed connection
    // may also mean that there is no setup.
    let response = client(true, &url, &addresses)?
        .get(url)
        .header(reqwest::header::CACHE_CONTROL, "no-cache")
        .send()
        .map_err(|error| {
            let message = format!("Could not retrieve the server setup: {error}");
            let code = if error.is_redirect() {
                problem::NO_SETUP
            } else {
                problem::SETUP_UNREACHABLE
            };
            problem::coded(code, message)
        })?;
    match response.status().as_u16() {
        404 => return Ok(None),
        200 => (),
        status => return Err(format!("The setup server returned HTTP {status}.")),
    }
    let json = response
        .headers()
        .get(reqwest::header::CONTENT_TYPE)
        .and_then(|value| value.to_str().ok())
        .and_then(|value| value.split(';').next())
        .is_some_and(|media| media.trim().eq_ignore_ascii_case("application/json"));
    if !json {
        return Err(problem::coded(
            problem::NO_SETUP,
            "Expected application/json from the setup server.",
        ));
    }
    read_limited(response, 1024 * 1024, "setup document").map(Some)
}

pub fn get_bytes(url: &str, max_bytes: u64, description: &str) -> Result<Vec<u8>, String> {
    let response = get(url, description)?;
    read_limited(response, max_bytes, description)
}

pub fn download_to_path(
    url: &str,
    path: &Path,
    max_bytes: u64,
    description: &str,
) -> Result<u64, String> {
    let response = get(url, description)?;
    let mut reader = response.take(max_bytes + 1);
    let mut file = fs::File::create_new(path).map_err(|error| {
        format!(
            "Could not create the temporary {description} at {}: {error}",
            path.display()
        )
    })?;
    let copied = std::io::copy(&mut reader, &mut file).map_err(|error| {
        let _ = fs::remove_file(path);
        let message = format!("Could not save the {description}: {error}");
        // Only the disk reports a system error here; the rest is the network.
        if error.raw_os_error().is_some() {
            message
        } else {
            problem::coded(problem::NO_CONNECTION, message)
        }
    })?;

    if copied > max_bytes {
        drop(file);
        let _ = fs::remove_file(path);
        return Err(format!("The {description} is too large."));
    }

    file.sync_all().map_err(|error| {
        let _ = fs::remove_file(path);
        format!("Could not finish saving the {description}: {error}")
    })?;

    Ok(copied)
}

pub fn post_json<Request: Serialize, ResponseBody: DeserializeOwned>(
    url: &str,
    body: &Request,
    max_response_bytes: u64,
    description: &str,
) -> Result<ResponseBody, Problem> {
    let (url, addresses) = prepare_url(url, problem::NO_CONNECTION)?;
    let response = client(false, &url, &addresses)?
        .post(url)
        .json(body)
        .send()
        .map_err(|error| {
            let message = format!("Could not reach the {description}: {error}");
            problem::coded(problem::NO_CONNECTION, message)
        })?;
    let status = response.status();
    let bytes = read_limited(response, max_response_bytes, description)?;

    if status.as_u16() != 200 {
        return Err(protocol_error_message(status.as_u16(), &bytes, description));
    }

    serde_json::from_slice(&bytes)
        .map_err(|error| format!("The {description} returned an invalid response: {error}").into())
}

fn get(url: &str, description: &str) -> Result<Response, String> {
    let (url, addresses) = prepare_url(url, problem::NO_CONNECTION)?;
    client(true, &url, &addresses)?
        .get(url)
        .send()
        .map_err(|error| {
            let message = format!("Could not reach the {description}: {error}");
            let code = if error.is_redirect() {
                problem::DOWNLOAD_FAILED
            } else {
                problem::NO_CONNECTION
            };
            problem::coded(code, message)
        })?
        .error_for_status()
        .map_err(|error| {
            let message = format!("The {description} could not be downloaded: {error}");
            problem::coded(problem::DOWNLOAD_FAILED, message)
        })
}

fn client(
    follow_same_origin_redirects: bool,
    url: &Url,
    addresses: &[SocketAddr],
) -> Result<Client, String> {
    let redirects = if follow_same_origin_redirects {
        Policy::custom(redirect_policy)
    } else {
        Policy::none()
    };
    let host = url
        .host_str()
        .ok_or_else(|| "The network URL has no host.".to_string())?;
    Client::builder()
        .connect_timeout(CONNECT_TIMEOUT)
        .timeout(REQUEST_TIMEOUT)
        .redirect(redirects)
        .user_agent(concat!("MinecraftSetupManager/", env!("CARGO_PKG_VERSION")))
        .resolve_to_addrs(host, addresses)
        .build()
        .map_err(|error| format!("Could not prepare the network client: {error}"))
}

fn read_limited(response: Response, max_bytes: u64, description: &str) -> Result<Vec<u8>, String> {
    let mut bytes = Vec::new();
    response
        .take(max_bytes + 1)
        .read_to_end(&mut bytes)
        .map_err(|error| {
            let message = format!("Could not read the {description}: {error}");
            problem::coded(problem::NO_CONNECTION, message)
        })?;

    if bytes.len() as u64 > max_bytes {
        return Err(format!("The {description} is too large."));
    }

    Ok(bytes)
}

fn redirect_policy(attempt: Attempt<'_>) -> Action {
    if attempt.previous().len() >= 5 {
        return attempt.error("too many redirects");
    }

    let same_origin = attempt
        .previous()
        .last()
        .is_some_and(|previous| has_same_origin(previous, attempt.url()));
    if same_origin
        && attempt.url().username().is_empty()
        && attempt.url().password().is_none()
        && attempt.url().fragment().is_none()
        && is_allowed_download(attempt.url(), true)
    {
        attempt.follow()
    } else {
        attempt.error("redirected outside the secure download origin")
    }
}

fn validate_url(url: &str) -> Result<(), String> {
    let parsed = Url::parse(url).map_err(|_| "The download URL is not valid.".to_string())?;

    if is_allowed_download(&parsed, true) {
        Ok(())
    } else {
        Err("Downloads must use HTTPS. HTTP is only allowed for this computer.".to_string())
    }
}

fn prepare_url(value: &str, unresolved: &str) -> Result<(Url, Vec<SocketAddr>), String> {
    validate_url(value)?;
    let url = Url::parse(value).map_err(|_| "The network URL is not valid.".to_string())?;
    let host = url
        .host_str()
        .ok_or_else(|| "The network URL has no host.".to_string())?;
    let port = url
        .port_or_known_default()
        .ok_or_else(|| "The network URL has no usable port.".to_string())?;
    let host = host.trim_matches(['[', ']']);
    let addresses = (host, port)
        .to_socket_addrs()
        .map_err(|_| problem::coded(unresolved, "The server address could not be found."))?
        .collect::<Vec<_>>();
    if addresses.is_empty() {
        return Err("The server address did not resolve to a network address.".to_string());
    }

    if !allows_resolved_addresses(host, &addresses) {
        return Err("The server address resolved to a private or local network.".to_string());
    }

    Ok((url, addresses))
}

fn allows_resolved_addresses(host: &str, addresses: &[SocketAddr]) -> bool {
    let loopback_target = is_loopback_host(host);
    addresses.iter().all(|address| {
        if loopback_target {
            address.ip().is_loopback()
        } else {
            !is_non_public_ip(address.ip())
        }
    })
}

fn has_same_origin(left: &Url, right: &Url) -> bool {
    left.scheme() == right.scheme()
        && left.host_str() == right.host_str()
        && left.port_or_known_default() == right.port_or_known_default()
}

fn protocol_error_message(status: u16, bytes: &[u8], description: &str) -> Problem {
    #[derive(serde::Deserialize)]
    struct Body {
        code: Option<String>,
    }

    let code = serde_json::from_slice::<Body>(bytes)
        .ok()
        .and_then(|problem| problem.code);
    let message = match code.as_deref() {
        Some("invalid_request") => "The server could not read this setup request.".into(),
        Some("challenge_invalid") => {
            "That setup code is not valid. Check the code shown by Minecraft.".to_string()
        }
        Some("challenge_expired") => {
            "This setup code has expired. Reconnect to the server to get a new one.".to_string()
        }
        Some("fingerprint_mismatch") => {
            "The server setup changed. Check the server again and apply the new setup.".to_string()
        }
        Some("profile_invalid") => {
            "The chosen setup option is no longer available. Check the server again.".to_string()
        }
        Some("rate_limited") => {
            "Too many setup codes were tried. Wait a minute and try again.".to_string()
        }
        Some("attestation_unavailable") => {
            "The server could not save this setup check. Try again soon.".to_string()
        }
        _ => format!("The {description} returned HTTP {status}."),
    };
    Problem { code, message }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;
    #[test]
    fn only_a_real_404_signals_absence_and_only_json_200_supplies_bytes() {
        for (status, media, expected) in [
            (404, "text/plain", Some(None)),
            (500, "application/json", None),
            (304, "application/json", None),
            (206, "application/json", None),
            (200, "text/plain", None),
            (
                200,
                "application/json; charset=utf-8",
                Some(Some(b"{}".to_vec())),
            ),
        ] {
            let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
            let url = format!("http://{}/profiles.json", listener.local_addr().unwrap());
            let server = std::thread::spawn(move || {
                let (mut stream, _) = listener.accept().unwrap();
                let mut req = [0; 4096];
                assert!(stream.read(&mut req).unwrap() > 0);
                write!(stream,"HTTP/1.1 {status} Test\r\nContent-Type: {media}\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{{}}").unwrap();
            });
            assert_eq!(setup_document(&url).ok(), expected);
            server.join().unwrap();
        }
    }

    // Answers one request and closes the connection.
    fn answer(response: &'static str) -> String {
        let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let url = format!("http://{}/file", listener.local_addr().unwrap());
        std::thread::spawn(move || {
            let (mut stream, _) = listener.accept().unwrap();
            assert!(stream.read(&mut [0; 4096]).unwrap() > 0);
            stream.write_all(response.as_bytes()).unwrap();
        });
        url
    }

    fn code<T>(result: Result<T, String>) -> Option<String> {
        Problem::from(result.err().unwrap()).code
    }

    #[test]
    fn network_problems_have_a_code_that_depends_on_what_was_asked() {
        let missing = "HTTP/1.1 404 Test\r\nContent-Length: 0\r\n\r\n";
        let page = "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: 0\r\n\r\n";
        let elsewhere =
            "HTTP/1.1 302 Test\r\nLocation: https://example.com/\r\nContent-Length: 0\r\n\r\n";
        let cut_off = "HTTP/1.1 200 OK\r\nContent-Length: 9\r\n\r\nabc";
        let file = |url: &str| code(get_bytes(url, 100, "file"));
        let setup = |url: &str| code(setup_document(url));

        assert_eq!(file(&answer(missing)).as_deref(), Some("download_failed"));
        assert_eq!(file(&answer(elsewhere)).as_deref(), Some("download_failed"));
        assert_eq!(file(&answer(cut_off)).as_deref(), Some("no_connection"));
        assert_eq!(setup(&answer(page)).as_deref(), Some("no_setup"));
        assert_eq!(setup(&answer(elsewhere)).as_deref(), Some("no_setup"));

        let path = std::env::temp_dir().join(format!("msm-cut-off-{}", std::process::id()));
        let saved = download_to_path(&answer(cut_off), &path, 100, "file");
        assert_eq!(code(saved).as_deref(), Some("no_connection"));
        assert!(!path.exists());

        let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let closed = format!("http://{}/file", listener.local_addr().unwrap());
        drop(listener);
        assert_eq!(file(&closed).as_deref(), Some("no_connection"));
        assert_eq!(setup(&closed).as_deref(), Some("setup_unreachable"));
        let post = post_json::<_, serde_json::Value>(&closed, &(), 100, "check");
        assert_eq!(post.unwrap_err().code.as_deref(), Some("no_connection"));

        // The player typed the first address. The second belongs to a download.
        let unknown = "https://setup.invalid/file";
        assert_eq!(setup(unknown).as_deref(), Some("address_not_found"));
        assert_eq!(file(unknown).as_deref(), Some("no_connection"));
    }

    #[test]
    fn expired_code_is_structured() {
        let problem = protocol_error_message(410, br#"{"code":"challenge_expired"}"#, "setup");
        assert_eq!(problem.code.as_deref(), Some("challenge_expired"));
        assert!(protocol_error_message(410, b"challenge_expired", "setup")
            .code
            .is_none());
    }

    #[test]
    fn allows_https_and_loopback_http() {
        assert!(validate_url("https://example.com/file.jar").is_ok());
        assert!(validate_url("http://localhost:8080/manifest.json").is_ok());
        assert!(validate_url("http://127.0.0.1:8080/file.jar").is_ok());
        assert!(validate_url("http://[::1]:8080/file.jar").is_ok());
    }

    #[test]
    fn rejects_remote_http_and_non_http_schemes() {
        assert!(validate_url("http://example.com/file.jar").is_err());
        assert!(validate_url("file:///tmp/file.jar").is_err());
        assert!(validate_url("https://192.168.1.10/file.jar").is_err());
        assert!(validate_url("https://server.local/file.jar").is_err());
    }

    #[test]
    fn redirects_must_keep_the_same_secure_origin() {
        let source = Url::parse("https://example.com/file.jar").unwrap();
        let same_origin = Url::parse("https://example.com/next.jar").unwrap();
        let other_origin = Url::parse("https://cdn.example.com/file.jar").unwrap();

        assert!(has_same_origin(&source, &same_origin));
        assert!(!has_same_origin(&source, &other_origin));
    }

    #[test]
    fn checks_resolved_addresses_against_the_public_prefixes() {
        let host = "cdn.example.com";
        let public = "192.0.0.9:443".parse().unwrap();
        let mapped = "[::ffff:8.8.8.8]:443".parse().unwrap();
        assert!(allows_resolved_addresses(host, &[public, mapped]));

        let shared = "[::ffff:100.64.0.1]:443".parse().unwrap();
        let documentation = "[2001:db8::1]:443".parse().unwrap();
        assert!(!allows_resolved_addresses(host, &[public, shared]));
        assert!(!allows_resolved_addresses(host, &[documentation]));
    }

    #[test]
    fn resolves_loopback_once_for_pinned_local_development() {
        let (url, addresses) = prepare_url("http://localhost:8765/manifest.json", "").unwrap();

        assert_eq!(url.host_str(), Some("localhost"));
        assert!(!addresses.is_empty());
        assert!(addresses.iter().all(|address| address.ip().is_loopback()));
    }
}
