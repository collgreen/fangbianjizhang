# 方便记账 2.5.0 本地候选核验

在仓库根目录运行。适用 Windows、Python 3.14 标准库、Java 和 Android SDK Build Tools。SDK 可用 `--sdk` 指定根目录，默认依次尝试 `ANDROID_HOME`、`ANDROID_SDK_ROOT`、`%LOCALAPPDATA%\Android\Sdk`，使用其中最新的完整稳定版工具。

先为同一份源码生成 `testDebugUnitTest`、`lintDebug`、`assembleDebug`、`assembleDebugAndroidTest` 及未签名的 `assembleRelease` 产物。脚本只读 `app/build/` 下的报告、APK、映射文件和 `app/schemas/`，不执行构建、签名、发布或设备操作。

```powershell
python scripts/check_candidate.py
python scripts/check_candidate.py --avd-logs api26.log api34.log api35.log api36_1.log
python scripts/check_candidate.py --sdk C:\Android\Sdk --signed .\app-release.apk
```

- 默认核对 JVM 非空且无失败或跳过、Lint 零问题、仓库及仪测 APK 中的 Room 1–6 与 v2.4.0 一致、Debug 与仪测同签、目标包及版本、R8 模式及映射、未签名状态和对齐，打印 APK 的 SHA-256。
- `--avd-logs` 依次接受 26、34、35、36.1 四份独立的 `am instrument -w` 输出（UTF-8 或带 BOM 的 UTF-16）。每份须有一轮非空通过结果，且含升级快照、自动备份和恢复测试。API 由参数顺序标注；另存专用 AVD 身份、首次安装时间、原位覆盖和逐户金额核对证据。
- `--signed` 额外验证既有正式 APK 的唯一发行证书、v2/v3 签名、版本、非调试和对齐。所有未签名候选中的 ZIP 条目须同名同内容，只允许新增签名文件。两个可选参数可同时使用。

退出码 0 表示所提供的检查通过；非零表示缺材料或核验失败。`SKIP` 表示未提供可选材料，不计作该项通过。脚本不能判定报告是否来自同次构建，也不能替代真机试用。
