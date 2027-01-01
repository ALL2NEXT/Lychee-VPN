# 节点分组

分组分为两个层级：

- 一级分组是节点源中的官方订阅分组和私人分组，负责节点的存储、导入、更新与管理。
- 二级分组是 `domain/ConnectionGroups.kt` 按地区规则从所选一级分组动态生成的「全球」及各国家与地区分组。二级分组只保存节点引用，不复制节点，也不允许嵌套。

来源筛选、多来源混合和按节点 ID 去重沿用到二级分组。没有地区信息的节点归入未知地区。原始分组或节点发生变化时，相关二级分组通过 Flow 自动刷新。

## 连接模型

`ConnectionPool` 只包含当前连接分组中可用且被随包内核支持的节点。`SingBoxOutboundBuilder` 为每个实际节点生成一个出站，并统一生成：

```text
proxy (selector)
├── auto (urltest)
├── node-a
├── node-b
└── node-c
```

`ConnectionRuntime` 保存内核实际读回的 `proxy` 选择和 `auto` 当前出口。所有可见分组使用同一套交互：节点列表首位是 URLTest 虚拟卡片，其余为真实节点卡片。点击 URLTest 卡片把 Selector 指向 `auto`，点击普通节点卡片固定手动出口，两种卡片互斥选中。URLTest 卡片展示内核中 `auto` 当前实际节点及延迟，但不写入节点数据库，也不参与节点计数、地区归类、导出和编辑删除。手动与自动偏好分别持久化在 `ConnectionSettings` 中，互不覆盖。

`RoomConnectionNodeInventory.load()` 与 `observe()` 共用同一候选解析链路。全球分组返回来源筛选后的全部可用兼容节点；具体地区按归一化国家码过滤，缺少国家码的节点归入未知地区。首次连接、跨分组重载和运行时观察不会使用不同的候选集合。

## 切换与更新

- 同一分组内点击普通节点或 URLTest 卡片只通过本地 Clash API 修改 `proxy`，不会重启内核或重建 VPN 隧道。
- `proxy` Selector 启用 `interrupt_exist_connections`。修改手动目标时会关闭仍绑定旧节点的连接，使新连接和实际出口立即使用新目标；VPN 内核与 TUN 不被重建。
- `RoomConnectionNodeInventory` 按当前连接分组观察数据；非当前分组的更新不会改变运行中的配置。
- 当前分组的候选集合或 URLTest 参数发生变化时，运行状态标记为待应用。用户应用后，`BoxVpnService` 准备并校验新配置，再替换 sing-box 进程。
- 跨分组切换复用现有 Android TUN：HEV 模式保留 HEV 数据面和 TUN，只替换 sing-box；sing-tun 模式保留 Android TUN 文件描述符并交给新 sing-box 进程。新配置启动失败时恢复旧配置，只有回滚也失败才关闭 VPN。

手动批量 204 测试使用独立内核进程，不修改运行中的选择与 URLTest 历史。

[Android 模块边界](../../../../../../../../../../../docs/module-boundaries.md)
