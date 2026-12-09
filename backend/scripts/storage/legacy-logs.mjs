import { deepStrictEqual } from "node:assert/strict";
import { columns } from "./legacy-data.mjs";

const LOG_COLUMNS = [
  "id", "log_id", "host", "occurred_at", "category", "request_id", "actor", "method", "path",
  "status", "duration_ms", "ip", "user_uid", "device_id", "identity_source", "user_agent", "message", "details",
];
const PAYLOAD_COLUMNS = ["log_id", "occurred_at", "part_index", "part_count", "content"];

function rowValues(row, names) {
  return names.map((name) => row[name]);
}

export async function migrateHistoricalLogs(source, target, write) {
  const logColumns = columns(source, "system_logs_mb");
  const payloadColumns = columns(source, "system_log_payload_parts_mb");
  const payloadCount = payloadColumns.size
    ? source.prepare("SELECT COUNT(*) AS n FROM system_log_payload_parts_mb").get().n : 0;
  if (!logColumns.size && !payloadCount) return { logs: 0, logPayloadParts: 0 };
  if (!logColumns.size) throw new Error("legacy_log_table_missing");

  const select = LOG_COLUMNS.map((name) => {
    if (name === "log_id") return logColumns.has(name)
      ? "COALESCE(NULLIF(log_id, ''), 'legacy-' || id) AS log_id" : "'legacy-' || id AS log_id";
    if (logColumns.has(name)) return name;
    return (name === "status" || name === "duration_ms" ? "NULL" : "''") + " AS " + name;
  }).join(", ");
  const logs = source.prepare(`SELECT ${select} FROM system_logs_mb WHERE id > ? ORDER BY id LIMIT 100`);
  const byRequest = payloadColumns.has("request_id");
  const legacyKey = byRequest ? "request_id" : "log_id";
  const readParts = payloadColumns.size ? source.prepare(
    `SELECT occurred_at, part_index, part_count, content FROM system_log_payload_parts_mb
     WHERE ${legacyKey} = ? ORDER BY part_index`,
  ) : null;
  const legacyRequests = byRequest ? source.prepare(
    `SELECT id, occurred_at FROM system_logs_mb WHERE request_id = ? AND category = 'request'`,
  ) : null;

  let lastId = 0;
  let logCount = 0;
  let partCount = 0;
  let group = [];
  let bytes = 0;
  for (;;) {
    const page = logs.all(lastId);
    if (!page.length) break;
    for (const log of page) {
      lastId = log.id;
      let payload = [];
      if (byRequest && log.category === "request" && log.request_id) {
        const parts = readParts.all(log.request_id);
        if (parts.length) {
          const candidates = legacyRequests.all(log.request_id);
          const matchingTime = candidates.filter((candidate) => candidate.occurred_at === parts[0].occurred_at);
          const matched = matchingTime.length ? matchingTime : candidates;
          if (matched.length !== 1) throw new Error(`legacy_log_payload_ambiguous:${log.id}`);
          if (matched[0].id === log.id) payload = parts;
        }
      } else if (!byRequest && readParts) {
        payload = readParts.all(log.log_id);
      }
      if (payload.some((part, index) => part.part_index !== index || part.part_count !== payload.length)) {
        throw new Error(`legacy_log_payload_incomplete:${log.id}`);
      }
      const parts = payload.map((part) => ({ log_id: log.log_id, ...part }));
      const rowBytes = Buffer.byteLength(JSON.stringify({ log, parts }));
      if (group.length >= 100 || group.length && bytes + rowBytes > 1_500_000) {
        await migrateLogBatch(target, group, write);
        group = [];
        bytes = 0;
      }
      group.push({ log, parts });
      bytes += rowBytes;
      logCount += 1;
      partCount += parts.length;
    }
  }
  if (group.length) await migrateLogBatch(target, group, write);
  if (partCount !== payloadCount) throw new Error(`legacy_log_payload_unmatched:${payloadCount - partCount}`);
  const sourceLogCount = source.prepare("SELECT COUNT(*) AS n FROM system_logs_mb").get().n;
  if (logCount !== sourceLogCount) throw new Error("legacy_log_count_mismatch");
  return { logs: logCount, logPayloadParts: partCount };
}

async function migrateLogBatch(db, rows, write) {
  const logFields = LOG_COLUMNS.join(", ");
  const partFields = PAYLOAD_COLUMNS.join(", ");
  const logIds = rows.map(({ log }) => log.log_id);
  if (write) {
    const changedLog = LOG_COLUMNS.filter((name) => name !== "log_id")
      .map((name) => `${name} IS NOT excluded.${name}`).join(" OR ");
    await db.batch(rows.flatMap(({ log, parts }) => [
      db.prepare(`INSERT INTO system_logs_mb (${logFields})
        VALUES (${LOG_COLUMNS.map(() => "?").join(", ")})
        ON CONFLICT(log_id) DO UPDATE SET log_id = NULL WHERE ${changedLog}`)
        .bind(...rowValues(log, LOG_COLUMNS)),
      ...parts.map((part) => db.prepare(`INSERT INTO system_log_payload_parts_mb (${partFields})
        VALUES (?, ?, ?, ?, ?) ON CONFLICT(log_id, part_index) DO UPDATE SET content = NULL
        WHERE occurred_at IS NOT excluded.occurred_at OR part_count IS NOT excluded.part_count
          OR content IS NOT excluded.content`).bind(...rowValues(part, PAYLOAD_COLUMNS))),
    ]));
  }
  const [logRows, partRows] = await db.batch([
    db.prepare(`SELECT ${logFields} FROM system_logs_mb WHERE log_id IN (SELECT value FROM json_each(?))`)
      .bind(JSON.stringify(logIds)),
    db.prepare(`SELECT ${partFields} FROM system_log_payload_parts_mb
      WHERE log_id IN (SELECT value FROM json_each(?)) ORDER BY log_id, part_index`).bind(JSON.stringify(logIds)),
  ]);
  const byId = new Map(logRows.results.map((row) => [row.log_id, row]));
  const partsById = new Map();
  for (const part of partRows.results) {
    const parts = partsById.get(part.log_id) ?? [];
    parts.push(part);
    partsById.set(part.log_id, parts);
  }
  for (const { log, parts } of rows) {
    try {
      deepStrictEqual(rowValues(byId.get(log.log_id), LOG_COLUMNS), rowValues(log, LOG_COLUMNS));
      deepStrictEqual(
        (partsById.get(log.log_id) ?? []).map((part) => rowValues(part, PAYLOAD_COLUMNS)),
        parts.map((part) => rowValues(part, PAYLOAD_COLUMNS)),
      );
    } catch {
      throw new Error(`legacy_log_verification_failed:${log.id}`);
    }
  }
}
