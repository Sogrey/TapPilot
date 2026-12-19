# D3 悬浮层逆向参考（REA Evidence 摘要）

> 来源：com.zidongdianji.autoclicker 4.7.0（SHA-256 aafc6470…）
> 方法：REA 7.2.0 inspect-android-class/method（jadx 通道）+ apktool 解码资源
> 结论等级：布局/资源/字段结构 = 原物证据；方法体 = 渠道阉割（nop 填充），不可抄只能参考设计

## 1. 逆向结论：悬浮层实现全部被阉割

- `GetPointView.onDraw` / `onTouchEvent` → `return-void`/`return false` + nop 填充
- `AutoClickService`（165 方法）77 个空壳；`view/a`、`view/c`（悬浮窗管理器）方法体同样为 nop
- 自有代码已无任何 `WindowManager;->addView` 调用点（仅 material/androidx 系统库有）
- **该包的悬浮交互无代码可搬运**，TapPilot 全部自行实现（与设计文档 1.1 结论一致）

## 2. 可参考的设计结构（资源层，原物证据）

### 2.1 控制条 view_control_view.xml
- 根：横向 LinearLayout，背景 `bg_control` = **#a0ffffff（60% 白）+ 5dp 圆角**
- 左列（竖排图标，自研 IconTextView=图标+小字）：
  模式标题 / 播放 / 录制 / 新增 / 删除 / 循环(勾选) / 显示 / 流程列表 / 设置(定时) / 切换模式 / 保存 / 关闭 / 展开
- 右侧：可展开的记录面板（列表 + `长按移动可以拖拽上下` 提示）
- TapPilot 裁剪：▶/⏸ · ⏹ · ✕（收起）四个动作足够 V1

### 2.2 选点层 view_get_point.xml
```
FrameLayout (match_parent, 全屏透明)
 ├─ GetPointView (match_parent)
 │    app:gpv_background_color = #00000000（透明）
 │    app:gpv_handle_color     = @color/transparent2（半透明柄）
 │    app:gpv_handle_size      = 15dp（触控柄尺寸）
 │    app:gpv_handle_width     = 3dp（线宽）
 │    app:gpv_size             = 50dp（准星整体尺寸）
 ├─ iv_close   (icon_crop_close)   左上角 ✕
 └─ iv_complete(icon_crop_choose)   左上角 ✓ 确认
```

### 2.3 GetPointView 字段清单（防遮挡设计的关键证据）
- 3 个 Paint + PointF 中心 + Matrix（放大镜）+ Rect + SavedState（旋转恢复）
- **`getPoint()` 与 `getDataCenterX/Y()` 分离**：准星画在窗口中心，手指拖的是外围柄
  —— 防手指遮挡精确点位的经典做法，TapPilot 选点层直接采用
- `TouchAreaEnum`：区分中心拖动 / 边缘缩放的命中测试
- 配套管理器 `view/c`：WindowManager + LayoutParams + OrientationEventListener + Handler

### 2.4 规格取值
| 项 | 值 |
|---|---|
| 主色 | #2c81ff |
| 面板底 | #a0ffffff，圆角 5dp |
| 分隔线 | #d0d0d0 |
| 准星 | 50dp，柄 15dp，线宽 3dp |
| TapPilot 取代方案 | 沿用本项目橄榄绿 #5B6B4A 体系，仅借用结构与尺寸比例 |

## 3. 对 TapPilot D3 的直接采纳项
1. 球→条→球 的形态切换（原应用的 展开/收起 语义）
2. 选点层 = 全屏透明 overlay + 中心准星 + 下侧拖柄 + ✓/✕
3. 控制条竖排、半透明白底圆角
4. 悬浮窗管理器单类持有 WindowManager/LayoutParams/Handler/Views（对应 view/c 结构）
5. 因果说明：原应用要求 SYSTEM_ALERT_WINDOW；TapPilot 同样走 TYPE_APPLICATION_OVERLAY
   （备选 TYPE_ACCESSIBILITY_OVERLAY 免授权，留待实测对比）

## 4. Evidence 溯源
- 类清单：`rea inspect-android-class ... view.GetPointView`（ev_5883c8b9…）
- 方法体：`rea inspect-android-method ... onTouchEvent`（return false，nop 填充）
- 资源：apktool 解码 `res/layout/view_control_view.xml`、`view_get_point.xml`、`drawable/bg_control.xml`
- 空壳统计：AutoClickService 165 方法 77 空（前轮 ev_f1ad4961…）

> AI生成
