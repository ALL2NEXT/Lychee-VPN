

export const MAX_TRAFFIC_BYTES = 1e15;

export function boundedMegabytes(value: unknown) {
  const number = typeof value === "number" ? value : Number(value);
  return Number.isFinite(number) && number > 0
    ? Math.min(Math.round(number * 1e6) / 1e6, 1e9)
    : 0;
}

export function boundedBytes(value: unknown) {
  const number = typeof value === "number" ? value : Number(value);
  return Number.isFinite(number) && number > 0
    ? Math.min(Math.round(number), MAX_TRAFFIC_BYTES)
    : 0;
}

export function megabytesToBytes(value: unknown) {
  return boundedBytes(boundedMegabytes(value) * 1024 * 1024);
}

export function bytesToMegabytes(value: unknown) {
  return boundedMegabytes(boundedBytes(value) / (1024 * 1024));
}

export function reportBytes(bytesValue: unknown, legacyMegabytesValue: unknown) {
  if (bytesValue !== undefined && bytesValue !== null && bytesValue !== "") {
    return boundedBytes(bytesValue);
  }
  return megabytesToBytes(legacyMegabytesValue);
}
