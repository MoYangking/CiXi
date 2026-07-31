# 词隙（CiXi）

> 把零散时间变成稳定记忆。

词隙是一款面向英语词汇学习的 Android 应用。它把 CET4 词库、自定义单词、间隔复习、错词/模糊词专项练习和系统级悬浮提醒放在同一条学习流程里，让用户能在日常间隙中完成短而持续的复习。

## 主要能力

- 内置 CET4 词库，支持搜索并加入当前轮次
- 支持单词、词性、中文释义和联想记忆的批量导入
- 找不到释义时，可调用 OpenAI Chat Completions 兼容接口生成中文释义
- 基于答题结果安排后续复习，并追踪新词、学习中、已掌握状态
- 提供错词本、模糊词本、错题明细和历史轮次
- 通过前台服务、悬浮窗和快捷设置磁贴进行定时小测
- 支持开机、应用升级及服务异常后的提醒恢复

## 架构

项目采用单 Activity + Jetpack Compose，并按职责划分为五个边界：

| 边界 | 主要组件 | 职责 |
| --- | --- | --- |
| 应用装配 | `CiXiApplication`、`AppContainer`、`AppStartup` | 创建依赖、执行一次性初始化，不承载业务逻辑 |
| 学习领域 | `LearningRepository`、`ReviewScheduler`、`QuizQuestionFactory`、`HistoricalReviewSelector` | 编排词库、轮次、题目与复习规则 |
| 数据基础设施 | Room DAO、`AppDatabaseFactory`、`SettingsRepository`、`Cet4WordSeeder` | 持久化、迁移、设置读取和内置词库同步 |
| 提醒基础设施 | `ReminderController`、`ReminderService`、`ReminderKeepAliveManager`、各 Receiver | 接收提醒命令、运行前台服务并处理恢复策略 |
| 展示层 | `LearningViewModel`、`CiXiAppScreen`、Compose 页面组件 | 管理 UI 状态和用户操作，不直接创建基础设施对象 |

关键依赖方向如下：

```text
Compose UI
    ↓
LearningViewModel
    ├── LearningRepository ── Room / CET4 / AI provider
    ├── SettingsRepository ── Preferences DataStore
    └── ReminderController ── ReminderService / system permissions
```

几个刻意保留的兼容项：

- `applicationId` 仍为 `com.moyang.e4`，避免升级被系统识别成全新应用。
- Room 数据库文件仍为 `word-memory.db`，DataStore 名称也保持不变，避免已有学习记录丢失。
- 提醒 Intent action 继续使用原命名空间，保证已注册的系统组件可以平滑升级。

## 目录概览

```text
app/src/main/
├── assets/CET4.json                 # 内置 CET4 词库
├── java/com/moyang/e4/
│   ├── AppContainer.kt              # 依赖装配
│   ├── AppStartup.kt                # 启动初始化
│   ├── data/                         # 学习领域与仓储
│   │   └── local/                    # Room 数据层
│   ├── reminder/                     # 提醒、权限和保活
│   └── ui/                           # ViewModel 与 Compose UI
└── res/                              # Android 资源
```

## 开发环境

- Android Studio（建议使用支持 AGP 9.1 的版本）
- JDK 21
- Android SDK 36，最低支持 Android 7.0（API 24）
- Kotlin 2.2、Jetpack Compose、Room、Preferences DataStore、Coroutines

## 构建与测试

Windows：

```powershell
.\gradlew.bat assembleDebug
.\gradlew.bat testDebugUnitTest
```

macOS / Linux：

```bash
./gradlew assembleDebug
./gradlew testDebugUnitTest
```

Debug APK 输出到 `app/build/outputs/apk/debug/`。

## 首次使用

1. 在“添加”页搜索内置单词，或批量粘贴自己的词表。
2. 在“设置”页配置提醒间隔和每轮题数。
3. 按系统提示授予悬浮窗和通知权限；如需更稳定的后台提醒，可将电池策略设为“不受限制”。
4. 开启提醒，或直接从错词本/模糊词本发起专项复习。

### AI 释义（可选）

在设置页填写：

- Base URL：OpenAI Chat Completions 兼容服务的基础地址；应用会自动补全 `/chat/completions`
- API Key：以 Bearer Token 方式发送
- Model：服务端可用的模型名称

AI 配置保存在应用本地的 Preferences DataStore 中，目前未额外加密。不要在共享设备上填写高权限或长期有效的生产密钥。即使不配置 AI，内置词库、手动释义和带释义的批量导入仍可正常使用。

## 系统权限说明

| 权限/能力 | 用途 |
| --- | --- |
| 网络 | 仅在用户主动生成 AI 释义时访问所配置的接口 |
| 通知 | 展示前台服务状态和下一轮倒计时 |
| 悬浮窗 | 在其他应用上方显示单词小测 |
| 特殊用途前台服务 | 持续运行提醒调度 |
| 忽略电池优化（可选） | 降低部分系统清理后台提醒的概率 |
| 开机广播 | 设备重启或应用升级后恢复已开启的提醒 |

不同 Android 厂商对后台运行有额外限制，实际稳定性仍可能受系统省电和自启动策略影响。

## 数据与隐私

- 单词、轮次和答题记录保存在设备本地 Room 数据库中。
- 设置与提醒运行状态保存在本地 DataStore / SharedPreferences 中。
- 只有在用户主动生成 AI 释义时，目标英文单词和配置的鉴权信息才会发送到所填写的第三方接口。
- 升级同一 `applicationId` 的安装包会沿用现有数据；卸载会移除设备上的应用数据，但系统云备份是否在重装后恢复取决于 Android 的备份设置。

## 命名

“词隙”由“词”与“间隙”组成，也呼应间隔重复（spaced repetition）：不是一次背很久，而是在合适的时间再次遇见一个词。英文工程名使用 `CiXi`。
