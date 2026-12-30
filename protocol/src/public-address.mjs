import { BlockList, isIP } from "node:net";

// Only prefixes that change the enclosing verdict in spec/v1/public-addresses.md
// are needed. Check more specific exceptions first.
function prefixes(entries) {
  const list = new BlockList();
  for (const [address, bits] of entries) {
    list.addSubnet(address, bits, isIP(address) === 6 ? "ipv6" : "ipv4");
  }
  return list;
}

const publicV4Exceptions = prefixes([
  ["192.0.0.9", 32],
  ["192.0.0.10", 32],
]);
const rejectedV4 = prefixes([
  ["0.0.0.0", 8],
  ["10.0.0.0", 8],
  ["100.64.0.0", 10],
  ["127.0.0.0", 8],
  ["169.254.0.0", 16],
  ["172.16.0.0", 12],
  ["192.0.0.0", 24],
  ["192.0.2.0", 24],
  ["192.88.99.0", 24],
  ["192.168.0.0", 16],
  ["198.18.0.0", 15],
  ["198.51.100.0", 24],
  ["203.0.113.0", 24],
  ["224.0.0.0", 3],
]);

const mapped = prefixes([["::ffff:0:0", 96]]);
const publicV6Exceptions = prefixes([
  ["64:ff9b::", 96],
  ["2001:1::1", 128],
  ["2001:1::2", 128],
  ["2001:1::3", 128],
  ["2001:3::", 32],
  ["2001:4:112::", 48],
  ["2001:20::", 28],
  ["2001:30::", 28],
]);
const rejectedV6 = prefixes([
  ["2001::", 23],
  ["2001:db8::", 32],
  ["2002::", 16],
  ["3fff::", 20],
]);
const globalUnicast = prefixes([["2000::", 3]]);

function publicIp(host, family) {
  // Node's BlockList matches IPv4 rules against mapped IPv6 addresses too.
  if (family === "ipv4" || mapped.check(host, family)) {
    return (
      publicV4Exceptions.check(host, family) || !rejectedV4.check(host, family)
    );
  }
  return (
    publicV6Exceptions.check(host, family) ||
    (globalUnicast.check(host, family) && !rejectedV6.check(host, family))
  );
}

export function allowsDownload(value, url, allowLocalDevelopment = false) {
  if (!url || url.username || url.password) return false;
  const authority = /^[^:]+:\/\/([^/?#]+)/.exec(value)?.[1];
  if (!authority || authority.includes("@")) return false;

  const host = url.hostname.replace(/^\[|\]$/g, "");
  const version = isIP(host);
  // WHATWG parses numeric final labels as IPv4, normalizing even legacy
  // spellings. Only the canonical dotted decimal input is permitted.
  if (version === 4 && authority.split(":")[0] !== host) return false;

  const name = host.replace(/\.$/, "");
  const loopback =
    version === 4
      ? host.startsWith("127.")
      : version === 6
        ? host === "::1"
        : name === "localhost" || name.endsWith(".localhost");
  if (loopback) {
    return allowLocalDevelopment && ["http:", "https:"].includes(url.protocol);
  }
  if (url.protocol !== "https:") return false;
  if (!version) return !name.endsWith(".local");
  return publicIp(host, version === 6 ? "ipv6" : "ipv4");
}
