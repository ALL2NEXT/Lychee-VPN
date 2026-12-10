const RESERVED_SUFFIXES = ["localhost", "local", "internal", "home", "home.arpa", "test", "example", "invalid", "onion"];

export function parsePublicHttpUrl(raw: string, errorCode = "invalid_cdn_source_url") {
  if (!raw || raw.length > 4096 || raw !== raw.trim()) throw new Error(errorCode);
  let url: URL;
  try {
    url = new URL(raw);
  } catch {
    throw new Error(errorCode);
  }
  const hostname = url.hostname.toLowerCase().replace(/\.$/, "");
  const isIpLiteral = hostname.includes(":") || /^\d+(?:\.\d+){0,3}$/.test(hostname);
  const invalidHostname = !hostname.includes(".") || isIpLiteral ||
    RESERVED_SUFFIXES.some((suffix) => hostname === suffix || hostname.endsWith(`.${suffix}`)) ||
    hostname.split(".").some((label) => !/^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/.test(label));
  if (!new Set(["http:", "https:"]).has(url.protocol) || invalidHostname || url.username || url.password) {
    throw new Error(errorCode);
  }
  return url;
}
