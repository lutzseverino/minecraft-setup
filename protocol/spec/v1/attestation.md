# Setup Attestation V1

Setup attestation is an optional exchange for servers that want to ask a player
to apply an approved setup before playing. It is separate from manifest
publication: producers and consumers may implement either feature independently.

## Security boundary

An attestation says that a setup client reports successfully validating a
specific manifest for the holder of a server-issued code. It does not prove
that the client is trusted, that files remain unchanged, or that an unmodified
Minecraft client is in use. The request format is public and can be reproduced.

Servers MUST present this feature as setup compliance rather than anti-cheat or
device attestation. Stronger continuous enforcement requires a separately
reviewed client component and handshake protocol.

## Identity and issuance

Strict enforcement MUST be disabled by default. It requires a stable player
ID authenticated by the server, normally a trusted player UUID from online
authentication or secure identity forwarding. A forwarding flag alone, an
HTTP client address, an offline name or a name-derived UUID alone never
establishes authority. Strict enforcement is prohibited in every untrusted
identity mode.

Without trusted UUIDs, a server MAY explicitly opt into trusted server-side
authentication. In this mode it MUST admit the connection first, wait for
successful server-side account authentication and confirm that authentication
for **this connection** before checking compliance, issuing or reusing a
challenge, or enforcing a setup kick. Never do this at pre-login, on join
alone, from an earlier connection's state or on missing or ambiguous evidence.
The trusted binding MUST identify the same account across reconnects and
distinguish different accounts. A name-derived storage key is usable only
behind that binding with consistent canonical account casing.

Informative example only — after join, a publisher integration could observe
AuthMe's `LoginEvent` and then confirm `AuthMeApi#isAuthenticated` for that
same connected player before acting. Provider integration is separate.

The rest of this section covers challenges the server issues itself.
[Invitation codes](#invitation-codes) follow their own rules.

At issuance the server MUST bind a challenge to the authenticated stable
player ID, an immutable snapshot of approved (profile ID, manifest fingerprint)
pairs and an expiry. For [indexed publication](profile-index.md) use the
validated entries. For a single manifest bind each of its profiles to that
one fingerprint. The client never supplies the player ID or approval set.

The server can issue the code in a kick message. Disconnection does not
revoke it. The player can validate setup and redeem **after the kick** with
no active game session, then reconnect and authenticate again. Possession
links the request to the server-side binding. OAuth session invalidation is
a separate contract.

Issued challenges MUST contain at least 80 bits of cryptographically secure
randomness, be single-use, and expire within 15 minutes. Implementations SHOULD render a
16-character Crockford Base32 code in four groups for manual entry. They MUST
rate-limit failed redemption attempts and MUST NOT write raw challenge values to
logs or durable storage.

On authenticated reconnect a server SHOULD reuse a still-valid unused
challenge only for the same player and unchanged approved set, without
extending expiry or changing the binding. The fixture lifetime of 600 seconds
is deployment-specific. The protocol defines no default. If a restart loses
authority, reject the code as unknown or report unavailable when state cannot
be checked safely. Never reconstruct authority from the request.

## Invitation codes

A server MAY also accept an invitation code as proof of the recipient: an
unexpired, single-use code with at least 80 bits of cryptographically secure
randomness that it issued for one stable player ID and delivered out of band.
On the wire it has 20 symbols from the same alphabet, so its length tells it
apart from an issued challenge. It differs from one in four ways:

- **Lifetime.** Its issuer sets the expiry, which MAY exceed 15 minutes.
- **Storage.** It MAY survive a restart, but only as a digest.
- **Consumption.** Only the login that accepts the invitation consumes it.
  Redemption MUST NOT consume the code or admit the player, and MAY be repeated
  until that login.
- **Approvals.** It has no snapshot. The requested pair is checked only against
  the approvals current at redemption.

Redemption records compliance for the invited player ID. That record has no
effect until the server authenticates the same player at login. The rules for
rate limiting, serialized commits and raw codes in logs or durable storage
apply unchanged to redemption.

An unknown, cancelled or consumed invitation code is `challenge_invalid`, as is
any invitation code on a server that accepts none. An expired one is
`challenge_expired`. If the server accepts invitation codes but cannot check
them, return `attestation_unavailable`.

## Endpoint

The attestation endpoint uses the manifest origin and this fixed path:

```text
POST /.well-known/minecraft-setup-manager/attestations
```

Public endpoints MUST use HTTPS. Literal loopback HTTP is allowed only behind a
same-host reverse proxy or for local integration tests. The request body MUST be
UTF-8 JSON, use `Content-Type: application/json`, and be no larger than 16 KiB.

```json
{
  "protocolVersion": 1,
  "challenge": "0123-4567-89AB-CDEF",
  "manifestFingerprint": "msm-v1-sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
  "profileId": "balanced",
  "client": {
    "name": "minecraft-setup-manager",
    "version": "0.2.0"
  }
}
```

`challenge` holds an issued challenge (16 symbols) or an
[invitation code](#invitation-codes) (20 symbols). Its comparison ignores
ASCII hyphens and ASCII letter case. All other
fields use exact comparison. `profileId` MUST identify a profile in the bound
manifest. `client` is diagnostic metadata and MUST NOT be treated as proof of
client identity.

Manual and managed validation use this same endpoint and request shape.
Route metadata MUST stay off the wire and supplies no proof.

## Redemption and concurrent publication

Accept only a known, unused challenge before its expiry. The exact requested
pair MUST appear in the current approved set and, for an issued challenge,
also in its issue snapshot. Check profile membership in the manifest identified by the fingerprint.
A known approved fingerprint paired with a different or unknown profile
is `profile_invalid`. A fingerprint absent at issue or superseded at
redemption is `fingerprint_mismatch`. Never grant newly published approvals
to an outstanding issued challenge. An unchanged pair survives changes elsewhere
in the set.

Publication, issuance and redemption MUST behave as if serialized. At commit,
atomically check authority, expiry and current approval, consume an issued
challenge once and save the bound player ID, exact fingerprint, profile ID and
validation time. If publication commits first, check against the new set even if request
processing began earlier. If redemption commits first, a later publication
can immediately make that record stale. Concurrent redemptions of an issued
challenge cannot both succeed. If storage cannot safely commit, return
`attestation_unavailable`.
Success returns `200 OK`:

```json
{
  "status": "accepted",
  "manifestFingerprint": "msm-v1-sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
}
```

The server MUST reject a challenge when it is unknown, expired, already used,
bound to another fingerprint, or paired with an unknown profile. A failed
request MUST leave all compliance records unchanged.

## Errors

Errors use `application/problem+json` with a stable machine-readable `code`:

```json
{
  "type": "about:blank",
  "title": "Setup code expired",
  "status": 410,
  "code": "challenge_expired"
}
```

V1 defines these codes:

| Status | Code | Meaning |
| --- | --- | --- |
| `400` | `invalid_request` | The body or a field is invalid. |
| `404` | `challenge_invalid` | The challenge is unknown, cancelled or already used. |
| `409` | `fingerprint_mismatch` | The fingerprint is outside the issued or current set. |
| `409` | `profile_invalid` | The profile is unknown or belongs to another manifest. |
| `410` | `challenge_expired` | The challenge is no longer current. |
| `429` | `rate_limited` | Too many attempts were made. |
| `503` | `attestation_unavailable` | The server cannot safely record compliance. |

Servers SHOULD avoid revealing whether a valid challenge belongs to a
particular player. Clients MUST show ordinary language for known error codes and
MUST treat unknown codes as a failed attestation.

## Login policy

A record counts only for the same authenticated player and an exact current
(profile ID, fingerprint) pair. Recheck on each authenticated attempt. An
extras-only update leaves unchanged baseline records compliant. A mandatory
baseline update invalidates every containing profile without rewriting records.

Enforcement MUST be configurable and disabled by default. Deployments SHOULD
support an advisory mode, bypass permissions and configurable disconnect
messages. An enforcing server that cannot run its check or read a player's setup
state SHOULD refuse the login, because a failure must not admit players the
check would have refused. In advisory mode such a failure SHOULD NOT lock
players out by default.
