# 节点分组

`domain/PolicyGroups.kt` 按节点 ID 去重，复用仓库源筛选和地区分类。没有地区信息的节点进入其他地区。每个 URLTest 都只引用自己范围内的实际节点。Selector 的稳定标签与显示名分离，根组 GLOBAL 使用 `proxy`，避免和 Clash API 的虚拟 GLOBAL 重名。

`NodeCatalog` 提供待应用的节点池。`RoomConnectionNodeInventory` 为 VPN 服务加载和观察同一套筛选规则。`PolicySession` 从本地 Clash API 回读运行配置和当前选择，切换已加载成员时仅更新 Selector。节点、协议参数、地区或测速配置变化后，策略页继续展示运行快照，用户可选择重建连接。独立测速不修改运行中的选择。

[Android 模块边界](../../../../../../../../../../../docs/module-boundaries.md)
