# YIClass Android

面向 **Android 8.0（API 26）+** 的原生课表与日程应用，使用 Java 与 Material 3 从零编写，支持浅色 / 深色 / 动态配色、本地教务 PDF 解析、多尺寸桌面小组件、锁屏常驻课表卡片以及 DeepSeek AI 课表助手。

本项目独立于旧版 Flutter 仓库，采用统一的 YIClass 书页图标，沿用 Apache License 2.0 开源协议。

---

## 界面预览

| 周视图 | 日视图 | 日程 | 设置 | AI 助手 |
| :---: | :---: | :---: | :---: | :---: |
| ![周视图](docs/screenshots/week-light.png) | ![日视图](docs/screenshots/day-light.png) | ![日程](docs/screenshots/agenda-light.png) | ![设置](docs/screenshots/settings-light.png) | ![AI 助手](docs/screenshots/assistant-light.png) |

---

## 主要功能

- **多视图课表**：
  - **周视图**：完整展示周一至周日课表；本周无晚课时自动折叠第 9–10 节，有晚课时自动展开，也可通过底部胶囊随时切换。
  - **日视图与列表视图**：聚焦当日课程与日程安排，或按周次集中浏览全部课程。
  - **灵活编辑**：支持连续周次、离散周次与单双周；单次课程与循环课程分开管理，支持只调整或删除某一天的单次课程。
- **日程与提醒**：
  - 支持添加单次日程并标记完成状态，与课程共用时间冲突检测。
  - 支持课前/日程到点提醒、Android 13+ 通知与精确闹钟授权入口，以及设备重启或时区变更后的自动恢复。
- **桌面小组件与锁屏常驻卡片**：
  - 提供 **小号（2×2）**、**中号（4×2）**、**大号（4×3）** 三种支持自由缩放的桌面小组件：正在上课时独占展示当前课程，课前展示今日待上列表，晚间最后一节课结束后自动切换明日预告。
  - 支持在设置中开启**锁屏常驻课表卡片**，并支持长按桌面图标的快捷方式。
- **AI 课表助手**：
  - 采用与 iOS 版一致的极简全屏对话界面，内置 **DeepSeek V4.1 Flash / V4 Pro** 两档模型切换与**深度思考**开关。
  - 支持自然语言查询冲突、增删课程、单次调课、安排日程，以及附加**截图**或 **PDF / 文本文件**供 AI 识别整理。
  - 每次 AI 修改课表前自动保存恢复点，支持对话内一键撤销，也可在历史记录中切换对话或恢复到任意更改前的课表。
- **本地 PDF 导入与备份**：
  - 本地按真实星期表头与文字坐标解析教务 PDF（支持旋转页面、多页续表与单双周），逐项勾选核对并去重后导入；支持应用内直接查看原始 PDF。
  - 支持课表、学期首周、时区与作息时间的 JSON 导出与恢复；备份文件不包含 API Key。
- **外观与安全**：
  - 支持跟随系统、浅色、深色主题以及 Android 12+ 动态配色（Material You）。
  - 数据保存在本地 SQLite，API Key 使用 Android Keystore 加密存储。

---

## 下载与安装

最新安装包可在 [GitHub Releases](https://github.com/ddyec/YIclass-Android/releases) 直接下载：

| 版本 | 安装包 | 说明 |
| --- | --- | --- |
| **v1.2.4** | [app-release.apk](https://github.com/ddyec/YIclass-Android/releases/download/v1.2.4/app-release.apk) | 推荐下载，已开启 R8 优化与体积精简 |
| **v1.2.4** | [app-debug.apk](https://github.com/ddyec/YIclass-Android/releases/download/v1.2.4/app-debug.apk) | 调试版本 |

也可在 [Actions 页面](https://github.com/ddyec/YIclass-Android/actions) 获取每次提交自动构建的产物。

---

## 本地构建与测试

环境要求：**JDK 21**（源码目标 Java 17）、**Android SDK 35**，仓库已包含 Gradle Wrapper。

```bash
# 在根目录 local.properties 中设置 sdk.dir=/your/Android/Sdk
./gradlew :core:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease
```

通过 ADB 安装到真机：

```bash
adb install -r app/build/outputs/apk/release/app-release.apk
```

如需使用本地私有教务 PDF 文件运行真实文档回归测试（包含 0°/90°/180°/270° 旋转页面校验）：

```bash
./gradlew :core:test :app:testDebugUnitTest -Dfixture.pdf=/absolute/path/timetable.pdf
```

> 教务 PDF 通常不包含作息钟点与开学首周日期，导入前可在设置中核对「学期首周」与「作息时间」。

---

## 目录结构

```text
core/      纯 Java 核心：课程模型、周次解析、冲突检测、时间计算、PDF 表格解析与 AI 方案校验
app/       Android 应用：Material 3 界面、SQLite 存储、PDFBox、提醒、桌面小组件与 AI 助手
docs/      架构说明、验证记录与界面截图
```

更多说明见 [架构文档](docs/ARCHITECTURE.md)、[验证记录](docs/VALIDATION.md) 与 [第三方许可说明](NOTICE.md)。

---

## 开源协议

本项目采用 [Apache License 2.0](LICENSE) 开源协议，第三方依赖及版权声明见 [NOTICE.md](NOTICE.md)。
