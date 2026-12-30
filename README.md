<p align="center">
  <img src="docs/assets/icon.png" width="112" alt="HyperSide" />
</p>

<h1 align="center">HyperSide</h1>

<p align="center">按住屏幕边缘的细条往内一拖，拉出一列应用，松手即以小窗打开。</p>

<p align="center">
  <a href="https://github.com/fdmdf/HyperSide/releases"><img src="https://img.shields.io/github/v/release/fdmdf/HyperSide?label=release" alt="Release" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/fdmdf/HyperSide" alt="License" /></a>
  <a href="https://github.com/fdmdf/HyperSide/stargazers"><img src="https://img.shields.io/github/stars/fdmdf/HyperSide" alt="Stars" /></a>
  <img src="https://img.shields.io/badge/Android-16%2B-3DDC84?logo=android" alt="Android 16+" />
  <img src="https://img.shields.io/badge/libxposed-API%20102-4285F4" alt="libxposed API 102" />
  <img src="https://img.shields.io/badge/ROM-HyperOS%203-FF6900" alt="HyperOS 3" />
</p>

> HyperSide 是一个 LSPosed 模块，为澎湃 OS 补上两条**边缘呼出**通道：屏幕左右边缘常驻一条细把手，按住往内拖即拉出一列竖排应用；底角斜滑则展开扇形菜单。两种呼出共用同一份应用列表和同一条小窗启动通道，全程不打断当前应用。

它不改系统窗口管理，不依赖厂商私有 Binder，只做两件事：在 `system_server` 里接管一次边缘触摸，然后用 HyperOS 自己的 `WINDOWING_MODE_FREEFORM` 把目标应用拉起成小窗。

---

## 特性

### 侧边条

- **一条真的能按住的把手**：3dp 细条，触摸区 32dp 宽、长度默认 100dp 可调。窗口类型是原生同款 `TYPE_NAVIGATION_BAR_PANEL`（层 29），比桌面进程里那条边缘返回手势条（层 28）高一层，并补齐了原生才有、普通悬浮窗没有的 `miuiFlags |= 32` 与 `setTrustedOverlay()`。从把手上按下不会被返回手势抢走，把手上方、下方、内侧一像素之外返回完全正常。
- **呼出判定与原生一致**：内拖**累计位移**超过「拉出判定线」（默认 33dp，可调 20–60dp）就切到面板态，往回推过线立刻切回把手态——不用抬手，MOVE 里就翻转。抬手复用同一条线决定最终态，速度只影响末端的微动，不参与开关。跟手过程是原生的位置映射，没有"过半才留下"这种额外规则。
- **挪位置**：长按把手（默认 420ms，180–900ms 可调）进入拖动，纵向随意调高度，松手即记住，存在 `system_server` 本地，重启保持。左右两侧各存一份，互不覆盖。
- **单边时可以拖到另一侧**：只开左侧或只开右侧时，拖动中可以横向移动把手；越过屏幕中线给一次轻触感，松手用 260ms 过冲曲线飞向对侧并记住。开着两侧时横向拖动禁用，两侧各自归位。
- **拉出后怎么用**：手指上下移动决定高亮哪一行（1:1 跟手，手势期间列表一格都不滚）；压在某一项上松手就打开；落在空白处或列表还没展开完就抬手，列表留在屏上等点击，只有点外面才收起，不设定时消失。打开「松手后点选」则完全改为点选模式。
- **列表装得下整机应用**：置顶项排最前（最多 30 个，可拖拽排序），其余按近 30 天使用频率补齐（整机可启动应用都会进列表，不按条数截断）。频率取系统前台时长，同时模块自己记一份「点开过几次」——部分 ROM 上系统统计对 `system_server` 返回空表且不报错，只靠它会静默退化成按名称。
- **搜索**：拉出后第一行是搜索框，支持拼音首字母、全拼、英文名三路匹配；进入搜索后右侧常驻 A–Z 轨道，可直接点按或按住滑动按首字母筛选（键盘弹出与否都可用）。

### 扇形

- 底角斜滑展开，沿用方块式扇形布局，进场/选格/退场各有动画。用 AOSP `InputManager.monitorGestureInput` 建手势监视器，判定为角区斜推后 `pilferPointers()` 抢过这条指针流，系统手势不会再触发。
- 触发范围（24–160dp）、命中半径（40–140dp）、图标直径（32–56dp）、背景遮罩（0–100%）都可调。
- 末尾三点格进入「更多」面板，列出本机全部应用，模块自绘、可滚动，不用先把应用固定进扇形。

### 小窗

- `WINDOWING_MODE_FREEFORM`（值 5）＋ `launchBounds`，从 `system_server`（uid 1000）直接 `startActivity`，是 HyperOS 自己的小窗通道。
- 目标已有可见任务就 `moveToFront`，不重复开窗。
- 可设小窗数量上限，超限时关掉最早打开的那个，只在模块自己拉起小窗后触发。

### 通用

- **任意背景都看得见**：把手画成「不透明内核 + 反色描边」两层，另有三道抓握纹；面板外侧加反色分离层。背景不透明度拉到 0 时，选中行改用描边、图标补薄阴影、文字保留反色阴影。
- **躲开系统占位**：列表顶边夹在状态栏之下、底边夹在导航条之上。
- **统一圆角**：`LauncherApps` 返回的 legacy 方形图标按 24% 边长裁圆角，不再和自适应图标混排。
- **配置可携带**：首页「配置备份」支持把全部设置导出为 JSON，换机或重装后一键导入；顶栏右上角「重启作用域」让安全中心后台进程重新拉起并重新加载模块，装完新包不必重启手机。
- **环境门禁**：锁屏 / 熄屏 / 排除列表 / 桌面与系统界面在前台时不接管；横屏与游戏模式拆成两套开关，可只停扇形、只撤把手，或都停。

---

## 快速开始

**前置条件**：手机已 Root，装好并启用 [LSPosed](https://github.com/LSPosed/LSPosed)（需支持 libxposed API 102），系统为 HyperOS 3 / Android 16。

1. 从 [Releases](https://github.com/fdmdf/HyperSide/releases) 下载 `HyperSide-*.apk` 并安装。
2. LSPosed 里启用模块，作用域只勾 **系统框架（system）**。
3. 重启手机（或重启 `system_server`）。
4. 打开 HyperSide，**先打开首页的模块总开关**（默认关闭），再到「呼出应用」里挑应用：默认按最近使用补 6 个，最多可置顶 30 个并拖拽排序。
5. 「呼出样式」默认是**仅侧边条**；想同时要扇形就切到「扇形 + 侧边条」。侧边条默认只在**右侧**（「侧边条 → 侧边条触发位置」里可改左 / 两侧），与扇形的底角互不影响。
6. 导航方式需要是**手势导航**（三键导航下模块会主动不接管，避免和返回键冲突）。

> 从 4.0.0 起包名独立于早期版本。如果你装过旧包，**先在 LSPosed 里关闭旧模块作用域、卸载旧包、重启**，再装 HyperSide，否则两个包会同时 hook `system_server` 互相抢手势。

---

## 设置

设置页分三组：`应用与呼出方式（共用）→ 扇形 → 侧边条`。触发位置、屏蔽条件、手感参数各管一种呼出，改一边不会牵连另一边；连图标大小也各归各的——扇形与「更多」面板共用「扇形图标大小」，侧边条用自己的「列表图标」。

### 扇形

| 设置项 | 范围 | 默认 | 说明 |
|---|---|---|---|
| 扇形触发位置 | 左 / 右 / 两侧 | 两侧 | 底角斜滑从哪一侧生效 |
| 扇形触发范围 | 24–160 dp | 84 | 底角多大一块区域算呼出 |
| 扇形命中半径 | 40–140 dp | 100 | 手指进入图标多大范围算命中 |
| 扇形图标大小 | 32–56 dp | 44 | 与「更多」面板共用 |
| 扇形背景遮罩 | 0–100 % | 0 | 扇形展开时背后的压暗程度 |
| 保持挂起 | 开 / 关 | 关 | 选中后扇形不自动收起 |
| 横屏时屏蔽 / 游戏模式下屏蔽 | 开 / 关 | 关 | 只停扇形，不影响侧边条 |

### 侧边条

| 设置项 | 范围 | 默认 | 说明 |
|---|---|---|---|
| 侧边条触发位置 | 左 / 右 / 两侧 | 右侧 | 把手出现在哪一侧 |
| 把手位置 | 拖动 | 28% | 长按把手直接拖，松开即记住 |
| 贴边距离 | 0–28 dp | 0 | 拉出后面板离边缘的距离，把手窗口不动 |
| 把手长度 | 36–120 dp | 100 | 触摸区高度 |
| 长按响应 | 180–900 ms | 420 | 按住多久进入挪位置 |
| 拉出判定线 | 20–60 dp | 33 | 内拖累计位移过线即展开，与原生同口径 |
| 列表行高 | 44–72 dp | 44 | |
| 列表图标 | 32–56 dp | 32 | 与扇形图标互不影响 |
| 列表宽度 | 120–220 dp | 120 | |
| 一屏行数 | 3–12 | 6 | |
| 背景不透明度 | 0–100 % | 94 | 只管面板底与描边 |
| 整体不透明度 | 10–100 % | 100 | 图标、文字、滚动条一起淡出 |
| 弹出动画 | 120–300 ms | 190 | 展开 / 收起时长 |
| 启动延时 | 0–300 ms | 0 | 拉出后短于这个时间抬手不启动，防误触 |
| 松手后点选 | 开 / 关 | 开 | 打开后松手不启动，点哪项开哪项 |
| 搜索入口 | 开 / 关 | 开 | 列表首行是否显示搜索框 |
| 按使用频率排序 | 开 / 关 | 开 | 关掉则按名称排 |
| 横屏时隐藏 / 游戏模式下隐藏 | 开 / 关 | 关 | 撤掉把手，恢复后自动重建 |

> 时长类设置统一走 `SystemMotion.durationScale()`，系统关掉动画时会直接落位。

---

## 工作原理

模块只勾一个作用域：`system`。所有动作都发生在 `system_server` 进程内：

| 能力 | 做法 |
|---|---|
| 扇形呼出 | `InputManager.monitorGestureInput` 建监视器 → 判定角区斜推 → `pilferPointers()` 抢流 |
| 侧边条呼出 | 常驻把手窗口直接接触摸，不需要 monitor；拉出后换成列表面板窗口 |
| 小窗启动 | `WINDOWING_MODE_FREEFORM` + `launchBounds`，`startActivity` 直接走系统 |
| 应用目录 | `LauncherApps` 实时解析 + 使用频率排序 |
| 已有窗口前置 | 读 AOSP 任务树，`moveToFront` |

细到锚点类名、窗口层级表、`sidebar_bounds` 协同机制、拆包复现步骤，见：

- [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) — 模块分层与数据流
- [`docs/HYPEROS-PORT.md`](docs/HYPEROS-PORT.md) — hook 锚点、启动参数、日志码、调参位置
- [`docs/HYPEROS-NATIVE-SIDEBAR.md`](docs/HYPEROS-NATIVE-SIDEBAR.md) — 原生侧边栏与边缘返回手势的实现地图

---

## 兼容性

| 项 | 状态 |
|---|---|
| 机型 | 小米 14（实测） |
| ROM | HyperOS 3 |
| Android | 16（minSdk 35 / targetSdk 37） |
| 框架 | LSPosed，libxposed API 102 |
| 作用域 | 仅 `system` |
| 导航方式 | 手势导航 |

其他 HyperOS 3 机型理论上通用，但 hook 锚点按机型/版本会漂移。换机型时先看日志里的 `HYPEROS_ATMS_SYSTEM_READY_UNAVAILABLE`——出现就说明锚点没命中，需要按机型补候选。

---

## 构建

需要 JDK 21 与 Android SDK 37（platform 37 / build-tools 37.0.0）：

```bash
git clone https://github.com/fdmdf/HyperSide.git
cd HyperSide
./gradlew :app:assembleRelease
# 产物：app/build/outputs/apk/release/HyperSide-v*.apk
```

发布签名由环境变量提供（密钥库与口令不入库；未设置时 `assembleRelease` 产出未签名包）：

| 环境变量 | 说明 |
|---|---|
| `HYPER_SIDE_KEYSTORE_FILE` | 签名密钥库路径（.jks） |
| `HYPER_SIDE_KEYSTORE_PASSWORD` | 密钥库口令 |
| `HYPER_SIDE_KEY_ALIAS` | 密钥别名 |
| `HYPER_SIDE_KEY_PASSWORD` | 密钥口令（不设则与密钥库口令相同） |

推送到 `main` 后 GitHub Actions 会自动跑单测、用仓库 Secrets 里的同一份密钥签名并构建
`HyperSide-v<版本>.apk`，校验签名通过后发布到 [Releases](https://github.com/fdmdf/HyperSide/releases)
（同名标签已存在时更新说明并覆盖附件）。

---

## 已知限制

- **不改系统窗口管理**：只有「数量上限」通过关任务实现；贴边浮标、窗外点击关闭仍是系统原生行为。
- **把手所在的边缘段落归把手**：从边缘正对把手按下时事件先归侧边条，这一段不会触发返回。这是它能工作的前提，不是缺陷。
- **把手可以放在任意高度**：系统边缘返回手势的可触摸区是「屏高 40% 以下那条边」，把手靠层 29 赢下触摸，落进这段也能按；出厂位置 0.28 只是让第一次看到它时不与返回手势重叠。
- **扇形区抢流有一帧穿透**：`pilferPointers` 在第一个 MOVE 才调用，下层应用可能收到一帧位移。要做到零穿透必须常驻可触摸区域，代价是遮掉应用底部按钮，因此不采用。侧边条不走这条路，不受影响。
- **纯垂直上滑让给系统**：从角区垂直往上滑仍然是「回桌面」，只有带明显向内分量才判定为呼出。
- **只支持普通应用**：HyperOS 没有 ColorOS 那种侧边栏工具/快捷方式/分身目录。

---

## 排障

先抓日志：

```bash
adb logcat -s HyperSide | grep -E "HYPEROS_|MODULE_"
```

| 现象 | 先看哪条日志 | 说明 |
|---|---|---|
| 完全没反应 | `HYPEROS_ATMS_SYSTEM_READY_UNAVAILABLE` | 锚点类名在该版本被改；需要按机型补候选 |
| 扇形出不来、系统正常返回桌面 | `HYPEROS_POINTER_LISTENER_UNAVAILABLE` | monitor 没建起来；检查 LSPosed 是否给了 system 作用域 |
| 扇形出来但一松手就回桌面 | `HYPEROS_PILFER_AT_...` 缺失 | 抢流没成功，系统手势先接管了；把触发范围调大一点再试 |
| 扇形出来、点应用是全屏 | `HYPEROS_FREEFORM_OPTIONS_REFLECTION_FAILED` / `HYPEROS_FREEFORM_START_FAILED` | 该系统版本不接受 windowingMode=5，回退成了普通启动 |
| 侧边看不到把手 | `HYPEROS_SIDEBAR_HANDLE_ADD_FAILED_*` | 悬浮窗被拒；暂时改用「仅扇形」 |
| 只有一侧看不到把手 | `HYPEROS_SIDEBAR_HANDLES_..._LIVE_...` | 先看这行的 `L`/`R`：false 表示该侧没开 |
| 该侧开着却没显示 | `HYPEROS_SIDEBAR_HANDLE_OFFSCREEN_<side>` | 窗口被排到屏幕外；升级后仍出现请附日志 |
| 拉不出侧边条 | `HYPEROS_SIDEBAR_EMPTY_CATALOG` | 应用列表是空的；先去「呼出应用」固定几项 |
| 点到应用没反应 | `HYPEROS_LAUNCH_SKIPPED_*` | 环境判定拦下了启动，看后缀：`KEYGUARD`（锁屏）、`BLACKLISTED_<包名>`（前台在黑名单） |
| 某个应用整屏点不动（界面正常） | `HYPEROS_SIDEBAR_REMOVE_FAILED` / `HYPEROS_TOUCH_REGION_REMOVE_FAILED` | 模块窗口没摘掉，下层被遮住；请附日志 |
| 改了设置却不生效 | `HYPEROS_BUILD_<版本>` | 确认软重启后 `system_server` 跑的是新装的代码 |
| 扇形是空的 | `HYPEROS_CATALOG_EMPTY_REFRESH` | 目录没读到；去设置页手动固定几项 |
| 开了自动收窗但不关旧窗 | `HYPEROS_WINDOW_LIMIT_ENUM_FAILED` | 任务树结构对不上，本次未限制 |

完整的逐项自测流程见 [`docs/TESTING.md`](docs/TESTING.md)。

---

## 路线图

- [ ] 把手在两侧之外支持「跟随握持手」自动选择
- [ ] 侧边条支持分组（工具 / 社交 / 游戏）
- [ ] 扇形支持二级环
- [ ] 适配 HyperOS 3 之后的锚点漂移

---

## 贡献

欢迎提 Issue 和 PR。提交问题前请先看 [`CONTRIBUTING.md`](CONTRIBUTING.md)，`bug_report` 模板会要求填 ROM 版本、模块版本和日志——缺这三样基本没法定位。

---

## 致谢

- [Hoerire/FlymeFreeform](https://github.com/Hoerire/FlymeFreeform)（GPL-3.0，原作者 Mangi-11）：手势模型、扇形绘制与动画层、命中几何沿用上游，厂商接口层（启动、目录、任务、输入）按 HyperOS 重写。
- [HyperSideBar](https://github.com/mikudayoooooooo/HyperSideBar)（Apache-2.0）：HyperOS 上侧边手势与 LSPosed 作用域实践。
- [DexKit](https://github.com/LuckyPray/DexKit)：定位桌面 APK 中的混淆成员。

第三方组件的许可与归属见 [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md)。

## 许可

[GPL-3.0](LICENSE)。本项目是上游 GPL-3.0 工程的衍生作品，同样以 GPL-3.0 发布。Copyright (C) 2026 fdmdf。

HyperSide 是非官方独立实现，与小米、Redmi、澎湃 OS、魅族、Flyme 及其关联方无关。文中出现的产品名仅用于说明兼容范围。
