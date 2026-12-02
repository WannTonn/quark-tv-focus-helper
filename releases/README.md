# 发行文件

完整发布包在 `releases/v0.0.2/` 提供 APK、配套 DEX 和 SHA-256 校验值。二进制不纳入 Git 历史；从纯源码归档或克隆构建时，输出默认在 `build/dist/`。

发行前后请参照 [构建说明](../docs/BUILD.md) 和 [v0.0.2 说明](../docs/RELEASE-v0.0.2.md)。运行时必须同时使用助手 APK 和对应配套进程；v0.0.2 的 APK 已内置对应 DEX，供本机自动恢复使用。
