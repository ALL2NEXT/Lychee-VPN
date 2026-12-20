package io.github.all2next.vpn.app.initialization

import io.github.all2next.vpn.core.platform.configuration.AppConfig
import android.app.Application
import android.content.Intent
import io.github.all2next.vpn.app.MainActivity
import io.github.all2next.vpn.modules.connection.api.VpnNotificationDestination
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.github.all2next.vpn.core.engine.assets.RoutingAssetsRepository
import io.github.all2next.vpn.core.engine.assets.RuleManager
import io.github.all2next.vpn.core.platform.security.NativeSecurityDetector

class VpnApplication : Application(), VpnNotificationDestination {
    override fun vpnNotificationIntent(): Intent =
        Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_SHOW_VPN)

    
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    
    override fun onCreate() {
        super.onCreate()

        AppConfig.initialize(this)
        
        // 仅注册系统代理变化监听；完整环境检测在官方源请求前执行。
        NativeSecurityDetector.start(this)

        // 首次启动从 APK assets 初始化 Xray Geo 数据库，已存在的文件保留原样。
        applicationScope.launch(Dispatchers.IO) {
            val result = RoutingAssetsRepository(this@VpnApplication).initializeBundledAssets()
            if (result.copied.isNotEmpty()) {
                Log.i("VpnApplication", "Initialized bundled Geo assets: ${result.copied.joinToString()}")
            }
            if (result.failed.isNotEmpty()) {
                Log.w("VpnApplication", "Bundled Geo asset initialization failed: ${result.failed.joinToString()}")
            }
        }
        
        // 自动更新受资源文件页面中的 sing-box 规则集开关控制。
        applicationScope.launch(Dispatchers.IO) {
            // 优先加载首页所需的数据库和网络数据；VPN 先启动时仍可使用 APK 内置规则。
            delay(15_000)
            try {
                val result = RuleManager.updateRuleSets(this@VpnApplication)
                if (result.failed.isNotEmpty()) {
                    Log.w("VpnApplication", "Rule set update failed: ${result.failed.joinToString()}")
                }
            } catch (e: Exception) {
                Log.w("VpnApplication", "Background rule set update failed", e)
            }
        }
    }
}
