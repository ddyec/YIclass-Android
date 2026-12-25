# YIClass Android

面向 **Android 8.0（API 26）+** 的原生课表与日程应用，UI 层采用 **Kotlin + Jetpack Compose + Material 3 Expressive** 声明式构建，核心逻辑与解析模块由纯 Java 编写；支持 5 套主题色 / 浅色 / 深色 / 动态配色、本地教务 PDF 解析、多尺寸桌面小组件、锁屏常驻课表卡片以及 DeepSeek AI 课表助手。

本项目原思路与基础框架源自 [wykwey/YIClass](https://github.com/wykwey/YIClass)，在 Android 端以原生架构独立重构，沿用统一的 YIClass 书页图标与 Apache License 2.0 开源协议。

---

## 界面预览

| 周视图 | 日视图 | 日程 | 设置 | AI 助手 |
| :---: | :---: | :---: | :---: | :---: |
| ![周视图](docs/screenshots/week-light.png) | ![日视图](docs/screenshots/day-light.png) | ![日程](docs/screenshots/agenda-light.png) | ![设置](docs/screenshots/settings-light.png) | ![AI 助手](docs/screenshots/assistant-light.png) |

---

## 主要功能

- **多视图课表**：
  - **周视图**：实时课程状态条 + 完整周一至周日 Canvas 网格与 4+4+2 午休/晚间分割带，视口自适应行高不遮挡；本周/当日无晚课时自动折叠第 9–10 节，也可通过底部胶囊随时切换，并支持左右滑动切周与 20 周网格快速跳转。
  - **日视图与列表视图**：日视图配备三时段负荷条、连续时间轴与空闲时段提示；列表视图支持实时搜索课程/教室/教师及类型筛选。
  - **灵活编辑**：支持快捷节次与提醒预设、连续/离散/单双周次，以及单次调课或删除。
- **日程与提醒**：
  - 日程页内置环形完成度进度仪表面板、快捷筛选、卡内勾选交互与语义化相对日期标签，与课程共用时间冲突检测。
  - 支持课前/日程到点提醒、Android 13+ 通知与精确闹钟授权入口，以及设备重启或时区变更后的自动恢复。
- **桌面小组件与锁屏常驻卡片**：
  - 提供 **小号（2×2）**、**中号（4×2）**、**大号（4×3）** 三种支持自由缩放的桌面小组件：正在上课时独占展示当前课程，课前展示今日待上列表，晚间最后一节课结束后自动切换明日预告。
  - 支持在设置中开启**锁屏常驻课表卡片**，并支持长按桌面图标的快捷方式。
- **AI 课表助手**：
  - 采用与 iOS 版一致的极简全屏对话界面，内置 **DeepSeek V4.1 Flash / V4 Pro** 两档模型切换与**深度思考**开关；AI 请求运行在独立可取消执行器中，不阻塞本地导入与备份。
  - 自动注入本校真实作息节次表、当前教学周与 14 天日历对照，支持多轮上下文与附件摘要记忆、局部更新自动保留原有课程字段以及 JSON 校验自愈重试。
  - 支持自然语言查询冲突、增删课程、单次调课、安排日程，以及直接上传 **表格（`.xlsx` / `.xls` / `.csv` / `.tsv`）**、**PDF**、**截图**或**文本文件**（带 `<untrusted_schedule>` / `<untrusted_attachment>` 双重防注入隔离）；本地识别失败时自动转高清页图或原文件直交 AI 生成标准课表（接口不支持 `file` 类型时自动回退为高清页图）。
  - 所有 AI 课表修改均先经全字段二次确认弹窗（支持一键导出标准 JSON 课表文件）并自动保存恢复点，支持对话内一键撤销与按需懒加载历史版本回滚。
- **本地 PDF 导入与备份**：
  - 本地按真实星期表头与文字坐标解析教务 PDF（支持旋转页面、多页续表与单双周），逐项勾选核对并去重后导入；应用内 PDF 预览支持**图片预览 / 结构化文本**双模式与后台异步渲染。
  - 支持课表、学期首周、时区与作息时间的 JSON 导出与恢复；备份文件不包含 API Key。
- **外观与安全**：
  - 设置页内置主题色工坊，支持跟随系统 / 浅色 / 深色模式、5 套精选品牌配色（深海蓝、翡松绿、暮光紫、琥珀橙、绯樱粉）以及 Android 12+ 动态配色（Material You）。
  - 数据保存在本地 SQLite，API Key 使用 Android Keystore 加密存储。

---

## 下载与安装

最新安装包可在 [GitHub Releases](https://github.com/ddyec/YIclass-Android/releases) 直接下载：

| 版本 | 安装包 | 说明 |
| --- | --- | --- |
| **v2.0.3** | [YIClass-v2.0.3.apk](https://github.com/ddyec/YIclass-Android/releases/download/v2.0.3/YIClass-v2.0.3.apk) | 推荐下载，已开启 R8 优化与体积精简（`v1.2.3`/`v1.2.4`/`v2.0.0`/`v2.0.1`/`v2.0.2` 可直接覆盖升级） |
| **v2.0.3** | [YIClass-v2.0.3-debug.apk](https://github.com/ddyec/YIclass-Android/releases/download/v2.0.3/YIClass-v2.0.3-debug.apk) | 调试版本 |

也可在 [Actions 页面](https://github.com/ddyec/YIclass-Android/actions) 获取每次提交自动构建的产物。

---

## 本地构建与测试

环境要求：**JDK 21**（源码目标 Java 17）、**Android SDK 35**，仓库已包含 Gradle Wrapper。

```bash
# 在根目录 local.properties 中设置 sdk.dir=/your/Android/Sdk
# Debug 构建与测试（无需签名凭据）
./gradlew :core:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug

# Release 构建（需显式提供签名环境变量）
YICLASS_KEYSTORE=/path/to/release.keystore \
YICLASS_STORE_PASSWORD=*** \
YICLASS_KEY_ALIAS=*** \
YICLASS_KEY_PASSWORD=*** \
./gradlew :app:assembleRelease
```

通过 ADB 安装到真机：

```bash
adb install -r app/build/outputs/apk/release/YIClass-v2.0.3.apk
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
