# TASK-007：Juzhi 文件格式与交换

> 所属里程碑：M7 文件格式与交换
> 文档状态：已完成自动化与人工验收，待提交
> 前置基线：M6B 已提交（`28d9c64`）
> 本任务不得开始 M8 或进行未获批准的视觉/性能重构

## 1. 目标

为**剧织**交付一项目一文件的离线交换闭环：安全导出 `.juzhi`、导入后原子新建本地项目并直接打开，以及分享副本。格式、校验、领域映射和数据访问边界必须可在纯 Kotlin 中测试；Android 只负责 SAF、URI 流和分享。

## 2. 已锁定的 v1 格式契约

- 正式可见名称为“剧织”；技术拼写为 `Juzhi`（类型/文档）、`juzhi`（扩展名/包路径）、`JUZHI_*`（常量）。不得使用 PlotWeave。
- 扩展名为 `.juzhi`，MIME 为 `application/vnd.juzhi.project+json`。
- v1 是单个 UTF-8 JSON 文件，不使用 ZIP/container、附件或嵌入缩略图。
- 顶层固定 `format: "juzhi-project"`、`formatVersion: 1`。读取器只接受精确已知版本；未来格式通过显式迁移器支持，不能静默忽略不认识的版本或字段。
- 文件使用显式 DTO，绝不直接序列化 Room 实体、Compose 状态、缓存或 CommandManager。

推荐的必要结构如下；字段命名在施工前可小幅调整，但语义不得变化：

```json
{
  "format": "juzhi-project",
  "formatVersion": 1,
  "project": { "sourceProjectId": "…", "name": "…" },
  "board": {
    "sourceBoardId": "…",
    "canvasAppearance": {
      "paperPreset": "white",
      "showGrid": false,
      "showAxes": false
    },
    "viewport": { "offsetX": 0, "offsetY": 0, "scale": 1 },
    "nextNodeId": 1,
    "nextEdgeId": 1,
    "nodes": [],
    "edges": []
  }
}
```

`nodes`/`edges` 必须表达并保持其数组顺序、稳定数值 ID、节点位置/宽度/正文、边端点/颜色/可空控制点/关系文字/详细备注/可空锚点，以及 ID 高水位。不得交换选择、编辑焦点、草稿、测量/绘制缓存、Undo/Redo、回收站状态、手动排序或缩略图。

## 3. Board 外观

每个 Board 的正式属性为：

- `paperPreset`：`white`、`warm-white`、`pale-green`、`light-gray`；
- `showGrid`、`showAxes`：相互独立的 Boolean；
- 默认值固定为 `white` / `false` / `false`。

M7 必须在纯 Kotlin 快照、Room 与 v1 JSON 中保存、校验、导入导出该属性，并让现有画布最小读取渲染它。它**不进入** `EditorState` 的 M5 历史或 `CommandManager`。M8 才交付纸张预设、网格/坐标轴切换和“恢复默认”的用户控件；缩略图应使用已保存的纸张背景。

Room 从 v2 升至 v3，以显式 `v2 → v3` 迁移在 `boards` 增加非空纸张预设和两个非空布尔字段，并以锁定默认值回填。既有项目图、视口、排序和缩略图不得被重建或丢失。

## 4. 导入、导出与分享语义

- 导入读取单个文件，大小上限为 **20 MiB**；这是单个 `.juzhi` 输入上限，不是 APK 或本地项目大小限制。
- MIME、扩展名和文件名只用于 picker 筛选；内容仍须经过 UTF-8、格式、版本、DTO、有限数值和完整图不变量校验。
- 导入永远分配新的本地 `ProjectId` 与 `BoardId`，绝不覆盖、合并或修改现有项目；文件 source ID 仅保留来源信息。节点/边 ID、顺序和高水位保持文件语义。
- 验证完成后，在一次 Room 事务内创建 Project、Board、Node 与 Edge；失败不得留下半项目。成功后进入新项目编辑器，缩略图异步生成。
- “导出到位置”使用 SAF `CreateDocument`；“导入”使用 SAF `OpenDocument`；不申请存储权限、不实现 DocumentsProvider。
- “分享副本”在应用 cache 中生成临时 `.juzhi`，通过 `FileProvider` 与一次性 URI 读权限发送 `ACTION_SEND`。SAF 目标文件不被当作分享缓存或反向覆盖。

## 5. 分层与预期职责

```text
Compose / Home UI
  ↕ Activity Result、错误状态、成功导航
Android file adapter
  ↕ ContentResolver URI streams / cache share copy
Pure Kotlin Juzhi exchange
  ↕ DTO、codec、validator、explicit mapper
ProjectExchangeRepository
  ↕ validated import/export snapshots
Room transaction / v2→v3 migration
```

- 纯 Kotlin：`JuzhiProjectDocument`、codec、版本路由、validator、DTO↔`ProjectBoardSnapshot` 显式映射。
- Repository：编辑器、首页与 Room 的唯一数据边界；导入 DAO 不接收 URI 或 JSON。
- Android：IO 必须后台执行、限制输入大小、关闭流、处理 SAF 取消和 `FileProvider` 分享。
- 建议仅新增官方 Kotlin serialization JSON 与其编译插件；现有 AndroidX Activity/Core 足以支持 SAF、结果契约与 `FileProvider`。
- applicationId/namespace 继续是 `com.pulenge.plotcanvas`。M7 不做包名迁移，避免将既有 Room 数据变成另一安装应用的数据孤岛。

## 6. 格式校验与兼容规则

校验顺序为：文件大小/UTF-8 → JSON 语法 → `format`/精确版本 → DTO 完整性 → `BoardSnapshot` / `EditorState` 不变量 → Repository 导入事务。必须拒绝：未知版本/字段、缺失必填字段、未知色板或纸张预设、非有限坐标/视口、非法 scale、非正或重复 ID、错误高水位、自环、同向重复边、悬空端点、非法控制点、备注与锚点不一致。

未来若格式改变，新增显式迁移器并保留旧格式测试；不使用 destructive import 或“尽力猜测”数据修复。当前数据库 v2→v3 迁移与外部 JSON 版本迁移是两条独立路径。

## 7. 图标输入与限制

剧织核心标记严格为“**四个圆形节点由交织曲线连接**”的既定几何结构，偏好深海军蓝背景与青→蓝→紫方向。用户已确认一份去除外围黑边、四角透明的正式 raster PNG，可作为 M7 彩色 launcher/adaptive 图标来源；实现必须非破坏性复制它，并从同一结构生成 monochrome 层，绝不以文字、书、笔、树或其他符号替代。

生产 SVG/矢量母版仍未提供，这是后续图标质量迭代的输入限制，但不阻塞本次 raster 自适应图标。Android 文件管理器对外部 SAF 文件的图标并不由本应用强制控制；不得为此引入 DocumentsProvider。

## 8. 非目标

- M8 的纸张预设/网格/坐标轴控件、恢复默认入口、完整主题、性能专项、SpatialIndex 或大图优化；
- ZIP/container、附件、缩略图嵌入、图片导出、云/账号/协作、项目合并/覆盖、批量导入；
- 多画布项目、复制/移动项目、历史持久化、Desktop/KMP 或无关重构；
- 图标几何重绘、替代符号或与既有 raster 结构不一致的图标重设计。

## 9. 验证与完成标准

- JVM：全部图字段与 `canvasAppearance` 往返；20 MiB 边界；损坏/未知版本/未知字段/非法几何/ID/锚点拒绝；显式格式迁移；导入新本地 ID 语义。
- Room：v2→v3 默认回填；既有项目无损读取；有效导入原子落库；无效输入前后数据库不变；导出再导入不丢图、视口或外观。
- Android/Compose：SAF 导入/取消/失败/成功直开；CreateDocument MIME 与建议 `.juzhi` 文件名；分享 Intent 的 MIME 和 URI 权限；M1～M6B 回归。
- 人工：系统 Files/Downloads 与至少一个其他文档提供方；损坏文件、重名导入、分享接收端；导入外观与缩略图背景；正式图标资源到位后再验收不同 launcher mask 与 Android 13+ themed icon。

仅在代码、迁移、自动化和可执行人工证据完成后更新 ROADMAP；生产图标资源缺失必须作为明确阻塞项记录，不能伪装为已验收。

## 10. 完成记录

- [x] JVM：111/111 通过，覆盖图字段与 `canvasAppearance` 往返、20 MiB 边界、未知版本/字段及非法图数据拒绝、导入新本地 ID 语义。
- [x] Room：v2→v3 默认回填、有效导入原子落库及导入后的数据、视口与外观保留，均有 Android 自动化覆盖。
- [x] Android/Compose：干净重启的 Pixel 7 Pro API 36 AVD 上完整套件 62/62 通过，覆盖文件交换 Android 适配器与 M1～M6B 回归。
- [x] 人工：真机已验收导出、分享、导入、导入后图数据与缩放、白纸默认和 launcher 图标；图标以当前已验收 raster 资源冻结，不再调整视觉。

M7 已具备代码、迁移、自动化和已记录人工证据；生产 SVG/矢量母版仍是后续图标质量迭代输入，不阻塞本任务。
