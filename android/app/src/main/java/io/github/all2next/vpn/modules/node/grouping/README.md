# 节点分组

`domain/PolicyGroups.kt` 按节点 ID 去重，复用仓库源筛选和地区分类。GLOBAL 直接包含「全球」和各国家与地区策略组。没有地区信息的节点进入未知地区。每个策略组的首张卡片是原生 URLTest，其余卡片为该组节点。URLTest 只引用实际节点。根组 GLOBAL 使用 `proxy`，避免和 Clash API 的虚拟 GLOBAL 重名。

`PolicyPool.path` 生成从子 Selector 到 GLOBAL 的路径。点击任意策略组标题或自动选择卡片会恢复该组自动选择，点击节点会直接固定节点。全球自动选择直接引用全部筛选后节点。未连接时保存路径，连接后由 `PolicySession` 通过本地 Clash API 切换并回读确认。

`NodeCatalog` 提供待应用的节点池。`RoomConnectionNodeInventory` 为 VPN 服务加载和观察同一套筛选规则。节点、协议参数、地区或测速配置变化后，策略页继续展示运行快照，用户可选择重建连接。策略页的测速批次使用独立内核进程，不修改运行中的选择与 URLTest 历史。

[Android 模块边界](../../../../../../../../../../../docs/module-boundaries.md)
