package io.github.all2next.vpn.core.migration

/**
 * 仅供历史数据迁移和兼容路径使用的旧标识。
 * 数据库文件、Keystore 密钥、后端地址及设备 ID 命名空间在兼容周期内不可直接改写。
 */
internal object LegacyBrandIdentifiers {
    const val DATABASE_NAME_BEFORE_BRANDING = "vpn.db"
    const val DATABASE_NAME_FIREFLY = "firefly_vpn.db"
    const val SQLCIPHER_WRAP_KEY_ALIAS = "firefly_sqlcipher_wrap_key_v1"
    const val APP_CONFIG_PREFERENCES = "chimera_app_config"
    const val HISTORICAL_DEFAULT_BACKEND_URL = "https://chimera.11145149.xyz"
    const val ACCOUNT_DEVICE_ID_NAMESPACE = "fireflyvpn-account:"
}
