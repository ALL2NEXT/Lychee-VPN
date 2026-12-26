package io.github.all2next.vpn.modules.subscription.ui.grouping

import io.github.all2next.vpn.shared.model.NodeGroupSummary
import io.github.all2next.vpn.shared.model.NodeGroupType
import org.junit.Assert.assertEquals
import org.junit.Test

class SourceCardTest {
    @Test
    fun onlyRemoteSourcesWithPositiveQuotaShowUsage() {
        val local = NodeGroupSummary("id", "test", NodeGroupType.WAREHOUSE, nodeCount = 3)
        val remote = local.copy(subscriptionUrl = "https://example.org")
        assertEquals("本地", sourceSubtitle(local.copy(subscriptionTotalBytes = 1024)))
        assertEquals("远程", sourceSubtitle(remote))
        assertEquals("远程", sourceSubtitle(remote.copy(subscriptionTotalBytes = 0)))
        val capped = remote.copy(subscriptionTotalBytes = 1024 * 1024L)
        assertEquals("0B / 1MB", sourceSubtitle(capped))
        assertEquals("1.5KB / 1MB", sourceSubtitle(capped.copy(
            subscriptionUploadBytes = 512, subscriptionDownloadBytes = 1024
        )))
    }

    @Test
    fun compactTimeUsesElapsedMinutesAndFixedDayBoundaries() {
        val now = 1_800_000_000_000L
        fun ago(minutes: Long) = formatRelativeUpdate(now - minutes * 60_000L, now)
        assertEquals("", formatRelativeUpdate(null, now))
        assertEquals("未知", formatRelativeUpdate(0, now))
        assertEquals("刚刚", ago(0))
        assertEquals("1 分钟前", ago(1))
        assertEquals("17 小时前", ago(17 * 60))
        assertEquals("29 天前", ago(29 * 1440))
        assertEquals("1 个月前", ago(30 * 1440))
        assertEquals("1 年前", ago(365 * 1440))
    }
}
