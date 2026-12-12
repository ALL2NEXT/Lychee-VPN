import type { ApkValidationResult } from "../../../infrastructure/storage/managed-apk.ts";
import { APK_MAX_UPLOAD_BYTES } from "../../../infrastructure/storage/managed-apk.ts";
import { APK_PACKAGE_NAME } from "../../../shared/apk-branding.ts";

export type ApkRangeReader = (offset: number, length: number) => Promise<Uint8Array>;
type ApkHash = "SHA-256" | "SHA-512";

const MAX_ZIP_DIRECTORY_BYTES = 16 * 1024 * 1024;
const MAX_SIGNING_BLOCK_BYTES = 32 * 1024 * 1024;
const MAX_MANIFEST_BYTES = 4 * 1024 * 1024;
const CONTENT_CHUNK_BYTES = 1024 * 1024;
const SIGNING_BLOCK_MAGIC = new TextEncoder().encode("APK Sig Block 42");
const V2_BLOCK_ID = 0x7109871a;
const V3_BLOCK_ID = 0xf05368c0;
const V31_BLOCK_ID = 0x1b93ad61;
const V3_STRIPPING_PROTECTION = 0xbeeff00d;
const PROOF_OF_ROTATION = 0x3ba06f8c;
const ROTATION_MIN_SDK = 0x559f8b02;

export interface ApkValidationPlan {
  metadata: Omit<ApkValidationResult, "sha256">;
  signingBlockStart: number;
  centralDirectoryOffset: number;
  eocdOffset: number;
  contentDigests: Partial<Record<ApkHash, string>>;
}

export async function validateApk(
  read: ApkRangeReader,
  size: number,
  expectedVersion: string,
  certificate: string,
  hashFile: () => Promise<string>,
  worker = false,
): Promise<ApkValidationResult> {
  const plan = await prepareApkValidation(read, size, expectedVersion, certificate, worker);
  const chunks: Partial<Record<ApkHash, string[]>> = {};
  for (let offset = 0; offset < size;) {
    offset = await digestApkSection(read, plan, offset, chunks);
  }
  return finishApkValidation(plan, chunks, await hashFile());
}

export async function prepareApkValidation(
  read: ApkRangeReader, size: number, expectedVersion: string, certificate: string, worker: boolean,
): Promise<ApkValidationPlan> {
  if (!Number.isSafeInteger(size) || size < 22 || size > APK_MAX_UPLOAD_BYTES) throw new Error("apk_file_size_invalid");
  const zip = await readZipLayout(read, size, worker);
  const manifestEntry = zip.entries.find((entry) => entry.name === "AndroidManifest.xml");
  if (!manifestEntry || manifestEntry.uncompressedSize < 1 || manifestEntry.uncompressedSize > MAX_MANIFEST_BYTES ||
      manifestEntry.compressedSize > MAX_MANIFEST_BYTES) throw new Error("apk_manifest_missing_or_invalid");
  if (worker && Math.max(manifestEntry.compressedSize, manifestEntry.uncompressedSize) > 256 * 1024) {
    throw new Error("apk_validation_worker_limit");
  }

  const signature = await readApkSignature(read, zip, normalizeFingerprint(certificate), worker);
  const manifest = await readZipEntry(read, zip, manifestEntry, signature.blockStart);
  const app = parseAndroidManifest(manifest);
  if (app.packageName !== APK_PACKAGE_NAME) throw new Error("apk_package_name_mismatch");
  if (expectedVersion && app.versionName !== expectedVersion) throw new Error("apk_version_path_mismatch");
  if (!/^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$/.test(app.versionName)) throw new Error("apk_version_name_invalid");
  if (!Number.isSafeInteger(app.versionCode) || app.versionCode < 1) throw new Error("apk_version_code_invalid");
  return {
    metadata: { ...app, size, signatureSha256: signature.fingerprint },
    signingBlockStart: signature.blockStart,
    centralDirectoryOffset: zip.centralDirectoryOffset,
    eocdOffset: zip.eocdOffset,
    contentDigests: signature.digests,
  };
}

export async function digestApkSection(
  read: ApkRangeReader, plan: ApkValidationPlan, offset: number,
  chunks: Partial<Record<ApkHash, string[]>>, hashRaw?: (bytes: Uint8Array) => void,
) {
  const { signingBlockStart, centralDirectoryOffset, eocdOffset, metadata } = plan;
  const inBlock = offset >= signingBlockStart && offset < centralDirectoryOffset;
  const end = offset < signingBlockStart ? signingBlockStart
    : inBlock ? centralDirectoryOffset : offset < eocdOffset ? eocdOffset : metadata.size;
  const length = Math.min(CONTENT_CHUNK_BYTES, end - offset);
  if (inBlock && !hashRaw) return end;
  const bytes = await readExact(read, offset, length);
  hashRaw?.(bytes);
  if (inBlock) return offset + length;

  // v2/v3 hash each ZIP section independently, substituting the signing-block offset in EOCD.
  if (offset === eocdOffset) new DataView(bytes.buffer, bytes.byteOffset).setUint32(16, signingBlockStart, true);
  const input = new Uint8Array(5 + length);
  input[0] = 0xa5;
  new DataView(input.buffer).setUint32(1, length, true);
  input.set(bytes, 5);
  for (const algorithm of Object.keys(plan.contentDigests) as ApkHash[]) {
    const digest = new Uint8Array(await crypto.subtle.digest(algorithm, input));
    (chunks[algorithm] ??= []).push(btoa(String.fromCharCode(...digest)));
  }
  return offset + length;
}

export async function finishApkValidation(
  plan: ApkValidationPlan, chunks: Partial<Record<ApkHash, string[]>>, sha256: string,
): Promise<ApkValidationResult> {
  for (const algorithm of Object.keys(plan.contentDigests) as ApkHash[]) {
    const hashes = chunks[algorithm] || [];
    const hashBytes = algorithm === "SHA-256" ? 32 : 64;
    const input = new Uint8Array(5 + hashes.length * hashBytes);
    input[0] = 0x5a;
    new DataView(input.buffer).setUint32(1, hashes.length, true);
    let index = 5;
    for (const hash of hashes) {
      const bytes = atob(hash);
      if (bytes.length !== hashBytes) throw new Error("apk_validation_checkpoint_invalid");
      for (let offset = 0; offset < hashBytes; offset += 1) input[index++] = bytes.charCodeAt(offset);
    }
    if (toHex(new Uint8Array(await crypto.subtle.digest(algorithm, input))) !== plan.contentDigests[algorithm]) {
      throw new Error("apk_signature_invalid");
    }
  }
  return { ...plan.metadata, sha256 };
}

interface ZipEntry {
  name: string;
  flags: number;
  method: number;
  crc32: number;
  compressedSize: number;
  uncompressedSize: number;
  localHeaderOffset: number;
}

interface ZipLayout {
  entries: ZipEntry[];
  centralDirectoryOffset: number;
  centralDirectorySize: number;
  eocdOffset: number;
}

async function readZipLayout(read: ApkRangeReader, size: number, worker: boolean): Promise<ZipLayout> {
  const tailStart = Math.max(0, size - 65_557);
  const tail = await readExact(read, tailStart, size - tailStart);
  let eocdIndex = -1;
  for (let index = tail.length - 22; index >= 0; index -= 1) {
    if (u32(tail, index) === 0x06054b50 && index + 22 + u16(tail, index + 20) === tail.length) {
      eocdIndex = index;
      break;
    }
  }
  if (eocdIndex < 0) throw new Error("apk_zip_end_record_invalid");
  const eocdOffset = tailStart + eocdIndex;
  const disk = u16(tail, eocdIndex + 4);
  const directoryDisk = u16(tail, eocdIndex + 6);
  const entriesOnDisk = u16(tail, eocdIndex + 8);
  const entryCount = u16(tail, eocdIndex + 10);
  const directorySize = u32(tail, eocdIndex + 12);
  const directoryOffset = u32(tail, eocdIndex + 16);
  if (disk || directoryDisk || entriesOnDisk !== entryCount || entryCount < 1 || entryCount > 100_000 ||
      directorySize < 46 || directorySize > MAX_ZIP_DIRECTORY_BYTES ||
      directoryOffset + directorySize !== eocdOffset || directoryOffset > eocdOffset) {
    throw new Error("apk_zip_directory_invalid");
  }
  if (worker && (directorySize > 1024 * 1024 || entryCount > 12_000)) throw new Error("apk_validation_worker_limit");
  const directory = await readExact(read, directoryOffset, directorySize);
  const entries: ZipEntry[] = [];
  const names = new Set<string>();
  const decoder = new TextDecoder("utf-8", { fatal: true, ignoreBOM: false });
  let cursor = 0;
  while (cursor < directory.length) {
    if (u32(directory, cursor) !== 0x02014b50 || cursor + 46 > directory.length) throw new Error("apk_zip_directory_invalid");
    const flags = u16(directory, cursor + 8);
    const method = u16(directory, cursor + 10);
    const crc32 = u32(directory, cursor + 16);
    const compressedSize = u32(directory, cursor + 20);
    const uncompressedSize = u32(directory, cursor + 24);
    const nameLength = u16(directory, cursor + 28);
    const extraLength = u16(directory, cursor + 30);
    const commentLength = u16(directory, cursor + 32);
    const localHeaderOffset = u32(directory, cursor + 42);
    const end = cursor + 46 + nameLength + extraLength + commentLength;
    if (end > directory.length || (flags & 1) !== 0 || uncompressedSize === 0xffffffff ||
        localHeaderOffset + 30 + compressedSize > directoryOffset) throw new Error("apk_zip_entry_invalid");
    const name = decoder.decode(directory.subarray(cursor + 46, cursor + 46 + nameLength));
    if (!name || names.has(name) || name.includes("\\") || name.startsWith("/")) throw new Error("apk_zip_entry_invalid");
    names.add(name);
    entries.push({ name, flags, method, crc32, compressedSize, uncompressedSize, localHeaderOffset });
    cursor = end;
  }
  if (cursor !== directory.length || entries.length !== entryCount) throw new Error("apk_zip_directory_invalid");
  // The Worker authenticates all content through the signing digest. Its structural
  // pass checks directory bounds and the actual manifest without per-entry R2 reads.
  for (const entry of worker ? [] : entries) {
    if (entry.localHeaderOffset + 30 > directoryOffset) throw new Error("apk_zip_entry_invalid");
    const header = await readExact(read, entry.localHeaderOffset, 30);
    if (u32(header, 0) !== 0x04034b50 || u16(header, 8) !== entry.method) throw new Error("apk_zip_local_header_invalid");
    const nameLength = u16(header, 26);
    const extraLength = u16(header, 28);
    const localName = new TextDecoder("utf-8", { fatal: true, ignoreBOM: false }).decode(await readExact(read, entry.localHeaderOffset + 30, nameLength));
    const contentStart = entry.localHeaderOffset + 30 + nameLength + extraLength;
    if (localName !== entry.name || contentStart + entry.compressedSize > directoryOffset) throw new Error("apk_zip_local_header_invalid");
  }
  return { entries, centralDirectoryOffset: directoryOffset, centralDirectorySize: directorySize, eocdOffset };
}

async function readZipEntry(read: ApkRangeReader, zip: ZipLayout, entry: ZipEntry, blockStart: number) {
  const localHeader = await readExact(read, entry.localHeaderOffset, 30);
  const nameLength = u16(localHeader, 26);
  const localName = new TextDecoder("utf-8", { fatal: true, ignoreBOM: false }).decode(await readExact(read, entry.localHeaderOffset + 30, nameLength));
  const dataStart = entry.localHeaderOffset + 30 + nameLength + u16(localHeader, 28);
  if (u32(localHeader, 0) !== 0x04034b50 || u16(localHeader, 8) !== entry.method || localName !== entry.name ||
      dataStart + entry.compressedSize > blockStart) throw new Error("apk_zip_local_header_invalid");
  const compressed = await readExact(read, dataStart, entry.compressedSize);
  let content: Uint8Array;
  if (entry.method === 0) content = compressed;
  else if (entry.method === 8) {
    try {
      const stream = new Blob([compressed]).stream().pipeThrough(new DecompressionStream("deflate-raw" as never));
      const reader = stream.getReader();
      content = new Uint8Array(entry.uncompressedSize);
      let offset = 0;
      try {
        while (true) {
          const item = await reader.read();
          if (item.done) break;
          if (offset + item.value.length > content.length) {
            await reader.cancel();
            throw new Error("apk_manifest_integrity_invalid");
          }
          content.set(item.value, offset);
          offset += item.value.length;
        }
      } finally { reader.releaseLock(); }
      if (offset !== content.length) throw new Error("apk_manifest_integrity_invalid");
    } catch { throw new Error("apk_manifest_decompression_failed"); }
  } else throw new Error("apk_manifest_compression_unsupported");
  if (content.length !== entry.uncompressedSize || crc32(content) !== entry.crc32 || zip.centralDirectoryOffset <= dataStart) {
    throw new Error("apk_manifest_integrity_invalid");
  }
  return content;
}

function parseAndroidManifest(bytes: Uint8Array) {
  if (u16(bytes, 0) !== 0x0003 || u32(bytes, 4) !== bytes.length) throw new Error("apk_manifest_binary_xml_invalid");
  let strings: string[] = [];
  let packageName = "";
  let versionName = "";
  let versionCode: number | null = null;
  let versionCodeMajor = 0;
  let cursor = u16(bytes, 2);
  let chunks = 0;
  while (cursor + 8 <= bytes.length && chunks++ < 100_000) {
    const type = u16(bytes, cursor);
    const headerSize = u16(bytes, cursor + 2);
    const chunkSize = u32(bytes, cursor + 4);
    if (headerSize < 8 || chunkSize < headerSize || cursor + chunkSize > bytes.length) throw new Error("apk_manifest_binary_xml_invalid");
    if (type === 0x0001) strings = parseStringPool(bytes, cursor, headerSize, chunkSize);
    if (type === 0x0102 && headerSize >= 16 && cursor + 36 <= bytes.length) {
      const nameIndex = u32(bytes, cursor + 20);
      const elementName = strings[nameIndex] || "";
      if (elementName === "manifest") {
        const attributeStart = u16(bytes, cursor + 24);
        const attributeSize = u16(bytes, cursor + 26);
        const attributeCount = u16(bytes, cursor + 28);
        if (attributeSize < 20 || attributeCount > 128) throw new Error("apk_manifest_attributes_invalid");
        const base = cursor + 16 + attributeStart;
        if (base + attributeSize * attributeCount > cursor + chunkSize) throw new Error("apk_manifest_attributes_invalid");
        for (let index = 0; index < attributeCount; index += 1) {
          const at = base + index * attributeSize;
          const key = strings[u32(bytes, at + 4)] || "";
          const rawIndex = u32(bytes, at + 8);
          const dataType = bytes[at + 15];
          const data = u32(bytes, at + 16);
          const raw = rawIndex === 0xffffffff ? "" : strings[rawIndex] || "";
          if (key === "package") packageName = raw || stringValue(dataType, data, strings);
          if (key === "versionName") versionName = raw || stringValue(dataType, data, strings);
          if (key === "versionCode") versionCode = data;
          if (key === "versionCodeMajor") versionCodeMajor = data;
        }
      }
    }
    cursor += chunkSize;
  }
  if (!packageName || !versionName || versionCode === null) throw new Error("apk_manifest_version_missing");
  const combinedVersionCode = Number((BigInt(versionCodeMajor) << 32n) | BigInt(versionCode));
  return { packageName, versionName, versionCode: combinedVersionCode };
}

function parseStringPool(bytes: Uint8Array, offset: number, headerSize: number, chunkSize: number) {
  if (headerSize < 28) throw new Error("apk_manifest_string_pool_invalid");
  const stringCount = u32(bytes, offset + 8);
  const flags = u32(bytes, offset + 16);
  const stringsStart = u32(bytes, offset + 20);
  if (stringCount > 100_000 || stringsStart >= chunkSize || headerSize + stringCount * 4 > chunkSize) {
    throw new Error("apk_manifest_string_pool_invalid");
  }
  const utf8 = (flags & 0x100) !== 0;
  const base = offset + stringsStart;
  const result: string[] = [];
  for (let index = 0; index < stringCount; index += 1) {
    let at = base + u32(bytes, offset + headerSize + index * 4);
    if (at < base || at >= offset + chunkSize) throw new Error("apk_manifest_string_pool_invalid");
    let length: number;
    if (utf8) {
      [, at] = readLength8(bytes, at);
      [length, at] = readLength8(bytes, at);
      if (at + length > offset + chunkSize) throw new Error("apk_manifest_string_pool_invalid");
      result.push(new TextDecoder("utf-8", { fatal: true, ignoreBOM: false }).decode(bytes.subarray(at, at + length)));
    } else {
      [length, at] = readLength16(bytes, at);
      if (at + length * 2 > offset + chunkSize) throw new Error("apk_manifest_string_pool_invalid");
      const view = new DataView(bytes.buffer, bytes.byteOffset + at, length * 2);
      let text = "";
      for (let char = 0; char < length; char += 1) text += String.fromCharCode(view.getUint16(char * 2, true));
      result.push(text);
    }
  }
  return result;
}

function readLength8(bytes: Uint8Array, offset: number): [number, number] {
  const first = bytes[offset];
  if (first === undefined) throw new Error("apk_manifest_string_pool_invalid");
  if ((first & 0x80) === 0) return [first, offset + 1];
  const second = bytes[offset + 1];
  if (second === undefined) throw new Error("apk_manifest_string_pool_invalid");
  return [((first & 0x7f) << 8) | second, offset + 2];
}

function readLength16(bytes: Uint8Array, offset: number): [number, number] {
  const first = u16(bytes, offset);
  if ((first & 0x8000) === 0) return [first, offset + 2];
  return [((first & 0x7fff) << 16) | u16(bytes, offset + 2), offset + 4];
}

function stringValue(type: number, data: number, strings: string[]) {
  if (type === 0x03) return strings[data] || "";
  if (type === 0x10 || type === 0x11) return String(data);
  return "";
}

async function readApkSignature(read: ApkRangeReader, zip: ZipLayout, fingerprint: string, worker: boolean) {
  if (zip.centralDirectoryOffset < 24) throw new Error("apk_signature_block_missing");
  const footer = await readExact(read, zip.centralDirectoryOffset - 24, 24);
  if (!equalBytes(footer.subarray(8), SIGNING_BLOCK_MAGIC)) throw new Error("apk_signature_block_missing");
  const blockSize = u64Safe(footer, 0);
  if (blockSize < 24 || blockSize > MAX_SIGNING_BLOCK_BYTES || blockSize + 8 > zip.centralDirectoryOffset) {
    throw new Error("apk_signature_block_invalid");
  }
  if (worker && blockSize > 2 * 1024 * 1024) throw new Error("apk_validation_worker_limit");
  const blockStart = zip.centralDirectoryOffset - blockSize - 8;
  const leadingSize = await readExact(read, blockStart, 8);
  if (u64Safe(leadingSize, 0) !== blockSize) throw new Error("apk_signature_block_invalid");
  const pairs = await readExact(read, blockStart + 8, blockSize - 24);
  let offset = 0;
  const schemes = new Map<number, Uint8Array>();
  while (offset < pairs.length) {
    if (offset + 12 > pairs.length) throw new Error("apk_signature_block_invalid");
    const length = u64Safe(pairs, offset);
    if (length < 4 || offset + 8 + length > pairs.length) throw new Error("apk_signature_block_invalid");
    const id = u32(pairs, offset + 8);
    if (id === V31_BLOCK_ID) throw new Error("apk_signature_rotation_unsupported");
    if (id === V2_BLOCK_ID || id === V3_BLOCK_ID) {
      if (schemes.has(id)) throw new Error("apk_signature_block_invalid");
      schemes.set(id, pairs.subarray(offset + 12, offset + 8 + length));
    }
    offset += 8 + length;
  }
  if (!schemes.size) throw new Error("apk_signature_scheme_unsupported");

  const digests: ApkValidationPlan["contentDigests"] = {};
  for (const [scheme, payload] of schemes) {
    const signers = readLengthPrefixed(payload, 0);
    if (signers.next !== payload.length) throw new Error("apk_signature_signer_invalid");
    const sequence = readLengthPrefixedSequence(signers.value);
    if (!sequence.length || sequence.length > 32) throw new Error("apk_signature_signer_invalid");
    for (const signer of sequence) {
      const { hash, digest } = await verifySigner(signer, scheme === V3_BLOCK_ID, schemes.has(V3_BLOCK_ID), fingerprint);
      if (digests[hash] && digests[hash] !== digest) throw new Error("apk_signature_invalid");
      digests[hash] = digest;
    }
  }
  return { blockStart, fingerprint, digests };
}

async function verifySigner(signer: Uint8Array, v3: boolean, hasV3: boolean, fingerprint: string) {
  const signed = readLengthPrefixed(signer, 0);
  const signatures = readLengthPrefixed(signer, signed.next + (v3 ? 8 : 0));
  const publicKey = readLengthPrefixed(signer, signatures.next);
  if (publicKey.next !== signer.length) throw new Error("apk_signature_signer_invalid");

  const digests = readLengthPrefixed(signed.value, 0);
  const certificates = readLengthPrefixed(signed.value, digests.next);
  if (v3) {
    const minSdk = u32(signer, signed.next);
    const maxSdk = u32(signer, signed.next + 4);
    if (minSdk > maxSdk || u32(signed.value, certificates.next) !== minSdk ||
        u32(signed.value, certificates.next + 4) !== maxSdk) throw new Error("apk_signature_signer_invalid");
  }
  const attributes = readLengthPrefixed(signed.value, certificates.next + (v3 ? 8 : 0));
  // apksig's v2 encoder may include an empty reserved length-prefixed field after attributes.
  if (attributes.next !== signed.value.length &&
      (v3 || attributes.next + 4 !== signed.value.length || u32(signed.value, attributes.next) !== 0)) {
    throw new Error("apk_signature_signer_invalid");
  }
  for (const attribute of readLengthPrefixedSequence(attributes.value)) {
    if (attribute.length < 4) throw new Error("apk_signature_record_invalid");
    const kind = u32(attribute, 0);
    if (v3 && (kind === PROOF_OF_ROTATION || kind === ROTATION_MIN_SDK)) throw new Error("apk_signature_rotation_unsupported");
    if (!v3 && kind === V3_STRIPPING_PROTECTION &&
        (attribute.length < 8 || (u32(attribute, 4) === 3 && !hasV3))) throw new Error("apk_signature_stripped");
  }

  const certificate = readLengthPrefixedSequence(certificates.value)[0];
  if (!certificate) throw new Error("apk_signature_certificate_missing");
  const spki = certificateSubjectPublicKeyInfo(certificate);
  if (!equalBytes(spki, publicKey.value)) throw new Error("apk_signature_public_key_mismatch");
  const hash = toHex(new Uint8Array(await crypto.subtle.digest("SHA-256", certificate)));
  if (hash !== fingerprint) throw new Error("apk_signing_certificate_mismatch");
  const digestRecords = readAlgorithmRecords(digests.value);
  const signatureRecords = readAlgorithmRecords(signatures.value);
  const ids = digestRecords.map((record) => record.id);
  if (ids.length !== signatureRecords.length || new Set(ids).size !== ids.length ||
      ids.some((id, index) => signatureRecords[index].id !== id)) throw new Error("apk_signature_record_invalid");
  const selected = digestRecords.filter((record) => supportedAlgorithm(record.id))
    .sort((left, right) => hashBits(right.id) - hashBits(left.id))[0];
  const spec = selected && supportedAlgorithm(selected.id);
  if (!spec) throw new Error("apk_signature_algorithm_unsupported");
  const signature = signatureRecords[ids.indexOf(selected.id)].bytes;
  const params = spec.name === "RSA-PSS" ? { name: spec.name, saltLength: spec.saltLength }
    : spec.name === "ECDSA" ? { name: spec.name, hash: spec.hash } : { name: spec.name };
  const algorithm = spec.name === "ECDSA"
    ? { name: spec.name, namedCurve: ecCurve(spki) }
    : { name: spec.name, hash: spec.hash };
  try {
    const key = await crypto.subtle.importKey("spki", spki, algorithm, false, ["verify"]);
    const encoded = spec.name === "ECDSA" ? derEcdsaSignatureToRaw(signature, spki) : signature;
    if (!await crypto.subtle.verify(params, key, encoded, signed.value)) throw new Error("apk_signature_invalid");
  } catch { throw new Error("apk_signature_invalid"); }
  return { hash: spec.hash, digest: toHex(selected.bytes) };
}

interface AlgorithmRecord { id: number; bytes: Uint8Array; }

function readAlgorithmRecords(value: Uint8Array): AlgorithmRecord[] {
  return readLengthPrefixedSequence(value).map((record) => {
    if (record.length < 8) throw new Error("apk_signature_record_invalid");
    const id = u32(record, 0);
    const field = readLengthPrefixed(record, 4);
    if (field.next !== record.length) throw new Error("apk_signature_record_invalid");
    return { id, bytes: field.value };
  });
}

function supportedAlgorithm(id: number) {
  switch (id) {
    case 0x0101: return { name: "RSA-PSS", hash: "SHA-256", saltLength: 32, importAlgorithm: { name: "RSA-PSS", hash: "SHA-256" } } as const;
    case 0x0102: return { name: "RSA-PSS", hash: "SHA-512", saltLength: 64, importAlgorithm: { name: "RSA-PSS", hash: "SHA-512" } } as const;
    case 0x0103: return { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256", importAlgorithm: { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" } } as const;
    case 0x0104: return { name: "RSASSA-PKCS1-v1_5", hash: "SHA-512", importAlgorithm: { name: "RSASSA-PKCS1-v1_5", hash: "SHA-512" } } as const;
    case 0x0201: return { name: "ECDSA", hash: "SHA-256" } as const;
    case 0x0202: return { name: "ECDSA", hash: "SHA-512" } as const;
    default: return null;
  }
}

function hashBits(id: number) { return id === 0x0102 || id === 0x0104 || id === 0x0202 ? 512 : 256; }

function derEcdsaSignatureToRaw(signature: Uint8Array, spki: Uint8Array) {
  const point = subjectPublicKeyBitString(spki);
  if (point.length < 65 || point[0] !== 0x04 || (point.length - 1) % 2 !== 0) throw new Error("apk_signature_ec_key_invalid");
  const coordinateBytes = (point.length - 1) / 2;
  const outer = derValue(signature, 0);
  if (outer.tag !== 0x30 || outer.end !== signature.length) throw new Error("apk_signature_ec_encoding_invalid");
  const r = derValue(signature, outer.valueStart);
  const s = derValue(signature, r.end);
  if (r.tag !== 0x02 || s.tag !== 0x02 || s.end !== outer.end) throw new Error("apk_signature_ec_encoding_invalid");
  const raw = new Uint8Array(2 * coordinateBytes);
  raw.set(padInteger(signature.subarray(r.valueStart, r.end), coordinateBytes));
  raw.set(padInteger(signature.subarray(s.valueStart, s.end), coordinateBytes), coordinateBytes);
  return raw;
}

function ecCurve(spki: Uint8Array) {
  const point = subjectPublicKeyBitString(spki);
  if (point.length === 65) return "P-256";
  if (point.length === 97) return "P-384";
  if (point.length === 133) return "P-521";
  throw new Error("apk_signature_ec_key_invalid");
}

function padInteger(value: Uint8Array, size: number) {
  let bytes = value;
  while (bytes.length > 1 && bytes[0] === 0) bytes = bytes.subarray(1);
  if (bytes.length > size) throw new Error("apk_signature_ec_encoding_invalid");
  const padded = new Uint8Array(size);
  padded.set(bytes, size - bytes.length);
  return padded;
}

function certificateSubjectPublicKeyInfo(certificate: Uint8Array) {
  const outer = derValue(certificate, 0);
  if (outer.tag !== 0x30 || outer.end !== certificate.length) throw new Error("apk_signature_certificate_invalid");
  const tbs = derValue(certificate, outer.valueStart);
  if (tbs.tag !== 0x30) throw new Error("apk_signature_certificate_invalid");
  let cursor = tbs.valueStart;
  if (certificate[cursor] === 0xa0) cursor = derValue(certificate, cursor).end;
  for (let index = 0; index < 5; index += 1) cursor = derValue(certificate, cursor).end;
  const spki = derValue(certificate, cursor);
  if (spki.tag !== 0x30) throw new Error("apk_signature_certificate_invalid");
  return certificate.subarray(cursor, spki.end);
}

function subjectPublicKeyBitString(spki: Uint8Array) {
  const outer = derValue(spki, 0);
  const algorithm = derValue(spki, outer.valueStart);
  const bitString = derValue(spki, algorithm.end);
  if (bitString.tag !== 0x03 || bitString.end !== outer.end || spki[bitString.valueStart] !== 0) {
    throw new Error("apk_signature_public_key_invalid");
  }
  return spki.subarray(bitString.valueStart + 1, bitString.end);
}

function derValue(bytes: Uint8Array, offset: number) {
  const tag = bytes[offset];
  if (tag === undefined || offset + 2 > bytes.length) throw new Error("apk_signature_der_invalid");
  let length = bytes[offset + 1];
  let valueStart = offset + 2;
  if ((length & 0x80) !== 0) {
    const count = length & 0x7f;
    if (count < 1 || count > 4 || valueStart + count > bytes.length) throw new Error("apk_signature_der_invalid");
    length = 0;
    for (let index = 0; index < count; index += 1) length = (length * 256) + bytes[valueStart + index];
    valueStart += count;
  }
  const end = valueStart + length;
  if (end > bytes.length) throw new Error("apk_signature_der_invalid");
  return { tag, valueStart, end };
}

function readLengthPrefixedSequence(value: Uint8Array) {
  const records: Uint8Array[] = [];
  let offset = 0;
  while (offset < value.length) {
    const field = readLengthPrefixed(value, offset);
    if (field.next <= offset) throw new Error("apk_signature_record_invalid");
    records.push(field.value);
    offset = field.next;
    if (records.length > 10_000) throw new Error("apk_signature_record_invalid");
  }
  return records;
}

function readLengthPrefixed(value: Uint8Array, offset: number) {
  if (offset + 4 > value.length) throw new Error("apk_signature_record_invalid");
  const size = u32(value, offset);
  const start = offset + 4;
  const end = start + size;
  if (end > value.length) throw new Error("apk_signature_record_invalid");
  return { value: value.subarray(start, end), next: end };
}

export function normalizeFingerprint(value: string) {
  const normalized = value.trim().replace(/[:\s]/g, "").toLowerCase();
  if (!/^[0-9a-f]{64}$/.test(normalized)) throw new Error("apk_signing_certificate_not_configured");
  return normalized;
}

async function readExact(read: ApkRangeReader, offset: number, length: number) {
  const bytes = await read(offset, length);
  if (bytes.length !== length) throw new Error("apk_file_read_incomplete");
  return bytes;
}

function crc32(bytes: Uint8Array) {
  let crc = 0xffffffff;
  for (const byte of bytes) {
    crc ^= byte;
    for (let bit = 0; bit < 8; bit += 1) crc = (crc >>> 1) ^ ((crc & 1) ? 0xedb88320 : 0);
  }
  return (crc ^ 0xffffffff) >>> 0;
}

function u16(bytes: Uint8Array, offset: number) { return new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength).getUint16(offset, true); }
function u32(bytes: Uint8Array, offset: number) { return new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength).getUint32(offset, true); }
function u64Safe(bytes: Uint8Array, offset: number) {
  const number = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength).getBigUint64(offset, true);
  if (number > BigInt(Number.MAX_SAFE_INTEGER)) throw new Error("apk_signature_block_invalid");
  return Number(number);
}
function equalBytes(left: Uint8Array, right: Uint8Array) {
  if (left.length !== right.length) return false;
  let diff = 0;
  for (let index = 0; index < left.length; index += 1) diff |= left[index] ^ right[index];
  return diff === 0;
}
function toHex(bytes: Uint8Array) { return Array.from(bytes, (byte) => byte.toString(16).padStart(2, "0")).join(""); }
