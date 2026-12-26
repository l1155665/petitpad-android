# 构建 PetitPad 0.4.0-rust-tablet

包名 `com.petitpad.gamepad`，versionCode 33，minSdk 26，targetSdk 35，原生 ABI `arm64-v8a`（16KB 页对齐）。

## 环境

- Windows x64，JDK 17
- Android SDK Platform 35、Build-Tools 35.0.0（需支持 `zipalign -P 16`）
- Android NDK r27（设置 `ANDROID_NDK_HOME`，或安装在 `$ANDROID_SDK_ROOT\ndk\*` 下）
- Rust 工具链（`cargo` + 目标 `aarch64-linux-android`）
  ```powershell
  rustup target add aarch64-linux-android
  ```
- Python 3.10+、Node.js（只用于测试）

当前终端设置 `JAVA_HOME`、`ANDROID_SDK_ROOT`（以及可选 `ANDROID_NDK_HOME`），并把 `JAVA_HOME\bin` 放到 `PATH` 最前面。不需要 Gradle 或 adb。

## 测试与构建

在仓库根目录用 PowerShell 运行：

```powershell
# 1. Rust 核心与 JNI 静态检查及单元测试
Push-Location rust
cargo clippy --workspace --all-targets -- -D warnings
if ($LASTEXITCODE) { throw 'cargo clippy failed' }
cargo test --workspace
if ($LASTEXITCODE) { throw 'cargo test failed' }
Pop-Location

# 2. Java / Python / Node 离线回归测试
$jar = Join-Path $env:ANDROID_SDK_ROOT 'platforms\android-35\android.jar'
$out = 'build\regression-classes'
New-Item -ItemType Directory -Force $out | Out-Null
$srcs = @(Get-ChildItem -Recurse -Filter *.java android/src | ForEach-Object FullName)
& "$env:JAVA_HOME\bin\javac.exe" --release 11 -encoding UTF-8 -cp $jar -d $out @srcs android/tests/PadRegression.java
if ($LASTEXITCODE) { throw 'compile failed' }
& "$env:JAVA_HOME\bin\java.exe" -cp "$out;$jar" com.petitpad.gamepad.PadRegression
if ($LASTEXITCODE) { throw 'test failed' }
$env:AUDIT_JDK_BIN = Join-Path $env:JAVA_HOME 'bin'
python -X utf8 -B android/tests/gesture_regression.py
if ($LASTEXITCODE) { throw 'gesture regression failed' }
node android/tests/workbench_regression.cjs
if ($LASTEXITCODE) { throw 'workbench regression failed' }

# 3. 构建 16KB 页对齐未签名 APK（含 Rust ARM64 libpetitpad_core.so）
.\scripts\build_apk.ps1
```

如果 `rust\target\aarch64-linux-android\release\libpetitpad_core.so` 已经编好，可以加 `-SkipRustBuild` 跳过 Rust 重编译：

```powershell
.\scripts\build_apk.ps1 -SkipRustBuild
```

### 可选：实拍帧集成测试

`rust/petitpad-core/tests/live_fixtures.rs` 默认在未设置 `PETITPAD_FIXTURES_DIR` 时自动跳过。若你有自采的 2560×1600 截图目录，可设置环境变量运行：

```powershell
$env:PETITPAD_FIXTURES_DIR = 'path\to\your\fixtures'
cargo test --manifest-path rust\Cargo.toml --test live_fixtures
```

## 签名与安装

产物是 `dist/PetitPad-aligned-unsigned.apk`（未签名、16KB 页对齐）。安装前用 Android SDK 的 `apksigner` 和你自己的密钥签名。不要把密钥或口令提交到仓库。

自签版本与发布页的安装包签名不同，两者不能互相覆盖安装。
