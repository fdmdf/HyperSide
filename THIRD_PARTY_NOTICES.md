# 第三方资源声明

## DexKit

本项目使用 LuckyPray 的 [DexKit 2.3.0](https://github.com/LuckyPray/DexKit/tree/2.3.0) 定位桌面 APK 中的混淆输入成员，使用 Maven Central 发布的原始 AAR，未修改库源码。

根据该版本发布配置，`Core/` 使用 LGPL-3.0，其余部分使用 Apache-2.0。部分源文件还保留 LGPL 声明，原始版权与许可声明以对应版本源码为准。完整源码可从上述版本链接取得；APK 的 `assets/licenses/` 附带 Apache-2.0、LGPL-3.0 与 GPL-3.0 文本。

其传递依赖包括 [FlatBuffers](https://github.com/google/flatbuffers)（Apache-2.0）和 [libcxx Prefab](https://github.com/RikkaW/libcxx-prefab)（发布元数据声明 Apache-2.0）。

## 应用图标

应用图标为本项目原创矢量图形（`drawable/ic_launcher_foreground.xml`、`ic_launcher_monochrome.xml`），
由一条边缘竖把手与三条渐短的列表行构成，不含任何第三方固件、商标或素材片段，可随本项目一并分发。

## 名称与商标

HyperSide 是面向 HyperOS 的非官方独立实现，与小米、Redmi、澎湃 OS、魅族、Flyme 及其关联方无关。
文中出现的产品名称仅用于说明兼容范围，不代表上述主体对本项目的授权、背书或支持。
