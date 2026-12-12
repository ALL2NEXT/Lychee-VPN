import { createHash, createSign, generateKeyPairSync } from "node:crypto";

const APK_PACKAGE_NAME = "io.github.all2next.vpn";

export function createTestSigner() {
  const { publicKey, privateKey } = generateKeyPairSync("rsa", { modulusLength: 2048 });
  const subjectPublicKeyInfo = publicKey.export({ format: "der", type: "spki" });
  const certificate = makeCertificate(publicKey, privateKey, subjectPublicKeyInfo);
  const certificateSha256 = createHash("sha256").update(certificate).digest("hex");
  return { privateKey, subjectPublicKeyInfo, certificate, certificateSha256 };
}

export function makeSignedApk({ versionName = "4.3.1", versionCode = 431, packageName = APK_PACKAGE_NAME, payloadByte = 0x41,
  payloadSize = 64 * 1024, signerIdentity = createTestSigner(), signingScheme = 2 } = {}) {
  const { privateKey, subjectPublicKeyInfo, certificate, certificateSha256 } = signerIdentity;
  const manifest = makeBinaryManifest(packageName, versionName, versionCode);
  const entries = [
    { name: "AndroidManifest.xml", content: manifest },
    { name: "assets/payload.bin", content: Buffer.alloc(payloadSize, payloadByte) },
  ];
  const localParts = [];
  const directoryParts = [];
  let localOffset = 0;
  for (const entry of entries) {
    const name = Buffer.from(entry.name);
    const crc = crc32(entry.content);
    const local = Buffer.alloc(30);
    local.writeUInt32LE(0x04034b50, 0);
    local.writeUInt16LE(20, 4);
    local.writeUInt16LE(0, 6);
    local.writeUInt16LE(0, 8);
    local.writeUInt32LE(crc, 14);
    local.writeUInt32LE(entry.content.length, 18);
    local.writeUInt32LE(entry.content.length, 22);
    local.writeUInt16LE(name.length, 26);
    local.writeUInt16LE(0, 28);
    localParts.push(local, name, entry.content);

    const central = Buffer.alloc(46);
    central.writeUInt32LE(0x02014b50, 0);
    central.writeUInt16LE(20, 4);
    central.writeUInt16LE(20, 6);
    central.writeUInt16LE(0, 8);
    central.writeUInt16LE(0, 10);
    central.writeUInt32LE(crc, 16);
    central.writeUInt32LE(entry.content.length, 20);
    central.writeUInt32LE(entry.content.length, 24);
    central.writeUInt16LE(name.length, 28);
    central.writeUInt16LE(0, 30);
    central.writeUInt16LE(0, 32);
    central.writeUInt16LE(0, 34);
    central.writeUInt16LE(0, 36);
    central.writeUInt32LE(0, 38);
    central.writeUInt32LE(localOffset, 42);
    directoryParts.push(central, name);
    localOffset += local.length + name.length + entry.content.length;
  }
  const localSection = Buffer.concat(localParts);
  const directorySection = Buffer.concat(directoryParts);
  const blockStart = localSection.length;
  const patchedEocd = makeEocd(entries.length, directorySection.length, blockStart);
  const contentDigest = apkContentDigest([localSection, directorySection, patchedEocd]);
  const algorithmId = Buffer.alloc(4);
  algorithmId.writeUInt32LE(0x0103, 0);
  const digestRecord = Buffer.concat([algorithmId, lp(contentDigest)]);
  const digests = lp(digestRecord);
  const certificates = lp(certificate);
  const sdkRange = signingScheme === 3 ? Buffer.concat([u32(28), u32(0x7fffffff)]) : Buffer.alloc(0);
  const signedData = Buffer.concat([lp(digests), lp(certificates), sdkRange, lp(Buffer.alloc(0))]);
  const signer = createSign("RSA-SHA256");
  signer.update(signedData);
  signer.end();
  const signatureRecord = Buffer.concat([algorithmId, lp(signer.sign(privateKey))]);
  const signatures = lp(signatureRecord);
  const signerRecord = Buffer.concat([lp(signedData), sdkRange, lp(signatures), lp(subjectPublicKeyInfo)]);
  const scheme = lp(lp(signerRecord));
  const pairValue = Buffer.concat([u32(signingScheme === 3 ? 0xf05368c0 : 0x7109871a), scheme]);
  const pair = Buffer.concat([u64(pairValue.length), pairValue]);
  const blockSize = pair.length + 24;
  const magic = Buffer.from("APK Sig Block 42", "ascii");
  const signingBlock = Buffer.concat([u64(blockSize), pair, u64(blockSize), magic]);
  const directoryOffset = blockStart + signingBlock.length;
  const eocd = makeEocd(entries.length, directorySection.length, directoryOffset);
  return { bytes: Buffer.concat([localSection, signingBlock, directorySection, eocd]), certificateSha256 };
}

function makeBinaryManifest(packageName, versionName, versionCode) {
  const strings = ["manifest", "package", "versionName", "versionCode", packageName, versionName];
  const encodedStrings = strings.map((value) => {
    const bytes = Buffer.from(value, "utf8");
    if (bytes.length > 127) throw new Error("fixture_string_too_long");
    return Buffer.concat([Buffer.from([value.length, bytes.length]), bytes, Buffer.from([0])]);
  });
  const stringData = Buffer.concat(encodedStrings);
  const stringPool = Buffer.alloc(28 + strings.length * 4 + stringData.length);
  stringPool.writeUInt16LE(0x0001, 0);
  stringPool.writeUInt16LE(28, 2);
  stringPool.writeUInt32LE(stringPool.length, 4);
  stringPool.writeUInt32LE(strings.length, 8);
  stringPool.writeUInt32LE(0, 12);
  stringPool.writeUInt32LE(0x100, 16);
  stringPool.writeUInt32LE(28 + strings.length * 4, 20);
  stringPool.writeUInt32LE(0, 24);
  let stringOffset = 0;
  encodedStrings.forEach((value, index) => {
    stringPool.writeUInt32LE(stringOffset, 28 + index * 4);
    stringOffset += value.length;
  });
  stringData.copy(stringPool, 28 + strings.length * 4);

  const startElement = Buffer.alloc(36 + 3 * 20);
  startElement.writeUInt16LE(0x0102, 0);
  startElement.writeUInt16LE(16, 2);
  startElement.writeUInt32LE(startElement.length, 4);
  startElement.writeUInt32LE(1, 8);
  startElement.writeUInt32LE(0xffffffff, 12);
  startElement.writeUInt32LE(0xffffffff, 16);
  startElement.writeUInt32LE(0, 20);
  startElement.writeUInt16LE(20, 24);
  startElement.writeUInt16LE(20, 26);
  startElement.writeUInt16LE(3, 28);
  const attributes = [
    { nameIndex: 1, rawIndex: 4, type: 0x03, data: 4 },
    { nameIndex: 2, rawIndex: 5, type: 0x03, data: 5 },
    { nameIndex: 3, rawIndex: 0xffffffff, type: 0x10, data: versionCode },
  ];
  attributes.forEach((attribute, index) => {
    const offset = 36 + index * 20;
    startElement.writeUInt32LE(0xffffffff, offset);
    startElement.writeUInt32LE(attribute.nameIndex, offset + 4);
    startElement.writeUInt32LE(attribute.rawIndex, offset + 8);
    startElement.writeUInt16LE(8, offset + 12);
    startElement.writeUInt16LE(0, offset + 14);
    startElement.writeUInt8(attribute.type, offset + 15);
    startElement.writeUInt32LE(attribute.data, offset + 16);
  });
  const endElement = Buffer.alloc(24);
  endElement.writeUInt16LE(0x0103, 0);
  endElement.writeUInt16LE(16, 2);
  endElement.writeUInt32LE(endElement.length, 4);
  endElement.writeUInt32LE(2, 8);
  endElement.writeUInt32LE(0xffffffff, 12);
  endElement.writeUInt32LE(0xffffffff, 16);
  endElement.writeUInt32LE(0, 20);
  const chunks = Buffer.concat([stringPool, startElement, endElement]);
  const xmlHeader = Buffer.alloc(8);
  xmlHeader.writeUInt16LE(0x0003, 0);
  xmlHeader.writeUInt16LE(8, 2);
  xmlHeader.writeUInt32LE(xmlHeader.length + chunks.length, 4);
  return Buffer.concat([xmlHeader, chunks]);
}

function makeEocd(entries, directorySize, directoryOffset) {
  const eocd = Buffer.alloc(22);
  eocd.writeUInt32LE(0x06054b50, 0);
  eocd.writeUInt16LE(0, 4);
  eocd.writeUInt16LE(0, 6);
  eocd.writeUInt16LE(entries, 8);
  eocd.writeUInt16LE(entries, 10);
  eocd.writeUInt32LE(directorySize, 12);
  eocd.writeUInt32LE(directoryOffset, 16);
  eocd.writeUInt16LE(0, 20);
  return eocd;
}

function apkContentDigest(sections) {
  const chunkDigests = [];
  for (const section of sections) {
    for (let offset = 0; offset < section.length; offset += 1024 * 1024) {
      const chunk = section.subarray(offset, Math.min(section.length, offset + 1024 * 1024));
      chunkDigests.push(createHash("sha256").update(Buffer.concat([Buffer.from([0xa5]), u32(chunk.length), chunk])).digest());
    }
  }
  return createHash("sha256").update(Buffer.concat([Buffer.from([0x5a]), u32(chunkDigests.length), ...chunkDigests])).digest();
}

function makeCertificate(publicKey, privateKey, subjectPublicKeyInfo) {
  const algorithm = seq(oid("1.2.840.113549.1.1.11"), der(0x05, Buffer.alloc(0)));
  const commonName = seq(oid("2.5.4.3"), der(0x0c, Buffer.from("Lychee APK fixture signer")));
  const name = seq(der(0x31, commonName));
  const validity = seq(der(0x17, Buffer.from("260101000000Z")), der(0x17, Buffer.from("350101000000Z")));
  const version = der(0xa0, integer(2));
  const serial = integer(1);
  const tbs = seq(version, serial, algorithm, name, validity, name, subjectPublicKeyInfo);
  const signer = createSign("RSA-SHA256");
  signer.update(tbs);
  signer.end();
  const signature = signer.sign(privateKey);
  return seq(tbs, algorithm, der(0x03, Buffer.concat([Buffer.from([0]), signature])));
}

function integer(value) {
  let hex = BigInt(value).toString(16);
  if (hex.length % 2) hex = "0" + hex;
  let bytes = Buffer.from(hex, "hex");
  if (bytes[0] & 0x80) bytes = Buffer.concat([Buffer.from([0]), bytes]);
  return der(0x02, bytes);
}

function oid(value) {
  const arcs = value.split(".").map(Number);
  const encoded = [arcs[0] * 40 + arcs[1]];
  for (const arc of arcs.slice(2)) {
    const parts = [arc & 0x7f];
    let remaining = Math.floor(arc / 128);
    while (remaining > 0) { parts.unshift((remaining & 0x7f) | 0x80); remaining = Math.floor(remaining / 128); }
    encoded.push(...parts);
  }
  return der(0x06, Buffer.from(encoded));
}

function seq(...values) { return der(0x30, Buffer.concat(values)); }
function lp(value) { return Buffer.concat([u32(value.length), value]); }
function u32(value) { const result = Buffer.alloc(4); result.writeUInt32LE(value); return result; }
function u64(value) { const result = Buffer.alloc(8); result.writeBigUInt64LE(BigInt(value)); return result; }
function der(tag, value) {
  if (value.length < 128) return Buffer.concat([Buffer.from([tag, value.length]), value]);
  const lengthBytes = [];
  let length = value.length;
  while (length > 0) { lengthBytes.unshift(length & 0xff); length >>>= 8; }
  return Buffer.concat([Buffer.from([tag, 0x80 | lengthBytes.length, ...lengthBytes]), value]);
}

function crc32(bytes) {
  let crc = 0xffffffff;
  for (const byte of bytes) {
    crc ^= byte;
    for (let bit = 0; bit < 8; bit += 1) crc = (crc >>> 1) ^ ((crc & 1) ? 0xedb88320 : 0);
  }
  return (crc ^ 0xffffffff) >>> 0;
}
