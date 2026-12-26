package io.github.all2next.vpn.modules.subscription.api

internal enum class GroupSaveResult {
    SAVED,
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
