# TapPilot 开发状态交接文档（DEV-STATUS）

> 维护约定：每个开发阶段（Dn）收尾或发版后更新本文件，随 docs 一并提交；新对话开场先读本文档。
> 更新日期：2026-12-20 · 分支：dev（78870d9）· 待发版本：v0.3.0
> 设计文档：`F:\github\sogrey\REA\TapPilot设计文档.md` · 逆向参考：`docs/overlay-reference.md`

---

## 1. 项目定位

自用、零广告、零联网、零时长墙的 Android 自动点击器。复刻自"万能自动点击器连点器 4.7.0"（该包广告与核心执行层均被渠道阉割，属从零实现）。包名 `top.sogrey.tappilot`。

- 一句话：**TapPilot——无广告、无联网、无时长墙的 Android 自动点击器。**
- 技术向：基于 AccessibilityService `dispatchGesture` 与 WindowManager 悬浮窗实现的本地化自动点击工具，支持多点序列、随机偏移防检测与脚本导入导出。

## 2. 状态快照（2026-12-20）

| 项 | 状态 |
|---|---|
| 当前版本 | 0.3.0（versionCode 3）——**bump 已写入 build.gradle.kts，尚未提交、尚未发版**；仓库最新 tag 仍为 v0.2.0 |
| 分支 | dev 领先 main 11 提交（D3-1…D4-5）；main 停在 v0.2.0 合并点（8db6e32） |
| 构建产物 | app-debug.apk 6.96 MB（2026-12-20 01:57 本地构建成功） |
| 开发进度 | D0/D1/D2 **完成并已发 v0.2.0**；D3/D4 **代码完成待发布**；D4 剩余（导入导出/E2E 全量验收）未做 |
| 测试 | JVM 5 测试类（含状态机/抖动/手势数学/ActionType）+ androidTest（ScriptDaoTest 6/6 过 + 模板例） |
| 待办摘要 | ① v0.3.0 提交发版 ② JSON 导入导出 ③ E2E 全量验收 ④ 权限清单核验（见 §8） |

## 3. 目录与模块地图

```
app/src/main/java/top/sogrey/tappilot/
├─ MainActivity / FirstFragment / SecondFragment   # 首页列表 / 脚本编辑（Navigation 单 Activity）
├─ service/
│  ├─ TapPilotService.kt   # 无障碍服务；static instance 模式（onBind 是 final，客户端走 instance 访问）
│  ├─ GesturePlayer.kt     # 手势执行（tap/swipe/multi-finger/area/back/home，抖动注入）
│  ├─ ScriptRunner.kt      # 脚本循环调度（协程，回调驱动等手势完成）
│  └─ RunStateMachine.kt   # IDLE/RUNNING/PAUSED/STOPPED 纯 Kotlin 状态机（可 JVM 单测）
├─ overlay/                 # 悬浮层全家桶（全部 WindowManager 传统 View，勿改 Compose）
│  ├─ FloatHubController     # 贴边窄条（D3-2/D4-2：单列 8 格，长按收起态展开）
│  ├─ FlowPanelController    # 悬浮流程面板（事件列表/添加/编辑/删除）
│  ├─ MarkerLayerController  # 事件位置标记层（序号靶标可拖动改坐标）
│  ├─ PointPickerController  # 十字准星选点（准星与触点分离防遮挡，参考原包 GetPointView）
│  └─ SettingsPanelController# 悬浮设置面板（D4-5：改参数即时生效，「保存」统一落库）
├─ data/                    # Room：ScriptEntity/PointEntity（DB v2）+ DAO + Repository + TapScript 领域模型
├─ ui/                      # EventEditDialog / EventForm / EventListAdapter / ScriptListAdapter
└─ permissions/             # 无障碍+悬浮窗权限引导
```

**模块接入规范**：新悬浮层一律放 `overlay/` 并仿照现有 Controller（private constructor + WindowManager 生命周期管理）；新事件类型改 `ActionType` 枚举（TEXT 列零迁移，未知值回退 CLICK）。

## 4. 关键实现口径（与设计文档的偏差记录）

| 设计文档原案 | 实际实现 | 原因 |
|---|---|---|
| UI 用 Compose | **View 体系 + ViewBinding + Navigation** | 悬浮窗层 Compose 兼容性差（设计文档自己预留了此口子） |
| 事件 5 种（点击/双击/长按/滑动/延时） | **9 种**：+多指点击/区域点击/返回/桌面（D4-1 用户规格） | 对齐同类项目动作库 |
| 悬浮窗交互按 3.3 节（球+控制条+准星） | 实现为贴边单列窄条 + 流程/设置/标记三个子面板（D3-2/D4 用户规格） | 用户逐步定规格，比原案更接近原包侧边栏形态 |
| ScriptExporter JSON 导出导入 | **未实现** | D4 被"用户规格"的面板系列占据，挪到收尾阶段 |

不偏差项：minSdk 26 / targetSdk 37 / `canRetrieveWindowContent=false` 不读屏 / 无网络权限 / Room 数据模型与设计 4.1 一致（仅扩列）。

## 5. 环境与工作流

- 构建链：本机 JAVA_HOME=Android Studio JBR 25，`gradlew.bat assembleDebug`；SDK 在 E:\AndroidSdk（build-tools 36.0.0）
- A 线闭环：改码 → assembleDebug → emulator（AVD Medium_Phone_API_36.1， adb 常见坑：多模拟器残留会 offline，先 `Get-Process emulator*,qemu* | Stop-Process` 再 `-port 5562` 起独立端口）→ `adb -s emulator-5562 ...`
- 静默开无障碍（E2E 用）：`adb shell settings put secure enabled_accessibility_services top.sogrey.tappilot/top.sogrey.tappilot.service.TapPilotService`
- 版本策略：dev 攒批验证 → 验证通过后 bump 版本 → main 合并发 tag；**发版/推送前须用户确认**（用户长期约定）

## 6. 测试基线

| 层 | 内容 | 状态 |
|---|---|---|
| JVM 单测 | RunStateMachineTest（迁移合法性）、JitterTest（抖动分布）、GestureMathTest（区域随机取点等）、ActionTypeTest（9 类型/未知回退）、模板例 | 随 D2/D3/D4 建立 |
| androidTest | ScriptDaoTest（Room CRUD/级联，6/6 通过）、模板例 | D2 建立 |
| E2E | D0/D1 验证过"服务手势循环点击"最小闭环；**全流程 E2E（选点→保存→启动→计算器出数字）未跑** | 收尾必做 |

## 7. 踩坑清单（按时间序）

1. **overlay tint 失效**（D4-3 已修）：给 overlay View 设背景 tint 的写法在新 API 上静默失效，改用显式 drawable/颜色。改悬浮样式不生效时先怀疑这里。
2. **AGP disallowKotlinSourceSets 警告**（D4-1b）：按官方提示抑制实验性选项警告，不要随手删抑制配置。
3. **adb 多模拟器 offline**：起模拟器前先清 qemu 残留进程并用 `-port` 固定端口，`-s emulator-<port>` 操作。
4. **TapPilotService.instance 竞态**：onUnbind/onDestroy 清 instance 前必须 `instance === this` 判断，防重绑竞态把新实例清掉（已实现，改动服务生命周期时保留此判空模式）。
5. **PowerShell 提交中文**：commit message 用 utf8 文件 + `git commit -F`（用户既有约定，本仓库也适用）。

## 8. 下一步路线图（按优先级）

1. **v0.3.0 发布收尾**：工作区已有 version bump，待：① 全流程 E2E（含暂停/继续/停止）跑通 ② `aapt dump permissions` 核验权限清单仅 3 项 ③ dev → main 合并 + tag v0.3.0（推送前问用户）
2. **JSON 导入导出**（设计 3.7 的 ScriptExporter，含 screenWidth/Height 跨分辨率换算）
3. **录入放回 V2 评估**：手势录制回放（设计 V2）视 v0.3.0 实用反馈决定优先级
4. V3 图色识别定位：MediaProjection 截屏 + 区域像素匹配
5. 冷启动/内存指标核验（DoD 最后两项）

## 9. 发版史

| 版本 | 日期 | 备注 |
|---|---|---|
| v0.2.0 | dev 停留在 1069d80 | D0-D2：基线 + Room 数据层 + 首页/编辑页（已 tag） |
| v0.3.0 | 未发 | D3+D4：悬浮层全家桶 + 9 事件类型 + DB v2（bump 已就位，见 §2） |

> AI生成
