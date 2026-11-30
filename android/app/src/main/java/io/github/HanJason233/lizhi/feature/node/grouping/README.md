# lizhi 节点分组

该目录集中维护两类节点组：仓库源（官方源与私人源）和地区组。地区组根据用户选择的仓库源，将节点按地区动态汇总；首次使用时默认包含全部仓库源。

- `model/`：页面展示模型，不包含业务操作。
- `domain/`：纯分组及地区和订阅组织规则，保持无 Android UI 依赖，便于单元测试。
- `ui/`：统一页面入口、页面状态契约，以及地区组和仓库源 Compose 界面。
- `data/` 管理私人源、官方源移除和组成员写入，以及订阅图标。

模块边界：

- Room 查询继续由 `core/database/NodeDao.kt` 负责。
- DataStore 持久化继续由 `feature/settings/data/SettingsRepository.kt` 负责。
- `MainViewModel` 提供 `NodeGroupingScreenState` 需要的状态。组成员修改由 `SubscriptionGroupCoordinator` 执行。
- 应用导航只打开 `NodeGroupingDestination`，由该入口切换地区组和仓库源页面。

其他业务模块及依赖边界见[工程架构](../../../../../../../../../../../../docs/architecture.md#android)。
