# 剧织 Juzhi

剧织是一款面向小说和故事创作者的 Android 剧情关系图编辑器。你可以在一张无限画布上摆放剧情节点，用带方向和注释的关系线梳理人物、事件和伏笔，随时调整剧情分支。

**当前为 M9 源码预览。** 核心编辑流程已有真机验收记录。M9 的大画布性能和长时间编辑仍待完成整体验收。

## 下载体验

在安卓设备上打开 [M9 预览版发布页](https://github.com/CC314631/juzhi/releases/tag/m9-preview)，在 Assets 中下载 `juzhi-m9-preview.apk` 后安装。这是供体验使用的 Debug 安装包。

## 可以做什么

- 新建项目，在画布上平移、双指缩放，添加和编辑剧情节点。
- 用曲线连接节点，为关系添加短标签或长备注，也可以在一条关系中插入新节点。
- 撤销或重做编辑。项目自动保存在设备上，重新打开时可继续编辑。
- 导入、导出和分享 `.juzhi` 项目文件。导入会创建一个独立的新项目。
- 为项目选择纸张底色、网格和坐标轴。M9 还加入了大画布可见性优化和设备内恢复副本。

## 构建和运行

应用最低支持 Android 7.0（API 24）。从源码构建需要 Android SDK（`android-37.0`），项目的 Gradle Daemon 配置使用 JDK 25。用 Android Studio 打开仓库根目录，完成 Gradle 同步后运行 `app` 模块。

也可以在仓库根目录使用 Gradle Wrapper：

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

Linux 和 macOS 上使用 `./gradlew :app:testDebugUnitTest :app:assembleDebug`。Debug 安装包生成在 `app/build/outputs/apk/debug/`。

## 实现和验证

界面使用 Kotlin 和 Jetpack Compose。画布坐标变换、关系曲线几何及核心编辑规则在纯 Kotlin 层处理，项目与画布数据由 Room 保存在设备上。

M9 在平移和缩放时复用节点、曲线的几何边界，将更多组合和绘制工作限制在视口附近。历史 JVM 测量中，在 1 万节点、2 万条关系的合成数据上，可见对象热查询平均耗时由 **2.084 ms** 降至 **0.370 ms**。该指标只覆盖查询本身。[查看测量条件和结果](docs/benchmarks/M9-VISIBILITY-CACHE-ROUND.md)

[技术架构](ARCHITECTURE.md) · [开发路线图](ROADMAP.md) · [M9 范围与验收记录](docs/tasks/TASK-009-LARGE-CANVAS-PERFORMANCE-AND-DATA-SAFETY.md)
