# 构建 PetitPad 0.3.22-tablet

包名 `com.petitpad.gamepad`，versionCode 23，minSdk 26，targetSdk 35。

## 环境

- Windows x64，JDK 17
- Android SDK Platform 35、Build-Tools 35.0.0
- Python 3.10+、Node.js（只用于测试）

当前终端设置 `JAVA_HOME` 和 `ANDROID_SDK_ROOT`，并把 `JAVA_HOME\bin` 放到 `PATH` 最前面。不需要 Gradle、adb 或联网。

## 测试与构建

在仓库根目录用 PowerShell 运行：

```powershell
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
.\scripts\build_apk.ps1
```

产物是 `dist/PetitPad-aligned-unsigned.apk`。安装前用 Android SDK 的 `apksigner` 和你自己的密钥签名。不要把密钥或口令提交到仓库。

自签版本与发布页的安装包签名不同，两者不能互相覆盖安装。
