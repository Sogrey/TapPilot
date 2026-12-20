# TapPilot 开发状态交接文档（DEV-STATUS）

> 维护约定：每个开发阶段（Dn）收尾或发版后更新本文件，随 docs 一并提交；新对话开场先读本文档。
> 更新日期：2026-12-20 · 分支：dev/main 已推送 origin · 版本：v0.3.2（本地待推）
> 设计文档：`F:\github\sogrey\REA\TapPilot设计文档.md` · 逆向参考：`docs/overlay-reference.md`

---

## 1. 项目定位

自用、零广告、零联网、零时长墙的 Android 自动点击器。悬浮层交互参考同类应用的设计（证据见 docs/overlay-reference.md），核心执行层从零实现。包名 `top.sogrey.tappilot`。

- 一句话：**TapPilot——无广告、无联网、无时长墙的 Android 自动点击器。**
- 技术向：基于 AccessibilityService `dispatchGesture` 与 WindowManager 悬浮窗实现的本地化自动点击工具，支持多点序列、随机偏移防检测与脚本导入导出。

## 2. 状态快照（2026-12-20，v0.3.2）

| 项 | 状态 |
|---|---|
| 当前版本 | **0.3.2（versionCode 5）：真机六问题修复**；上一 tag v0.3.1 |
| 分支 | dev 含 v0.3.2；待合并 main + tag（未推送） |
| v0.3.2 修复 | ① 列表点「启动」只开控制条不自动跑 ② 点位图标运行中 NOT_TOUCHABLE 穿透（空闲可拖/短按进编辑）③ 设置表单统一 Outlined ④ 控制条再紧凑（36dp/42dp/16dp icon）⑤ 添加流程重构（最终版）：选类型→面板关闭+点位图标上屏→拖拽定位→点图标弹参数窗（无类型选择）；参数窗标题「编辑事件 N」 ⑥ 深色模式配色（values-night + drawable-night）⑦ 去掉「保存」按钮，全部修改实时自动落库 ⑧ 弹窗标题动态化（类型选择/参数窗各自标题）|
| v0.3.2 E2E | 装机实测：列表启动不开跑✓；添加→类型选择（标题正确）→表单无坐标字段✓；确定后点位生成+重启仍在（自动落库）✓；运行中 marker NOT_TOUCHABLE✓；拨号盘穿透出 16 位数字✓；单测 16/16 绿 |
| 用户实测遗留 | v0.3.1 三问题已修；v0.3.2 六问题已修+装机验证，待真机复验 |
| 待办摘要 | ① JSON 导入导出 ② 录制回放评估 ③ V3 图色识别 |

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
| E2E | **全流程已跑通（v0.3.0）**：新建脚本→添加事件→保存→启动→拨号盘真实出数字；停止→自动展开→关闭全链路实测；**v0.3.1 失控修复复验（2026-12-20）**：运行中长按展开/展开态点停止/收起态点 icon 停止三次全部通过（证据 .e2e/f1-f3 + TapPilotRunner 状态日志） | 后续发版前重跑关键路径 |
| 视觉验证 | adb screencap + 视觉模型读图（uiautomator dump 拿不到 overlay 窗口，读图 + InputDispatcher 窗口名单交叉验证） | 本次 E2E 建立的方法论 |

## 7. 踩坑清单（按时间序）

1. **overlay tint 失效**（D4-3 已修）：给 overlay View 设背景 tint 的写法在新 API 上静默失效，改用显式 drawable/颜色。改悬浮样式不生效时先怀疑这里。
2. **AGP disallowKotlinSourceSets 警告**（D4-1b）：按官方提示抑制实验性选项警告，不要随手删抑制配置。
3. **adb 多模拟器 offline**：起模拟器前先清 qemu 残留进程并用 `-port` 固定端口，`-s emulator-<port>` 操作。
4. **TapPilotService.instance 竞态**：onUnbind/onDestroy 清 instance 前必须 `instance === this` 判断，防重绑竞态把新实例清掉（已实现，改动服务生命周期时保留此判空模式）。
5. **PowerShell 提交中文**：commit message 用 utf8 文件 + `git commit -F`（用户既有约定，本仓库也适用）。
6. **E2E 点悬浮条坐标必须用 InputDispatcher 实测值**（v0.3.0 E2E）：截图视觉估算的按钮 x 坐标是图标位置，不是窗口实体；悬浮窗真正触达区要用 `dumpsys input` 拿 `touchableRegion`，否则点击全部落空、误判为按钮 bug——本轮"关闭不生效"实为三次坐标打偏，还误触开了启动器设置。
7. **悬浮条按钮过小**（v0.3.0 修复）：HubItem 旧样式单格触达区仅 ~42px，外部点击极易落空。已改 56dp 高度/48dp 宽度/ICON 22dp（触达区 148px），并给「关闭」加 Toast 反馈。改悬浮 UI 尺寸时保持不小于当前值。
8. **拨号盘作为 E2E 靶子的副作用**：无限循环点击数字键会误触 "Send a message" 跳进短信；测试时选拨号盘要在跳转前完成断言，或优先用无副作用的靶子。
9. **uiautomator dump 不能反映 overlay**（悬浮条/弹窗不往 dump 里写）：overlay 层验证一律用 screencap + 视觉模型，加 dumpsys input 交叉验证窗口 frame。
10. **PowerShell 重定向会破坏 PNG**：`adb shell screencap -p > x.png` 拿到的文件头部是 FF FE（
 转换所致）无法解码；必须 `shell screencap -p /sdcard/x.png` + `adb pull`。
11. **对话框 KEYCODE_BACK 第一次只收键盘**：输入法弹出时一次 BACK 先 IME 后对话框，自动化断言要点两次，或改点对话框内部按钮。
12. **TextInputLayout 程序化创建不出 Outlined 款式**：默认样式参数是 Filled，`setBoxBackgroundMode(BOX_BACKGROUND_OUTLINE)` 无效（material 1.10.0）；必须 inflate XML（item_form_outlined_field.xml），常量名是 `BOX_BACKGROUND_OUTLINE`。
13. **收起态子视图吞点击**（v0.3.1 根因1，「点停止无效」）：installTouch 曾给「根+全部直接子项」挂触摸监听，但收起态 icon/label 不可点击且几乎占满整格，v.isClickable=false 导致 performClick 被吞。修复：只给 isClickable 子项挂监听，不可点击子项事件自然回落 root。悬浮层触摸分发改动时警惕「监听者吞事件链」。
14. **selfHitGuard 拦截区为空 rect**（v0.3.1 根因2）：wm.addView 后立即 getLocationOnScreen 拿到的是（布局未完成）空 bounds，护栏从未拦到过任何手势。修复：view.post { applyRunningLock() }；拖动后也要 view.post { updateRailBounds() } 同步。改护栏/命中检测时，凡依赖视图坐标的一律 post 后取。
15. **脚本注入手势与用户触摸流互斥**（v0.3.1 根因3）：运行中用户按住控制条 900ms，若与 dispatchGesture 注入（~800ms 周期）重叠，系统会 CANCEL 其一——实测运行中长按展开必失败、点停止间歇失效。修复：控制条 ACTION_DOWN 置 GesturePlayer.userTouching=true，脚本每手势前 awaitUserRelease()（上限 15s 防泄漏死等）。「控制条操作永远优先」的设计口径由此落地。诊断入口：TapPilotRunner tag 的 notifyState 日志可区分「点了没进 handler」与「状态机未迁移」。
16. **getColor(android.R.attr.xxx) 崩溃**（v0.3.2）：Context.getColor 不支持 attr 资源 ID（Resources$NotFoundException #0x1010038），overlay 上下文里尤其高发。修复：颜色全部资源化（values/values-night 的 colors.xml），代码只 getColor(R.color.xxx)。
17. **setRunMode 条件写反**（v0.3.2）：「期望可触摸 == 当前可触摸」应为「期望可触摸 == !（含 NOT_TOUCHABLE）」，写反后运行中根本没加 NOT_TOUCHABLE，点位穿透静默失效。改窗口 flag 的幂等判断时逐字对条件。
18. **模拟器重装/force-stop 后无障碍服务被清**（v0.3.2 E2E）：每次 install -r + force-stop 后 enabled_accessibility_services 变 null，需重新 settings put + accessibility_enabled 1；且服务崩溃过一次后系统会禁用服务，重装修复后需重设。E2E 脚本开头固定补这条。**force-stop 会清掉该设置**（实测：写后 force-stop → 值变 null），所以补设置后不要 force-stop，直接 am start。
19. **弹窗标题要与内容一致**（v0.3.2 用户反馈）：类型选择界面顶着「流程列表」标题。修复：FlowPanel setPanelTitle 随视图切换（类型选择/列表/编辑各自标题）；审计过其余弹窗（设置面板/编辑表单/删除确认）标题均准确。
20. **类型选择面板空白**（v0.3.2 用户反馈根因）：dismiss() 未复位 typePicker——面板关闭重建后 addTypePicker 见其非空直接早退，但旧 picker 已脱离层级，新面板拿不到选择器，showTypePicker 只改旧视图 → 新面板空白。复现路径：开过面板（类型选择或列表）→ 关闭 → 再点【添加】。修复：dismiss() 复位 typePicker + addTypePicker 检测 parent 强制重建。教训：程序化添加的子视图随宿主重建时必须有复位路径。

## 8. 下一步路线图（按优先级）

1. **JSON 导入导出**（设计 3.7 的 ScriptExporter，含 screenWidth/Height 跨分辨率换算）
2. **录入放回 V2 评估**：手势录制回放（设计 V2）视 v0.3.0 实用反馈决定优先级
3. V3 图色识别定位：MediaProjection 截屏 + 区域像素匹配
4. 冷启动/内存指标核验（DoD 最后两项）
5. 真机（非模拟器）抽样验证：厂商 ROM 无障碍权限回收行为、悬浮窗遮挡表现

## 9. 发版史

| 版本 | 日期 | 备注 |
|---|---|---|
| v0.2.0 | 2026-12-19 | D0-D2：基线 + Room 数据层 + 首页/编辑页 |
| v0.3.0 | 2026-12-20 | D3+D4：悬浮层全家桶 + 9 事件类型 + DB v2 + E2E 修复（触达区放大/关闭 Toast） |
| v0.3.1 | 2026-12-20 | 用户实测三问题：EventForm Outlined 重做；运行中失控三重修复（#13 子视图吞点击/#14 guard 空区/#15 注入冲突让路）；控制条 40dp 史窄 + 紧凑化（46dp 触达/2dp 边距） |
| v0.3.2 | 2026-12-20 | 真机六问题：启动不自动跑/点位穿透/设置表单统一/控制条再紧凑/添加流程重构（类型→拖拽→参数）/深色模式；去保存按钮改实时自动落库；弹窗标题动态化（#16-#19） |

> AI生成
