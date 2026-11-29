package io.github.HanJason233.chimera.core.platform.launcher

import io.github.HanJason233.chimera.R

data class LauncherIdentityPreset(
    val id: String,
    val iconLabel: String,
    val previewIconResource: Int,
    val aliasName: String
)

object LauncherIdentityPresets {
    // 主题设置与桌面入口共用图标预设。
    val all = listOf(
        LauncherIdentityPreset("android", "默认图标", R.mipmap.ic_launcher, "LauncherAliasAndroid"),
        LauncherIdentityPreset("shield", "盾牌", R.mipmap.ic_launcher_shield, "LauncherAliasShield"),
        LauncherIdentityPreset("bolt", "闪电", R.mipmap.ic_launcher_bolt, "LauncherAliasBolt")
    )

    fun find(id: String): LauncherIdentityPreset =
        all.firstOrNull { it.id == id } ?: all.first()
}
