import type { SubscriptionGroup, SubscriptionSource } from "../types/subscription.types.ts";

/** 按订阅配置签名维护版本；普通订阅彼此独立，负载均衡订阅作为一项整体管理。 */
export function reconcileSubscriptionVersions(
  currentGroups: SubscriptionGroup[],
  nextGroups: SubscriptionGroup[],
  currentVersions: Record<string, number>,
) {
  const currentSignatures = subscriptionSignatures(currentGroups);
  const nextVersions = { ...currentVersions };
  for (const group of nextGroups) {
    for (const [subscriptionId, signature] of groupSubscriptionSignatures(group)) {
      const version = nextVersions[subscriptionId] ?? 0;
      nextVersions[subscriptionId] = currentSignatures.get(subscriptionId) === signature
        ? version
        : Math.min(Number.MAX_SAFE_INTEGER, version + 1);
    }
  }
  return nextVersions;
}

function subscriptionSignatures(groups: SubscriptionGroup[]) {
  return new Map(groups.flatMap((group) => [...groupSubscriptionSignatures(group)]));
}

function groupSubscriptionSignatures(group: SubscriptionGroup) {
  return group.subscriptions.map((source) => [
    source.id,
    JSON.stringify(subscriptionSignatureSource(source)),
  ] as const);
}

function subscriptionSignatureSource(source: SubscriptionSource) {
  const signatureSource = { ...source };
  delete signatureSource.contentKey;
  return signatureSource;
}

export function incrementSubscriptionVersions(
  versions: Record<string, number>,
  subscriptionIds: Iterable<string>,
) {
  const next = { ...versions };
  for (const subscriptionId of subscriptionIds) {
    next[subscriptionId] = Math.min(Number.MAX_SAFE_INTEGER, (next[subscriptionId] ?? 0) + 1);
  }
  return next;
}
