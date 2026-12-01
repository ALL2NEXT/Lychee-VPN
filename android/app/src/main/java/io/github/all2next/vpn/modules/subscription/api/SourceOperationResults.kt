package io.github.all2next.vpn.modules.subscription.api

enum class SubscriptionGroupCreateResult {
    CREATED,
    MULTIPLE_CREATED,
    PARTIAL_CREATED,
    INVALID,
    FETCH_FAILED
}

enum class SubscriptionGroupEditResult {
    UPDATED,
    INVALID,
    FETCH_FAILED,
    NOT_FOUND
}

enum class SubscriptionGroupRefreshResult {
    REFRESHED,
    INVALID,
    FETCH_FAILED,
    NOT_FOUND,
    BUSY
}

enum class SubscriptionGroupNodeImportResult {
    IMPORTED,
    ALREADY_EXISTS,
    INVALID,
    NOT_FOUND
}

enum class LocalGroupNodeEditResult {
    UPDATED,
    INVALID,
    NOT_FOUND
}

enum class LocalGroupNodeDeleteResult {
    DELETED,
    NOT_FOUND,
    IN_USE
}

enum class SubscriptionNodeDeleteResult {
    DELETED,
    NOT_FOUND,
    IN_USE
}

/** Coordinates personal subscription group CRUD, refresh, import, and icon operations. */
