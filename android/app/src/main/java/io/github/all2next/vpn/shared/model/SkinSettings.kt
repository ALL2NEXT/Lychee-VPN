package io.github.all2next.vpn.shared.model

/** 各连接状态图标可单独选择的动态效果。 */
enum class HomeIconMotionEffect(val storageName: String, val displayName: String) {
    NONE("none", "无"),
    ROTATE("rotate", "旋转"),
    BREATHE("breathe", "呼吸");

    companion object {
        fun fromStorage(value: String?): HomeIconMotionEffect = when (value) {
            "blink" -> BREATHE
            else -> entries.firstOrNull { it.storageName == value } ?: NONE
        }
    }
}

/** 应用唯一的全局外观配置，修改后直接作用于整个应用。 */
data class SkinSettings(
    val baseColorArgb: Long = DEFAULT_BASE_COLOR_ARGB,
    val themeMode: SkinThemeMode = SkinThemeMode.LIGHT,
    val navigationStyle: HomeNavigationStyle = HomeNavigationStyle.CLASSIC,
    val monetEnabled: Boolean = true,
    val homeDisconnectedImagePath: String? = null,
    val homeConnectingImagePath: String? = null,
    val homeDisconnectingImagePath: String? = null,
    val homeConnectedImagePath: String? = null,
    val homeDisconnectedIconEffect: HomeIconMotionEffect = HomeIconMotionEffect.NONE,
    val homeConnectingIconEffect: HomeIconMotionEffect = HomeIconMotionEffect.ROTATE,
    val homeDisconnectingIconEffect: HomeIconMotionEffect = HomeIconMotionEffect.BREATHE,
    val homeConnectedIconEffect: HomeIconMotionEffect = HomeIconMotionEffect.NONE,
    val showNodeProtocol: Boolean = false,
    val showNodeSecurity: Boolean = false,
    val showNodeTransport: Boolean = false,
    val showNodeCore: Boolean = false,
    val showNodeAddress: Boolean = false,
    val showNodePort: Boolean = false,
    /** 首页圆形测试面板展示的项目，与测速运行开关独立保存。 */
    val homeTestDisplayStages: List<SpeedTestStage> = listOf(
        SpeedTestStage.TCPING,
        SpeedTestStage.URL_TEST,
        SpeedTestStage.BANDWIDTH
    )
) {
    val nodeDisplaySettings: NodeDisplaySettings
        get() = NodeDisplaySettings(
            showAddress = showNodeAddress,
            showPort = showNodePort,
            showProtocol = showNodeProtocol,
            showSecurity = showNodeSecurity,
            showTransport = showNodeTransport,
            showCore = showNodeCore
        )

    companion object {
        const val DEFAULT_BASE_COLOR_ARGB: Long = 0xFF37474FL
    }
}
