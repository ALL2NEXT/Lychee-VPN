import { TEXT_ENCODER } from "../../shared/values.ts";

const MAX_PROOF_AGE = 120;
const MAX_PROOF_FUTURE = 30;
const decoder = new TextDecoder("utf-8", { fatal: true, ignoreBOM: false });

export interface DeviceKey {
  thumbprint: string;
  jwk: { kty: "EC"; crv: "P-256"; x: string; y: string };
}

export interface DeviceProof extends DeviceKey {
  jti: string;
  expiresAt: number;
}

function base64Url(bytes: Uint8Array) {
  return btoa(String.fromCharCode(...bytes)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function decode(value: string) {
  const result = Uint8Array.from(atob(value.replace(/-/g, "+").replace(/_/g, "/")), (c) => c.charCodeAt(0));
  if (base64Url(result) !== value) throw new Error("invalid_base64url");
  return result;
}

export function randomCredential() {
  return base64Url(crypto.getRandomValues(new Uint8Array(32)));
}

export function isCredential(value: unknown): value is string {
  return typeof value === "string" && /^[A-Za-z0-9_-]{42}[AEIMQUYcgkosw048]$/.test(value);
}

export async function digest(value: string | ArrayBuffer) {
  return base64Url(new Uint8Array(await crypto.subtle.digest(
    "SHA-256", typeof value === "string" ? TEXT_ENCODER.encode(value) : value,
  )));
}

export function unixTime() {
  return Math.floor(Date.now() / 1000);
}

// RFC 9449 proof, with qsh/bht extensions covering the exact query and body.
export async function verifyDeviceProof(
  request: Request,
  expected: { tokenHash?: string; nonce?: string; thumbprint?: string },
): Promise<DeviceProof | null> {
  const proof = request.headers.get("DPoP") || "";
  if (proof.length > 2048 || !/^[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+$/.test(proof)) return null;
  const [header, payload, signature] = proof.split(".");
  try {
    const jose = JSON.parse(decoder.decode(decode(header)));
    if (jose?.typ?.toLowerCase() !== "dpop+jwt" || jose.alg !== "ES256" || jose.crit !== undefined) return null;
    const { jwk: key } = jose;
    if (key?.kty !== "EC" || key.crv !== "P-256" || key.d !== undefined ||
        !isCredential(key.x) || !isCredential(key.y)) return null;
    const jwk = { crv: "P-256", kty: "EC", x: key.x, y: key.y } as const;
    const thumbprint = await digest(JSON.stringify(jwk)); // RFC 7638 member ordering.
    if (expected.thumbprint !== undefined && thumbprint !== expected.thumbprint) return null;
    const { jti, iat, htm, htu, ath, nonce, qsh, bht } = JSON.parse(decoder.decode(decode(payload)));
    const url = new URL(request.url);
    const now = unixTime();
    if (typeof jti !== "string" || !/^[A-Za-z0-9_-]{16,128}$/.test(jti) || !Number.isSafeInteger(iat) ||
        iat < now - MAX_PROOF_AGE || iat > now + MAX_PROOF_FUTURE ||
        htm !== request.method || htu !== url.origin + url.pathname || ath !== expected.tokenHash ||
        nonce !== expected.nonce || !isCredential(qsh) || !isCredential(bht)) return null;
    const rawSignature = decode(signature);
    if (rawSignature.length !== 64) return null;
    const publicKey = await crypto.subtle.importKey("jwk", jwk, { name: "ECDSA", namedCurve: "P-256" }, false, ["verify"]);
    if (!await crypto.subtle.verify({ name: "ECDSA", hash: "SHA-256" }, publicKey,
      rawSignature, TEXT_ENCODER.encode(`${header}.${payload}`))) return null;
    if (qsh !== await digest(url.search) || bht !== await digest(await request.clone().arrayBuffer())) return null;
    return { jwk, thumbprint, jti, expiresAt: iat + MAX_PROOF_AGE + 1 };
  } catch {
    return null;
  }
}
