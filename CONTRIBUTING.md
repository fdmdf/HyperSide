# 参与贡献

感谢你愿意花时间。这个项目是一个跑在 `system_server` 里的 Xposed 模块，出问题的现场往往只存在于某台特定机器上，所以**信息完整**比**代码漂亮**更重要。

## 提 Issue 之前

1. 翻一遍 [README 的排障表](../README.md#排障)，多半已经有答案。
2. 在 [Issues](https://github.com/fdmdf/HyperSide/issues) 里搜一下关键词（日志码、机型、ROM 版本）。
3. 确认装的是 [Releases](https://github.com/fdmdf/HyperSide/releases) 里的最新版。

## 必须提供的信息

缺任意一项，问题基本无法定位：

| 项 | 从哪里拿 |
|---|---|
| 机型与 ROM 版本 | 设置 → 我的设备 → 全部参数与信息 |
| Android 版本 | 同上 |
| HyperSide 版本 | 应用内「关于」，或 `dumpsys package io.github.fdmdf.hyperside \| grep versionName` |
| LSPosed 版本与 libxposed API | LSPosed 管理器 → 关于 |
| 作用域 | 必须只有「系统框架」 |
| 日志 | `adb logcat -s HyperSide \| grep -E "HYPEROS_\|MODULE_"` |
| 复现步骤 | 从解锁开始写，精确到"拖了多长、什么时候松手" |

日志请贴成代码块，或存成 `.txt` 拖进 Issue，不要截图——日志需要能搜索。

## 报告 Hook 失效

如果你升级系统后发现模块整体不工作，多半是锚点类名变了。日志里会出现：

```
HYPEROS_ATMS_SYSTEM_READY_UNAVAILABLE
HYPEROS_POINTER_LISTENER_UNAVAILABLE
```

这种情况请附上：

- 新 ROM 的 `framework.jar` / `services.jar` 里相关类的**类名与方法签名**（`dexdump` 或 jadx 的输出片段）
- 你所在机型的 `build.prop` 中 `ro.mi.os.version.*` 几行

有了这些才能补候选锚点，否则只能猜。

## 提 PR

- 从 `main` 切分支，命名 `feat/xxx`、`fix/xxx`、`docs/xxx`。
- 一次 PR 只做一件事。格式化、重命名、功能改动不要混在一起。
- 提交信息用中文或英文都行，格式 `type(scope): 摘要`，正文写**为什么**改，而不是重复 diff。
- **行为改动必须带测试**。本工程的测试是纯 JVM JUnit4，不依赖 Robolectric / MockK：

  ```bash
  ./gradlew :app:testDebugUnitTest
  ```

  几何计算、判定线、排序、编解码这类逻辑都应当先抽成纯函数，再测纯函数。
- 提交前请确保编译与全量测试通过：

  ```bash
  ./gradlew :app:testDebugUnitTest :app:assembleRelease
  ```

- 涉及系统交互的改动（窗口类型、hook 锚点、启动参数）请在 PR 描述里写明你的机型与实测结果；没有真机验证的改动会被标注为「未验证」再合并。

## 代码约定

- Kotlin，`kotlin.code.style=official`，4 空格缩进。
- 新增依赖前先说明理由；本工程刻意保持依赖精简（无 DI 框架、无网络库）。
- 面向 `system_server` 的代码必须**失败降级**：找不到目标就记日志跳过，不允许抛异常影响开机。
- 所有日志用 `ModuleLog`，码点用 `HYPEROS_` / `MODULE_` 前缀，便于用户 grep。
- 中文注释写"为什么这么做"，不写"这行在做什么"。

## 许可

提交的代码默认以 [GPL-3.0](../LICENSE) 授权。引用第三方代码或资源时，请同时更新 [`THIRD_PARTY_NOTICES.md`](../THIRD_PARTY_NOTICES.md)。
