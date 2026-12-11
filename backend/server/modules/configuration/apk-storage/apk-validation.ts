import { APK_FILENAME, APK_PACKAGE_NAME } from "../../../shared/apk-branding.ts";

export interface ApkValidationResult {
  versionName: string;
  versionCode: number;
  packageName: string;
  size: number;
  sha256: string;
  signatureSha256: string;
}

export type ApkRangeReader = (offset: number, length: number) => Promise<Uint8Array>;

const MAX_ZIP_DIRECTORY_BYTES = 16 * 1024 * 1024;
const MAX_SIGNING_BLOCK_BYTES = 32 * 1024 * 1024;
const MAX_MANIFEST_BYTES = 4 * 1024 * 1024;
const SIGNING_BLOCK_MAGIC = new TextEncoder().encode("APK Sig Block 42");
const V2_BLOCK_ID = 0x7109871a;
const V3_BLOCK_ID = 0xf05368c0;

export async function validateApk(
  readRange: ApkRangeReader,
  size: number,
  expectedVersion: string,
  expectedCertificateSha256: string,
): Promise<ApkValidationResult> {
  if (!Number.isSafeInteger(size) || size < 22 || size > 1024 * 1024 * 1024) throw new Error("apk_file_size_invalid");
  const zip = await readZipLayout(readRange, size);
  const manifestEntry = zip.entries.find((entry) => entry.name === "AndroidManifest.xml");
  if (!manifestEntry || manifestEntry.uncompressedSize < 1 || manifestEntry.uncompressedSize > MAX_MANIFEST_BYTES) {
    throw new Error("apk_manifest_missing_or_invalid");
  }
  const manifest = await readZipEntry(readRange, zip, manifestEntry);
  const app = parseAndroidManifest(manifest);
  if (app.packageName !== APK_PACKAGE_NAME) throw new Error("apk_package_name_mismatch");
  if (expectedVersion && app.versionName !== expectedVersion) throw new Error("apk_version_path_mismatch");
  if (!/^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$/.test(app.versionName)) throw new Error("apk_version_name_invalid");
  if (!Number.isSafeInteger(app.versionCode) || app.versionCode < 1) throw new Error("apk_version_code_invalid");

  const signatureSha256 = await verifyApkSignature(
    readRange,
    zip,
    size,
    normalizeFingerprint(expectedCertificateSha256),
  );
  return {
    versionName: app.versionName,
    versionCode: app.versionCode,
    packageName: app.packageName,
    size,
    sha256: await hashApkFile(readRange, size),
    signatureSha256,
  };
}

export async function hashApkFile(readRange: ApkRangeReader, size: number) {
  if (!Number.isSafeInteger(size) || size < 1 || size > 1024 * 1024 * 1024) throw new Error("apk_file_size_invalid");
  const fileHash = new Sha256();
  const chunkBytes = 8 * 1024 * 1024;
  for (let offset = 0; offset < size; offset += chunkBytes) {
    fileHash.update(await readExact(readRange, offset, Math.min(chunkBytes, size - offset)));
  }
  return toHex(fileHash.digest());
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

async function readZipLayout(read: ApkRangeReader, size: number): Promise<ZipLayout> {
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
  const directory = await readExact(read, directoryOffset, directorySize);
  const entries: ZipEntry[] = [];
  const names = new Set<string>();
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
    if (end > directory.length || (flags & 1) !== 0 || compressedSize === 0xffffffff ||
        uncompressedSize === 0xffffffff || localHeaderOffset === 0xffffffff) throw new Error("apk_zip_entry_invalid");
    const name = new TextDecoder("utf-8", { fatal: true, ignoreBOM: false }).decode(directory.subarray(cursor + 46, cursor + 46 + nameLength));
    if (!name || names.has(name) || name.includes("\\") || name.startsWith("/")) throw new Error("apk_zip_entry_invalid");
    names.add(name);
    entries.push({ name, flags, method, crc32, compressedSize, uncompressedSize, localHeaderOffset });
    cursor = end;
  }
  if (cursor !== directory.length || entries.length !== entryCount) throw new Error("apk_zip_directory_invalid");
  for (const entry of entries) {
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

async function readZipEntry(read: ApkRangeReader, zip: ZipLayout, entry: ZipEntry) {
  const localHeader = await readExact(read, entry.localHeaderOffset, 30);
  const dataStart = entry.localHeaderOffset + 30 + u16(localHeader, 26) + u16(localHeader, 28);
  const compressed = await readExact(read, dataStart, entry.compressedSize);
  let content: Uint8Array;
  if (entry.method === 0) content = compressed;
  else if (entry.method === 8) {
    try {
      const stream = new Blob([compressed]).stream().pipeThrough(new DecompressionStream("deflate-raw" as never));
      content = new Uint8Array(await new Response(stream).arrayBuffer());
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

async function verifyApkSignature(read: ApkRangeReader, zip: ZipLayout, size: number, expectedFingerprint: string) {
  if (!expectedFingerprint) throw new Error("apk_signing_certificate_not_configured");
  if (zip.centralDirectoryOffset < 24) throw new Error("apk_signature_block_missing");
  const footer = await readExact(read, zip.centralDirectoryOffset - 24, 24);
  if (!equalBytes(footer.subarray(8), SIGNING_BLOCK_MAGIC)) throw new Error("apk_signature_block_missing");
  const blockSize = u64Safe(footer, 0);
  if (blockSize < 24 || blockSize > MAX_SIGNING_BLOCK_BYTES || blockSize + 8 > zip.centralDirectoryOffset) {
    throw new Error("apk_signature_block_invalid");
  }
  const blockStart = zip.centralDirectoryOffset - blockSize - 8;
  const leadingSize = await readExact(read, blockStart, 8);
  if (u64Safe(leadingSize, 0) !== blockSize) throw new Error("apk_signature_block_invalid");
  const pairs = await readExact(read, blockStart + 8, blockSize - 24);
  let pairOffset = 0;
  let v2: Uint8Array | null = null;
  let v3: Uint8Array | null = null;
  while (pairOffset < pairs.length) {
    const length = u64Safe(pairs, pairOffset);
    if (length < 4 || pairOffset + 8 + length > pairs.length) throw new Error("apk_signature_block_invalid");
    const id = u32(pairs, pairOffset + 8);
    const value = pairs.subarray(pairOffset + 12, pairOffset + 8 + length);
    if (id === V2_BLOCK_ID) v2 = value;
    if (id === V3_BLOCK_ID) v3 = value;
    pairOffset += 8 + length;
  }
  const scheme = v3 ? "v3" : v2 ? "v2" : "";
  const value = v3 || v2;
  if (!value) throw new Error("apk_signature_scheme_unsupported");
  const signerSequence = readLengthPrefixed(value, 0);
  if (signerSequence.next !== value.length) throw new Error("apk_signature_signer_invalid");
  const signers = readLengthPrefixedSequence(signerSequence.value);
  if (!signers.length || signers.length > 32) throw new Error("apk_signature_signer_invalid");
  let fingerprint = "";
  for (const signer of signers) {
    const signerData = readLengthPrefixed(signer, 0);
    let cursor = signerData.next;
    if (scheme === "v3") cursor += 8;
    const signatures = readLengthPrefixed(signer, cursor);
    const publicKey = readLengthPrefixed(signer, signatures.next);
    if (publicKey.next !== signer.length) throw new Error("apk_signature_signer_invalid");

    let dataCursor = 0;
    const digestRecords = readLengthPrefixed(signerData.value, dataCursor);
    dataCursor = digestRecords.next;
    const certificates = readLengthPrefixed(signerData.value, dataCursor);
    dataCursor = certificates.next;
    if (scheme === "v3") dataCursor += 8;
    const certificateSequence = readLengthPrefixedSequence(certificates.value);
    const certificate = certificateSequence[0];
    if (!certificate) throw new Error("apk_signature_certificate_missing");
    const spki = certificateSubjectPublicKeyInfo(certificate);
    if (!equalBytes(spki, publicKey.value)) throw new Error("apk_signature_public_key_mismatch");
    const certHash = toHex(new Uint8Array(await crypto.subtle.digest("SHA-256", certificate)));
    if (certHash !== expectedFingerprint) throw new Error("apk_signing_certificate_mismatch");
    if (fingerprint && fingerprint !== certHash) throw new Error("apk_signature_multiple_signers_unsupported");
    fingerprint = certHash;

    const digestOptions = readAlgorithmRecords(digestRecords.value);
    const signaturesByAlgorithm = new Map(readAlgorithmRecords(signatures.value).map((record) => [record.id, record.bytes]));
    const candidates = digestOptions.filter((record) => supportedAlgorithm(record.id) && signaturesByAlgorithm.has(record.id));
    if (!candidates.length) throw new Error("apk_signature_algorithm_unsupported");
    candidates.sort((left, right) => hashBits(right.id) - hashBits(left.id));
    const verified = await verifySigner(read, zip, size, blockStart, signerData.value, spki, candidates, signaturesByAlgorithm);
    if (!verified) throw new Error("apk_signature_invalid");
  }
  return fingerprint;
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

async function verifySigner(
  read: ApkRangeReader,
  zip: ZipLayout,
  size: number,
  blockStart: number,
  signedData: Uint8Array,
  publicKey: Uint8Array,
  candidates: AlgorithmRecord[],
  signatures: Map<number, Uint8Array>,
) {
  for (const digestRecord of candidates) {
    const spec = supportedAlgorithm(digestRecord.id);
    if (!spec) continue;
    const apkDigest = await apkContentDigest(read, zip, size, blockStart, spec.hash);
    if (!equalBytes(apkDigest, digestRecord.bytes)) continue;
    const signature = signatures.get(digestRecord.id);
    if (!signature) continue;
    try {
      const importAlgorithm = spec.name === "ECDSA"
        ? { name: "ECDSA", namedCurve: ecCurve(publicKey) }
        : { name: spec.name, hash: spec.hash };
      const key = await crypto.subtle.importKey("spki", publicKey, importAlgorithm, false, ["verify"]);
      const normalizedSignature = spec.name === "ECDSA" ? derEcdsaSignatureToRaw(signature, publicKey) : signature;
      const parameters = spec.name === "RSA-PSS" ? { name: "RSA-PSS", saltLength: spec.saltLength }
        : spec.name === "ECDSA" ? { name: "ECDSA", hash: spec.hash }
          : { name: spec.name };
      if (await crypto.subtle.verify(parameters, key, normalizedSignature, signedData)) return true;
    } catch { /* Try the next supported signature algorithm. */ }
  }
  return false;
}

async function apkContentDigest(read: ApkRangeReader, zip: ZipLayout, size: number, blockStart: number, hash: "SHA-256" | "SHA-512") {
  const chunks: Uint8Array[] = [];
  const hashChunk = async (bytes: Uint8Array) => {
    const input = new Uint8Array(5 + bytes.length);
    input[0] = 0xa5;
    new DataView(input.buffer).setUint32(1, bytes.length, true);
    input.set(bytes, 5);
    chunks.push(new Uint8Array(await crypto.subtle.digest(hash, input)));
  };
  for (let offset = 0; offset < blockStart; offset += 1024 * 1024) {
    await hashChunk(await readExact(read, offset, Math.min(1024 * 1024, blockStart - offset)));
  }
  for (let offset = zip.centralDirectoryOffset; offset < zip.eocdOffset; offset += 1024 * 1024) {
    await hashChunk(await readExact(read, offset, Math.min(1024 * 1024, zip.eocdOffset - offset)));
  }
  for (let offset = zip.eocdOffset; offset < size; offset += 1024 * 1024) {
    const part = await readExact(read, offset, Math.min(1024 * 1024, size - offset));
    const eocdField = zip.eocdOffset + 16 - offset;
    if (eocdField >= 0 && eocdField + 4 <= part.length) new DataView(part.buffer, part.byteOffset).setUint32(eocdField, blockStart, true);
    await hashChunk(part);
  }
  const header = new Uint8Array(5 + chunks.length * (hash === "SHA-256" ? 32 : 64));
  header[0] = 0x5a;
  new DataView(header.buffer).setUint32(1, chunks.length, true);
  let offset = 5;
  for (const chunk of chunks) { header.set(chunk, offset); offset += chunk.length; }
  return new Uint8Array(await crypto.subtle.digest(hash, header));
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
  return concat(padInteger(signature.subarray(r.valueStart, r.end), coordinateBytes), padInteger(signature.subarray(s.valueStart, s.end), coordinateBytes));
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

function normalizeFingerprint(value: string) {
  const normalized = value.trim().replace(/[^a-fA-F0-9]/g, "").toLowerCase();
  if (normalized.length !== 64) throw new Error("apk_signing_certificate_not_configured");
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
function concat(...values: Uint8Array[]) {
  const result = new Uint8Array(values.reduce((sum, value) => sum + value.length, 0));
  let offset = 0;
  for (const value of values) { result.set(value, offset); offset += value.length; }
  return result;
}
function toHex(bytes: Uint8Array) { return Array.from(bytes, (byte) => byte.toString(16).padStart(2, "0")).join(""); }

class Sha256 {
  private state = new Uint32Array([0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19]);
  private buffer = new Uint8Array(64);
  private buffered = 0;
  private length = 0;
  private readonly constants = new Uint32Array([
    0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
    0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
    0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
    0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
    0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
    0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
    0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
    0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
  ]);
  update(input: Uint8Array) {
    this.length += input.length;
    let offset = 0;
    while (offset < input.length) {
      const count = Math.min(64 - this.buffered, input.length - offset);
      this.buffer.set(input.subarray(offset, offset + count), this.buffered);
      this.buffered += count;
      offset += count;
      if (this.buffered === 64) { this.transform(this.buffer); this.buffered = 0; }
    }
  }
  digest() {
    const bitLength = BigInt(this.length) * 8n;
    this.buffer[this.buffered++] = 0x80;
    if (this.buffered > 56) { this.buffer.fill(0, this.buffered); this.transform(this.buffer); this.buffered = 0; }
    this.buffer.fill(0, this.buffered, 56);
    const view = new DataView(this.buffer.buffer);
    view.setUint32(56, Number((bitLength >> 32n) & 0xffffffffn), false);
    view.setUint32(60, Number(bitLength & 0xffffffffn), false);
    this.transform(this.buffer);
    const result = new Uint8Array(32);
    const output = new DataView(result.buffer);
    this.state.forEach((value, index) => output.setUint32(index * 4, value, false));
    return result;
  }
  private transform(block: Uint8Array) {
    const words = new Uint32Array(64);
    const view = new DataView(block.buffer, block.byteOffset, block.byteLength);
    for (let index = 0; index < 16; index += 1) words[index] = view.getUint32(index * 4, false);
    for (let index = 16; index < 64; index += 1) {
      const x = words[index - 15]; const y = words[index - 2];
      const s0 = rotate(x, 7) ^ rotate(x, 18) ^ (x >>> 3);
      const s1 = rotate(y, 17) ^ rotate(y, 19) ^ (y >>> 10);
      words[index] = (words[index - 16] + s0 + words[index - 7] + s1) >>> 0;
    }
    let [a, b, c, d, e, f, g, h] = this.state;
    for (let index = 0; index < 64; index += 1) {
      const s1 = rotate(e, 6) ^ rotate(e, 11) ^ rotate(e, 25);
      const choice = (e & f) ^ (~e & g);
      const temp1 = (h + s1 + choice + this.constants[index] + words[index]) >>> 0;
      const s0 = rotate(a, 2) ^ rotate(a, 13) ^ rotate(a, 22);
      const majority = (a & b) ^ (a & c) ^ (b & c);
      const temp2 = (s0 + majority) >>> 0;
      [h, g, f, e, d, c, b, a] = [g, f, e, (d + temp1) >>> 0, c, b, a, (temp1 + temp2) >>> 0];
    }
    this.state[0] = (this.state[0] + a) >>> 0;
    this.state[1] = (this.state[1] + b) >>> 0;
    this.state[2] = (this.state[2] + c) >>> 0;
    this.state[3] = (this.state[3] + d) >>> 0;
    this.state[4] = (this.state[4] + e) >>> 0;
    this.state[5] = (this.state[5] + f) >>> 0;
    this.state[6] = (this.state[6] + g) >>> 0;
    this.state[7] = (this.state[7] + h) >>> 0;
  }
}

function rotate(value: number, count: number) { return (value >>> count) | (value << (32 - count)); }
