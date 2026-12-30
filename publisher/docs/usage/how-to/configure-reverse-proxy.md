# Configure A Reverse Proxy

Expose the plugin's loopback HTTP adapter through an existing HTTPS server. TLS
certificates and public ports remain owned by the web server, not Paper.

## Steps

1. Set `http.enabled: true` and keep `http.bind-address: 127.0.0.1`.
2. Choose an unused loopback port, such as `8765`.
3. Run `/setuppublisher reload`.
4. Under `/.well-known/minecraft-setup-manager/`, proxy GET requests for
   `manifest.json`, `profiles.json` and `manifests/<64 lowercase hex digits>.json`.
   Preserve ETag revalidation and the index 404 in single mode.
5. Proxy POST only to `/.well-known/minecraft-setup-manager/attestations` on
   the same HTTPS origin. Keep the original paths.
6. Overwrite `X-Forwarded-For` with the connecting client address; never append
   an untrusted incoming value.
7. Set `http.trust-forwarded-for: true` after that header behavior is verified.
8. Buffer the complete request body before proxying it to Paper.
9. Limit attestation request bodies to 16 KiB and add an edge rate limit.
10. Set strict client-header, client-body, and upstream-response timeouts. The
    built-in adapter is intentionally small and loopback-only; the reverse proxy
    owns public connection deadlines.

For nginx, put this in the `http` block:

```nginx
limit_req_zone $binary_remote_addr zone=minecraft_setup:1m rate=5r/s;
```

Put this in the existing HTTPS `server` block. It covers steps 4 to 10:

```nginx
client_header_timeout 10s;

location ~ "^/\.well-known/minecraft-setup-manager/(manifest|profiles|manifests/[0-9a-f]{64})\.json$" {
    limit_except GET { deny all; }
    proxy_pass http://127.0.0.1:8765;
}

location = /.well-known/minecraft-setup-manager/attestations {
    limit_except POST { deny all; }
    limit_req zone=minecraft_setup burst=10 nodelay;
    client_max_body_size 16k;
    client_body_timeout 10s;
    proxy_request_buffering on;
    proxy_read_timeout 10s;
    proxy_set_header X-Forwarded-For $remote_addr;
    proxy_pass http://127.0.0.1:8765;
}
```

## Verification

An HTTPS `GET` to the manifest path returns `200`, JSON, an `ETag`, and
`Cache-Control: no-cache`. The plugin itself must remain unreachable on a public
interface or port.
