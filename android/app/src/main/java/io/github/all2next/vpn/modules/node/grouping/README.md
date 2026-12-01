# 节点分组

本目录的 `domain/` 维护地区来源筛选、订阅来源回退和测试排序规则。节点选择和仓库分组查询由 `modules/node/application/NodeCatalog.kt` 提供，持久化由 `modules/node/data/` 管理。

地区和仓库页面由 `modules/subscription/ui/grouping` 组装，读取 `NodeGroups`、`NodeTests` 和 `SubscriptionSources`。订阅模块管理私人源的导入、刷新、图标和成员事务。

[Android 模块边界](../../../../../../../../../../../docs/module-boundaries.md)
