# HyperOS 3 侧边栏与边缘返回手势：实现地图

> 证据来源：小米 14（houji）官方全量包 `OS3.0.307.0.WNCCNXM`（Android 16）。
> 拆包路径：`payload.bin` → `product.img` / `system.img` / `system_ext.img`（均为 erofs）
> → 反编译 `MiuiHome.apk`、`MIUISecurityCenter.apk`、`MiuiSystemUI.apk`、`services.jar`。
>
> 小米没有公开这部分源码。以下是**反编译 + 交叉验证**得到的等价结论，不是原始代码。

## 1. 一句话结论

侧边栏、返回手势、小窗避让是**三个进程里的三套东西**，靠一个 Settings 项串起来：

| 能力 | 所在 | 关键类 |
|---|---|---|
| 侧边栏把手与面板 | `com.miui.securitycenter` | `com.miui.dock.sidebar.*`、`com.miui.gamebooster.service.DockWindowManagerService` |
| 边缘返回手势 | `com.miui.home`（桌面） | `com.miui.home.recents.GestureStubView` / `NavStubView` |
| 小窗避让侧边栏 | `com.android.systemui` | `com.android.wm.shell.multitasking.miuifreeform.MiuiFreeformModeAvoidAlgorithm` |

**边缘返回手势不在 SystemUI，也不是 gesture monitor，而是桌面进程里一个贴边的普通窗口。**
这解释了为什么 `systemGestureExclusionRects` 对它无效——排除区是给 InputDispatcher 的 gesture
monitor 用的，对一个 View 窗口没有任何作用。

## 2. 侧边栏怎么呼出

### 2.1 把手是一个系统级窗口

`DockWindowManager`（混淆后为 `A4/q`，日志 TAG 仍是 `DockWindowManager`）里构造把手窗口参数。
注意它是 `copyFrom(TEMPLATE)` 出来的——**真正决定行为的那批字段都在模板里**，业务代码只改了
五个性情字段；只看 `f0()` 会漏掉一半。

```java
// f0()：业务部分
lp.copyFrom(TEMPLATE);                          // ← 关键全在这里
lp.type = 2026;                                 // TYPE_NAVIGATION_BAR_PANEL → 层 29
lp.gravity = (isLeft ? LEFT : RIGHT) | TOP;
lp.x = 0;                                       // 贴死屏幕边缘，不留缝
lp.y = o0();                                    // 纵向位置
lp.width  = R.dimen.sidebar_width_vertical;     // 32dp
lp.height = R.dimen.sidebar_height_vertical;    // 112dp
lp.windowAnimations = R.style.gamebox_anim_view_left / _right;
if (this.f141A) { N0.d(lp); }                   // miuiFlags |= 32
```

```java
// y0()：模板
lp.format = -3;                                 // TRANSLUCENT
lp.flags  = 328488;                             // 见下表
lp.width  = -2; lp.height = -2;                 // WRAP_CONTENT（业务里会覆盖）
lp.layoutInDisplayCutoutMode = 3;               // ALWAYS
H.a(lp);                                        // setTrustedOverlay()
M1.H(lp);                                       // extraFlags = 1792
```

`328488` 拆开是：

| 位 | 值 | 含义 |
|---|---|---|
| `FLAG_NOT_FOCUSABLE` | 8 | 不抢焦点 |
| `FLAG_NOT_TOUCH_MODAL` | 32 | 窗外触摸照常下发 |
| `FLAG_LAYOUT_IN_SCREEN` | 256 | 坐标从屏幕左上算 |
| `FLAG_LAYOUT_NO_LIMITS` | 512 | 允许超出屏幕 |
| `FLAG_LAYOUT_INSET_DECOR` | 65536 | — |
| `FLAG_WATCH_OUTSIDE_TOUCH` | 262144 | 窗外按下也能收到 `ACTION_OUTSIDE` |

三个私有位（`android.jar` 里没有，只能反射）：

| 字段 | 值 | 出处 | 作用 |
|---|---|---|---|
| `miuiFlags` | `\|= 32` | `MIUI_FLAG_PENETRATE_WINDOW` | **唯一进输入派发的私有位**：WMS 里只有 `WindowState#getInputMiuiFlags()` 读它，值直接塞进 `InputWindowInfo` |
| `extraFlags` | `= 1792` | `M1.H()`，语义未公开 | 原样照抄 |
| `privateFlags` | `\|= 536870912` | `PRIVATE_FLAG_TRUSTED_OVERLAY`，由 `setTrustedOverlay()` 设置 | 不被当作"不可信 overlay"降权 |

`miuiFlags` 与 `MIUI_FLAG_DISABLE_AUTO_PENETRATE`(64)、`MIUI_FLAG_DISABLE_SUBSCREEN_DOUBLE_TAP`(256)、
`MIUI_FLAG_PREVENT_SPLIT`(128) 同族，常量定义在 `framework.jar` 的
`WindowManager$LayoutParams` 里。命名说明 MIUI 有一套**自己的「边缘触摸要不要让给系统手势」**
判定，与 AOSP 的 `systemGestureExclusionRects` 无关——这也解释了 3.5.8–3.5.10 为什么全废。

面板本身是另一个窗口：

```java
layoutParams.type = 2003;    // TYPE_SYSTEM_ALERT
layoutParams.flags = 824;    // NOT_FOCUSABLE|NOT_TOUCH_MODAL|LAYOUT_IN_SCREEN|LAYOUT_NO_LIMITS|NOT_TOUCHABLE
```

### 2.2 位置通过 Settings 广播给全系统

```java
// DockWindowManager#z1(int)
JSONObject o = new JSONObject();
o.put("l", rect.left); o.put("t", rect.top);
o.put("r", rect.right); o.put("b", rect.bottom);
JSONArray arr = new JSONArray().put(o);
Settings.Secure.putString(cr, "sidebar_bounds", arr.toString());
context.sendBroadcast(new Intent("INTENT_SIDEBAR_LOCATION_CHANGED"));

// DockWindowManager#Q()
Settings.Secure.putString(cr, "sidebar_bounds", "");   // 收起时清空
```

`sidebar_bounds` 是**整个系统里侧边栏位置的唯一权威来源**。SystemUI 的
`MiuiFreeformModeSettingsObserver.SETTINGS_SIDEBAR_BOUNDS` 观察它，小窗定位时调
`MiuiFreeformModeAvoidAlgorithm.adjustBoundsForSidebarIfNeed(rect, movableBounds)`
自动躲开——这就是为什么原生小窗永远不会压在侧边栏上。

> 对我们的意义：自由小窗是自己实现的，**没有**这套避让。如果以后要做得像原生，
> 读这个 key 即可，不需要跟侧边栏进程做任何 IPC。

## 3. 边缘返回手势：真正抢触点的是谁

### 3.1 窗口形态

`BaseRecentsImpl#initGestureStub()` 在桌面进程创建**左右各一个** `GestureStubView`：

```java
new WindowManager.LayoutParams(
    mGestureStubSize,          // 40 / 62 / 70 / 82 px，按机型与刘海算
    MATCH_PARENT,
    2027,                      // TYPE_MAGNIFICATION_OVERLAY
    296,                       // NOT_FOCUSABLE|NOT_TOUCH_MODAL|LAYOUT_IN_SCREEN
    PixelFormat.TRANSLUCENT
);
gravity = LEFT | TOP 或 RIGHT | TOP;
setTitle("GestureStubLeft" / "GestureStubRight");
```

### 3.2 它靠 touchableRegion 挖洞，不是靠整窗可触摸

```java
// GestureStubView#updateTouchRegion(InternalInsetsInfoCompat)
info.setTouchableInsets(3);                    // TOUCHABLE_INSETS_REGION
int i   = mScreenHeight - 25dp;                // 底部留 25dp 给导航条
int max = i - (int)(mScreenHeight * 0.6f);     // 触摸高度 = 屏高 60%
region.set(getLeft(), max, getLeft() + getWidth(), i);
info.setTouchableRegion(region);
```

窗口是全屏高，但**只有屏幕下部 60% 的那条边可触摸**，其余部分对这些事件完全透明。
所以侧边条放在屏幕上半部时本来就不冲突，放在下半部才会被抢——这正好对应"有时候先返回"。

### 3.3 唯一的内置让路接口

```java
// GestureStubView#shouldRedirectEvent
mShouldRedirectMotionEvent = mDisableTouchBySwipeStatusBar
        || !mTouchable
        || mSystemGestureExclusionListener.isWithinExclusionRegion(event);
```

`SystemGestureExclusionListener` 通过反射调
`WindowManagerService.registerSystemGestureExclusionListener(listener, displayId)` 注册，
在回调里缓存 `DisplayContent` 算出的全局排除区。**桌面确实会读排除区**——但只有在
DOWN 落到它自己窗口上之后才读，那时已经晚了：它已经把事件拿走了。

## 4. 决定性的一张表：窗口层级

从 `services.jar` 里的 `com.android.server.policy.WindowManagerPolicy#getWindowLayerFromTypeLw`
原样取出（MIUI 未改动这张表的结构）：

| type | 常量 | layer |
|---|---|---|
| 2026 | `TYPE_NAVIGATION_BAR_PANEL` | **29** |
| 2027 | `TYPE_MAGNIFICATION_OVERLAY`（返回手势条） | 28 |
| 2024 | `TYPE_NAVIGATION_BAR` | 25 |
| 2003 | `TYPE_SYSTEM_ALERT`（原生面板） | 12（有内部权限）/ 9 |
| 2038 | `TYPE_APPLICATION_OVERLAY`（普通悬浮窗） | 11 |

WMS 派发触摸是**自顶向下取第一个 touchableRegion 命中的窗口**。

- 原生侧边栏把手在 **29**，比手势条高一层 → DOWN 永远先给它
- 我们的把手在 **11**，比手势条低十七层 → DOWN 永远先给手势条

**原生并没有"屏蔽返回区"，它只是比手势条高一层。** 这是整件事的答案。

## 5. 由此得出的修复

两件事同时做，互不依赖。

### 5.1 层级：把手窗口换成原生同款

把手窗口类型从 `TYPE_APPLICATION_OVERLAY`(2038) 改为 `TYPE_NAVIGATION_BAR_PANEL`(2026)，
再把 §2.1 里那三个私有位补齐（`miuiFlags |= 32`、`extraFlags = 1792`、`setTrustedOverlay()`）：

```kotlin
const val SIDEBAR_HANDLE_TYPE = 2026   // SDK 里 @hide，写值
HyperOsPrivateFlags.alignHandle(lp)    // 反射补三位，失败不影响窗口本身
```

| 项 | 改前 | 改后 |
|---|---|---|
| 层号 | 11 | 29 |
| 与手势条关系 | 被压住 | 压住手势条 |
| `miuiFlags` | 0 | `32`（`PENETRATE_WINDOW`） |
| 需要权限 | 无 | `INTERNAL_SYSTEM_WINDOW`（system uid 自带） |
| 手势排除区 | 需要申请且无效 | 完全不需要 |
| 抢流 / monitor | 3.5.10 试过，有代价 | 不需要 |

面板**不提层**：面板是全屏尺寸，层 29 会盖住状态栏和通知栏；展开后的点击发生在列表
内部、离边缘已超过手势条宽度，没必要付这个视觉代价。

### 5.2 位置：把手整窗放到手势区之上

这条是确定性方案，不看层级也不看私有位。手势条的可触摸矩形是

```
top    = 0.4 × 屏高 − 25dp      // mGestureTouchHeight = 屏高 × 0.6
bottom = 屏高 − 25dp
```

所以**只有屏高 40% 以下那条边归返回手势**。把手默认位置从 0.5（正躺在这个区间里）
上移到 0.28，让出厂位置就不与返回手势重叠。3.5.13 起位置不再被这一段夹住——
层号已经保证按下归把手，用户拖到哪就停在哪；只有窗口类型被系统降级（拿不到层 29）时
才退回下面的夹取算法：

```kotlin
val gestureTop  = screenHeight * 0.4f - density * 25f
val maxFraction = ((gestureTop - handleHeight) / (screenHeight - handleHeight)).coerceIn(0f, 1f)
```

2670px 高的屏上，窗口底约 879px、手势区顶 993px，余量 114px。把手调长时上限会自己收缩。

横向：原生把 `x` 写死为 0，因为我们没有"贴边距离"这个设置。我们的设置里它是可调的，
内缩后屏幕最边缘那几十像素会重新归手势条（1200px 宽的屏上 62px、1440px 上 82px），
从缝里按下就是返回——这是设置的本意，不是缺陷。贴边距离为 0 时与原生完全一致；
不为 0 时把手靠层 29 + `miuiFlags |= 32` 赢下自己矩形内的按下，与是否贴边无关。

## 6. 自己复核的方法

```bash
# 1. 取包（官方 OTA 全量包，约 6.4GB）
curl -O https://ultimateota.d.miui.com/OS3.0.307.0.WNCCNXM/houji-ota_full-OS3.0.307.0.WNCCNXM-user-16.0-8f4e9f2429.zip

# 2. 解 payload（payload header 的 version / manifest_size 是**大端**）
pip install payload_dumper
unzip -o rom.zip payload.bin
payload_dumper --partitions system,system_ext,product --out images payload.bin

# 3. 提 erofs（容器里没有 loop device，别用 mount）
fsck.erofs --extract=out/product --overwrite product.img

# 4. 反编译
jadx -d decomp/home -j 12 --no-res out/product/priv-app/MiuiHome/MiuiHome.apk
jadx -d decomp/sc   -j 12 --no-res out/product/priv-app/MIUISecurityCenter/MIUISecurityCenter.apk
jadx -d decomp/svc  --single-class com.android.server.policy.WindowManagerPolicy \
     --no-res out/system/system/framework/services.jar

# 5. 关键字符串
grep -rn "GestureStub\|sidebar_bounds\|TYPE_NAVIGATION_BAR_PANEL" decomp/
```

## 7. 已知边界

- **面板（层 12/11）在屏幕下半部边缘 62px 内仍会被返回手势抢**。原生同样如此，它靠
  列表内边距躲开；我们的列表第一列若贴着边缘，点击可能变成返回。要彻底解决只能把面板
  也提到层 29，代价是全屏窗口会盖住状态栏。
- **把手被限制在手势区之上**（§5.2）。这是设计取舍：让把手留在下半部，就只能依赖层号，
  而层号是系统实现细节，随时可能变。代价是"从屏幕下半部的边缘直接拉出"不再可用——
  那里只能返回。想在低处呼出请用扇形。
- 把手提到层 29 后，理论上会被 `DisplayPolicy` 当作导航栏附属窗口对待（导航栏 inset、
  颜色计算）。实测未见异常；若出现这类问题，先确认是不是本模块引起，再考虑退回
  `TYPE_VOLUME_OVERLAY`(2010) 等次高档位。
- 返回手势的判定阈值在 `GesturesBackTouchProcessor` 里，与阈值、速度、方向都相关；
  把手只决定"起点归谁"，不改变判定阈值本身。
- 层号是 **HyperOS 3（Android 16）** 实测值。跨大版本若无变化表仍有效，若小米改了
  `getWindowLayerFromTypeLw`，需按 §6 的方法重新取值。手势区的 0.4 / 25dp 同理，
  出自 `GestureStubView#updateGestureTouchHeight()` 与 `#updateTouchRegion()`。
- 三个私有位靠反射写。`miuiFlags` / `extraFlags` 在 `android.jar` 里不存在，
  `setTrustedOverlay()` 是 `@SystemApi`；system_server 进程内不受 hidden API 限制，
  但仍用 try/catch 逐项兜住，任何一位拿不到只影响压制效果，不影响窗口本身。
