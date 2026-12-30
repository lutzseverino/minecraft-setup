# Public download addresses

This rule classifies URL inputs. Acceptance does not prove routability or
that a DNS name resolves to a public address. Validators MUST classify the
input without DNS or network lookups. When checking resolved addresses
before connecting, clients MUST apply the same IP rules to each address.

## URL and host

Direct resource URLs MUST parse, use HTTPS and contain no credentials.
Reject an invalid URL or missing host. Determine the host kind by parsing
the host, never by matching a text prefix.

- IPv6 literals MAY use any valid bracketed spelling. Reject zone
  identifiers. An IPv4-mapped IPv6 address takes the public or non-public
  verdict of its embedded IPv4 address.
- For an unbracketed host, ignore one trailing dot when examining the last
  label. If that label is all ASCII digits or `0x` followed by hexadecimal
  digits (case insensitive), the host MUST be an IPv4 literal. Require
  exactly four decimal octets from 0 through 255, without leading zeros
  or a trailing dot. Compare the host as written against canonical dotted
  decimal before accepting it. Reject percent-encoded IPv4, abbreviated,
  integer, hexadecimal and octal forms even if a parser normalizes them.
- For DNS names, ignore case and one trailing dot. Reject `localhost`,
  `*.localhost` and `*.local`. Accept other DNS names, including
  `fcdn.example.com` and `fd.example.com`.

Only in explicit local-development mode, and only when the manifest itself
was loaded from literal loopback, MAY a validator accept HTTP or HTTPS for
literal loopback resources. This exception covers only `localhost`,
`*.localhost`, `127.0.0.0/8` and `::1`. All other requirements still apply.

## Address selection

The longest matching prefix below MUST decide the verdict. If no prefix
matches, reject multicast (`224.0.0.0/4` and `ff00::/8`), accept other IPv4
addresses and accept IPv6 only in the allocated global unicast space
`2000::/3`. For example, reject `::2`, `::127.0.0.1`, `fec0::1` and `4000::1`.

These tables pin the IANA special-purpose registries retrieved 2026-11-06.
Both registry HTML pages reported 2025-10-09 as their last update.
Only an explicit Globally Reachable value of True qualifies for acceptance.
False, blank and N/A mean reject, with the mapped IPv4 rule above taking
precedence.

### IPv4

Source [IANA IPv4 Special-Purpose Address Registry](https://www.iana.org/assignments/iana-ipv4-special-registry/)
([CSV](https://www.iana.org/assignments/iana-ipv4-special-registry/iana-ipv4-special-registry-1.csv),
SHA-256 `cbc4b7653c8bc640ba1e8e5d4ebbf11e7c7a1d867e7f1593aad001d3f8632aac`).

| Prefix | Verdict |
| --- | --- |
| `0.0.0.0/8` | reject |
| `0.0.0.0/32` | reject |
| `10.0.0.0/8` | reject |
| `100.64.0.0/10` | reject |
| `127.0.0.0/8` | reject |
| `169.254.0.0/16` | reject |
| `172.16.0.0/12` | reject |
| `192.0.0.0/24` | reject |
| `192.0.0.0/29` | reject |
| `192.0.0.8/32` | reject |
| `192.0.0.9/32` | accept |
| `192.0.0.10/32` | accept |
| `192.0.0.170/32` | reject |
| `192.0.0.171/32` | reject |
| `192.0.2.0/24` | reject |
| `192.31.196.0/24` | accept |
| `192.52.193.0/24` | accept |
| `192.88.99.0/24` | reject |
| `192.88.99.2/32` | reject |
| `192.168.0.0/16` | reject |
| `192.175.48.0/24` | accept |
| `198.18.0.0/15` | reject |
| `198.51.100.0/24` | reject |
| `203.0.113.0/24` | reject |
| `240.0.0.0/4` | reject |
| `255.255.255.255/32` | reject |

### IPv6

Source [IANA IPv6 Special-Purpose Address Registry](https://www.iana.org/assignments/iana-ipv6-special-registry/)
([CSV](https://www.iana.org/assignments/iana-ipv6-special-registry/iana-ipv6-special-registry-1.csv),
SHA-256 `bf56772aef97fbf9b4a27c98b8511f2bb1ba96da4b9ccc12ab203a2496faba66`).

| Prefix | Verdict |
| --- | --- |
| `::1/128` | reject |
| `::/128` | reject |
| `::ffff:0:0/96` | embedded IPv4 verdict |
| `64:ff9b::/96` | accept |
| `64:ff9b:1::/48` | reject |
| `100::/64` | reject |
| `100:0:0:1::/64` | reject |
| `2001::/23` | reject |
| `2001::/32` | reject |
| `2001:1::1/128` | accept |
| `2001:1::2/128` | accept |
| `2001:1::3/128` | accept |
| `2001:2::/48` | reject |
| `2001:3::/32` | accept |
| `2001:4:112::/48` | accept |
| `2001:10::/28` | reject |
| `2001:20::/28` | accept |
| `2001:30::/28` | accept |
| `2001:db8::/32` | reject |
| `2002::/16` | reject |
| `2620:4f:8000::/48` | accept |
| `3fff::/20` | reject |
| `5f00::/16` | reject |
| `fc00::/7` | reject |
| `fe80::/10` | reject |
