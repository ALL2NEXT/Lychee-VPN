import type { Env } from "../../../infrastructure/runtime/env.ts";
import { observedFetch } from "../../../infrastructure/runtime/observability.ts";
import { decodeExternalSubscriptionContent } from "../format/content.ts";
import { normalizeRemoteUrl } from "../format/index.ts";
import { decodeBase64, encodeBase64 } from "../format/text.ts";
import { MAX_MANAGED_SUBSCRIPTION_BYTES } from "../domain/subscription.constants.ts";
import type { SubscriptionTrafficMetadata } from "../types/subscription.types.ts";

// 兼容客户端读取的 Subscription-Userinfo 头，数字字段统一转换为字节和毫秒。
function parseSubscriptionUserInfo(value: string | null): SubscriptionTrafficMetadata | null {
  if (!value) return null;
  const fields = new Map<string, number>();
  for (const part of value.split(/[;,]/)) {
    const separator = part.indexOf("=");
    if (separator <= 0) continue;
    const key = part.slice(0, separator).trim().toLowerCase();
    if (!["upload", "download", "total", "expire"].includes(key)) continue;
    const raw = part.slice(separator + 1).trim();
    if (!/^\d+$/.test(raw)) continue;
    const number = Number(raw);
    if (!Number.isSafeInteger(number) || number < 0) continue;
    fields.set(key, number);
  }
  if (!fields.size) return null;
  const expireSeconds = fields.get("expire") || 0;
  const expireAtMillis = expireSeconds > 0 && expireSeconds <= Math.floor(Number.MAX_SAFE_INTEGER / 1000)
    ? expireSeconds * 1000
    : null;
  return {
    uploadBytes: fields.get("upload") ?? null,
    downloadBytes: fields.get("download") ?? null,
    totalBytes: fields.get("total") ?? null,
    expireAtMillis,
  };
}

async function readManagedSubscriptionBody(response: Response) {
  const declaredLength = Number(response.headers.get("content-length"));
  if (Number.isFinite(declaredLength) && declaredLength > MAX_MANAGED_SUBSCRIPTION_BYTES) {
    await response.body?.cancel();
    throw new Error("managed_subscription_too_large");
  }
  if (!response.body) return "";

  const reader = response.body.getReader();
  const decoder = new TextDecoder();
  let receivedBytes = 0;
  let content = "";
  while (true) {
    const { done, value } = await reader.read();
    if (done) break;
    receivedBytes += value.byteLength;
    if (receivedBytes > MAX_MANAGED_SUBSCRIPTION_BYTES) {
      await reader.cancel("managed_subscription_too_large");
      throw new Error("managed_subscription_too_large");
    }
    content += decoder.decode(value, { stream: true });
  }
  return content + decoder.decode();
}

// 与 Android 私人源 AUTO 模式相同，兼容按 User-Agent 返回不同格式的机场。
const SUBSCRIPTION_USER_AGENTS = [
  "NekoBox/Android/1.4.2 (Prefer ClashMeta Format)",
  "sing-box/1.15.0", "Singbox/1.14", "clash-meta", "v2rayN/7.8.2",
  "Throne/1.0.0", "sing-box/1.14.0",
];

function subscriptionName(headers: Headers, url: string) {
  const decodeTitle = (value: string) => {
    const title = value.trim().replace(/^"|"$/g, "");
    return /^base64:/i.test(title) ? decodeBase64(title.slice(7))?.trim() || "" : title;
  };
  for (const key of ["profile-title", "subscription-name"]) {
    const value = headers.get(key)?.trim();
    if (value && decodeTitle(value)) return decodeTitle(value).slice(0, 120);
  }
  const disposition = headers.get("content-disposition") || "";
  const extended = disposition.match(/(?:^|;)\s*filename\*\s*=\s*UTF-8''([^;]+)/i)?.[1];
  const filename = extended || disposition.match(/(?:^|;)\s*filename\s*=\s*("[^"]*"|[^;]+)/i)?.[1];
  if (filename) {
    let title = filename.trim().replace(/^"|"$/g, "");
    if (extended) { try { title = decodeURIComponent(title); } catch { title = ""; } }
    title = title.split(/[\\/]/).pop()!.replace(/\.(?:yaml|yml|txt|conf)$/i, "").trim();
    if (title) return title.slice(0, 120);
  }
  return new URL(url).hostname.replace(/^www\./, "");
}

export async function fetchExternalSubscription(url: string, options: { deduplicate?: boolean; env?: Env } = {}) {
  const normalized = normalizeRemoteUrl(url);
  if (!normalized) throw new Error("invalid_subscription_url");
  const target = new URL(normalized);
  const authorization = target.username || target.password ? "Basic " + encodeBase64(`${decodeURIComponent(target.username)}:${decodeURIComponent(target.password)}`) : "";
  target.username = ""; target.password = "";
  let failure = new Error("external_subscription_unreachable");
  // 一条来源的自动尝试共享 25 秒，避免失败来源长时间占据整个导入请求。
  const deadline = Date.now() + 25000;
  for (const userAgent of SUBSCRIPTION_USER_AGENTS) {
    if (Date.now() >= deadline) break;
    try {
      const response = await observedFetch(options.env, target.href, {
        method: "GET", redirect: "follow", signal: AbortSignal.timeout(Math.max(1, deadline - Date.now())),
        headers: { accept: "text/plain, application/yaml, application/json, */*;q=0.1", "user-agent": userAgent, ...(authorization ? { authorization } : {}) },
      });
      if (!response.ok) {
        await response.body?.cancel();
        throw new Error(`external_subscription_http_${response.status}`);
      }
      const traffic = parseSubscriptionUserInfo(response.headers.get("subscription-userinfo"));
      const content = decodeExternalSubscriptionContent(await readManagedSubscriptionBody(response), options);
      return {
        content,
        name: subscriptionName(response.headers, normalized),
        nodeCount: content.split("\n").length,
        traffic,
      };
    } catch (error) {
      if (error instanceof Error && error.message === "managed_subscription_too_large") throw error;
      failure = error instanceof Error && /^(?:external_subscription_http_|subscription_must_be_plaintext_nodes)/.test(error.message)
        ? error : new Error("external_subscription_unreachable");
    }
  }
  throw failure;
}
