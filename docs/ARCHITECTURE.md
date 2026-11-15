# 结构说明

这份文件只说三件事：代码分几块、每块负责什么、判断写在哪儿。ColorOS 版的细节见
[HYPEROS-PORT.md](HYPEROS-PORT.md) 的对照表。

## 进程

| 进程 | 安装器 | 负责 |
|---|---|---|
| system_server | `hook/HyperOsSystemInstaller` | 锚点（ATMS.systemReady）、gesture monitor、浮层、目录、小窗启动 |

只有这一个作用域。上游的 SystemUI / 智能侧边栏作用域在 HyperOS 上没有对应需求，已移除。

## 代码分层

- `logic/`：纯 Kotlin，不引用 android，不碰反射，可被单测直接调用
- `gesture/`：手势状态机与几何（纯 Kotlin），回答「这一帧算不算角区斜推」「选中第几格」
- `window/`：Compose 浮层与动画，只负责画与命中，不做启动判断
- `platform/`：与 ROM 无关的数据模型；`platform/hyperos/` 是唯一实现"读状态 / 执行动作"的地方
- `hook/`：只挂钩子、转发参数，不写业务判断
- `ui/`、`apps/`、`config/`：设置界面、应用仓库、配置快照

## 一次呼出的完整路径

```
InputMonitor(DOWN)
  → isInCornerZone?              // CornerTriggerRegion
  → CornerGestureEngine.down
InputMonitor(MOVE, 位移>6px 且 inward>upward/3)
  → pilferPointers()             // 抢流，系统手势失效
  → Engine.move == Activate
  → showOverlay()                // addView + 触摸层
InputMonitor(MOVE) → overlay.updateGesture → Engine.setSelection
InputMonitor(UP) → Engine.up == Commit → overlay.finishGesture()
  → Listener.onEntryCommitted(RadialEntry)
  → 可见任务? moveToFront : startActivity(FREEFORM, bounds)
```

## 硬规则

1. 模块不创建、不移动、不缩放小窗；小窗由系统按 `windowingMode=5` 自己建。
2. system_server 主线程与线程池里的异常必须就地兜住——一次未捕获异常就等于开机失败。
3. 新增反射前先在真机 `framework.jar` 里确认字段/方法名；所有反射失败都按"查不到"降级。
4. 每个分支都要有一条能搜到的日志码（`HYPEROS_*`）。
