param(
    [string]$OutputDirectory,
    [switch]$SkipRustBuild
)

$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent $PSScriptRoot
if (!$OutputDirectory) { $OutputDirectory = Join-Path $Root "dist" }
$OutputDirectory = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutputDirectory)

# 1. Locate Android SDK
$SdkCandidates = @(
    $env:ANDROID_SDK_ROOT,
    $env:ANDROID_HOME,
    (Join-Path $env:LOCALAPPDATA "Android\Sdk")
)
$Sdk = $SdkCandidates | Where-Object { $_ -and (Test-Path $_) } | Select-Object -First 1

if (-not $Sdk) {
    throw "Android SDK not found. Set ANDROID_SDK_ROOT or install under %LOCALAPPDATA%\Android\Sdk."
}

$BuildToolsRoot = Join-Path $Sdk "build-tools"
$BtDirs = Get-ChildItem -Directory $BuildToolsRoot | Sort-Object Name -Descending
$StableBt = $BtDirs | Where-Object { $_.Name -notmatch "-rc" } | Select-Object -First 1
$BuildTools = if ($StableBt) { $StableBt.FullName } else { ($BtDirs | Select-Object -First 1).FullName }
if (-not $BuildTools) { throw "No Android build-tools found under $BuildToolsRoot" }

$PlatformsRoot = Join-Path $Sdk "platforms"
$PlatformDir = Get-ChildItem -Directory $PlatformsRoot |
    Where-Object { Test-Path (Join-Path $_.FullName "android.jar") } |
    Sort-Object Name -Descending | Select-Object -First 1
if (-not $PlatformDir) { throw "No android.jar found under $PlatformsRoot" }
$AndroidJar = Join-Path $PlatformDir.FullName "android.jar"

# 2. Locate JDK (javac / jar)
$JavacCmd = Get-Command javac -ErrorAction SilentlyContinue
if ($JavacCmd) {
    $JdkBin = Split-Path -Parent $JavacCmd.Source
} elseif ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME "bin\javac.exe"))) {
    $JdkBin = Join-Path $env:JAVA_HOME "bin"
} else {
    $JdkDir = Get-ChildItem -Directory "C:\Program Files\Microsoft\jdk-*", "C:\Program Files\Eclipse Adoptium\jdk-*", "C:\Program Files\Java\jdk-*" -ErrorAction SilentlyContinue |
        Sort-Object Name -Descending | Select-Object -First 1
    if (-not $JdkDir) { throw "JDK not found. Install JDK 17+ and ensure JAVA_HOME is set or javac is on PATH." }
    $JdkBin = Join-Path $JdkDir.FullName "bin"
}

$Javac = Join-Path $JdkBin "javac.exe"
$JarExe = Join-Path $JdkBin "jar.exe"
$Aapt2 = Join-Path $BuildTools "aapt2.exe"
$D8 = Join-Path $BuildTools "d8.bat"
$Zipalign = Join-Path $BuildTools "zipalign.exe"

Write-Host "[PetitPad APK] SDK: $Sdk"
Write-Host "[PetitPad APK] Build-Tools: $BuildTools"
Write-Host "[PetitPad APK] Platform: $AndroidJar"
Write-Host "[PetitPad APK] JDK: $JdkBin"

# 3. Stage resources and the WebView UI outside the source tree.
$AndroidDir = Join-Path $Root "android"
$BuildDir = Join-Path $Root ("build\android\" + [guid]::NewGuid().ToString("N"))
$AssetsDir = Join-Path $BuildDir "assets"
$ResourcesDir = Join-Path $BuildDir "res"
New-Item -ItemType Directory -Force -Path $AssetsDir | Out-Null
Copy-Item -LiteralPath (Join-Path $AndroidDir "res") -Destination $ResourcesDir -Recurse
$UiFiles = @("index.html", "workbench.css", "workbench-api.js", "workbench.js")
foreach ($UiFile in $UiFiles) {
    Copy-Item -LiteralPath (Join-Path $Root "ui\$UiFile") -Destination $AssetsDir
}

$IconMap = @{
    "mipmap-mdpi"    = "icon-48.png"
    "mipmap-hdpi"    = "icon-72.png"
    "mipmap-xhdpi"   = "icon-96.png"
    "mipmap-xxhdpi"  = "icon-144.png"
    "mipmap-xxxhdpi" = "icon-192.png"
}
foreach ($kv in $IconMap.GetEnumerator()) {
    $destDir = Join-Path $ResourcesDir $kv.Key
    New-Item -ItemType Directory -Force -Path $destDir | Out-Null
    Copy-Item -Force (Join-Path $Root ("assets\" + $kv.Value)) (Join-Path $destDir "ic_launcher.png")
}

# 4. Prepare build directories
$GenDir = Join-Path $BuildDir "gen"
$ClassesDir = Join-Path $BuildDir "classes"
$DexDir = Join-Path $BuildDir "dex"
New-Item -ItemType Directory -Force -Path $GenDir, $ClassesDir, $DexDir | Out-Null

# 5. Compile & link Android resources with aapt2
$ResZip = Join-Path $BuildDir "res.zip"
$LinkedApk = Join-Path $BuildDir "linked.apk"
Write-Host "[PetitPad APK] Compiling resources..."
& $Aapt2 compile --dir $ResourcesDir -o $ResZip
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Host "[PetitPad APK] Linking resources & assets..."
& $Aapt2 link `
    -I $AndroidJar `
    --manifest (Join-Path $AndroidDir "AndroidManifest.xml") `
    -A $AssetsDir `
    --java $GenDir `
    -o $LinkedApk `
    $ResZip
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

# 6. Compile Java sources
$JavaFiles = @(
    @(Get-ChildItem -Recurse -Filter "*.java" (Join-Path $AndroidDir "src"))
    @(Get-ChildItem -Recurse -Filter "*.java" $GenDir)
) | ForEach-Object { $_.FullName }

Write-Host "[PetitPad APK] Compiling $($JavaFiles.Count) Java source files..."
& $Javac --release 11 -encoding UTF-8 -Xlint:-deprecation -cp $AndroidJar -d $ClassesDir @JavaFiles
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

# 7. Dex bytecode with d8
$ClassFiles = @(Get-ChildItem -Recurse -Filter "*.class" $ClassesDir | ForEach-Object { $_.FullName })
Write-Host "[PetitPad APK] Dexing $($ClassFiles.Count) class files..."
& $D8 --min-api 26 --lib $AndroidJar --output $DexDir @ClassFiles
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

# 7b. Build Rust ARM64 native core (libpetitpad_core.so) with 16KB ELF page alignment
$NativeSoDir = Join-Path $BuildDir "native\lib\arm64-v8a"
$RustTargetSo = Join-Path $Root "rust\target\aarch64-linux-android\release\libpetitpad_core.so"
if (-not $SkipRustBuild) {
    $CargoCmd = Get-Command cargo -ErrorAction SilentlyContinue
    if ($CargoCmd) {
        $CargoExe = $CargoCmd.Source
    } else {
        $CargoExe = Join-Path $env:USERPROFILE ".cargo\bin\cargo.exe"
    }
    if (-not $CargoExe -or -not (Test-Path $CargoExe)) {
        throw "cargo not found. Install Rust with target aarch64-linux-android, or pass -SkipRustBuild if libpetitpad_core.so is already built."
    }

    $NdkRoot = $null
    if ($env:ANDROID_NDK_HOME -and (Test-Path $env:ANDROID_NDK_HOME)) {
        $NdkRoot = $env:ANDROID_NDK_HOME
    } else {
        $NdkParent = Join-Path $Sdk "ndk"
        if (Test-Path $NdkParent) {
            $NdkDir = Get-ChildItem -Directory $NdkParent -ErrorAction SilentlyContinue | Sort-Object Name -Descending | Select-Object -First 1
            if ($NdkDir) { $NdkRoot = $NdkDir.FullName }
        }
    }
    if (-not $NdkRoot) {
        throw "Android NDK not found. Set ANDROID_NDK_HOME or install NDK under $Sdk\ndk."
    }

    $AndroidLinker = Join-Path $NdkRoot "toolchains\llvm\prebuilt\windows-x86_64\bin\aarch64-linux-android26-clang.cmd"
    if (-not (Test-Path $AndroidLinker)) {
        throw "Android NDK aarch64-linux-android26-clang.cmd not found under $NdkRoot"
    }

    Write-Host "[PetitPad APK] Building Rust ARM64 core (libpetitpad_core.so)..."
    Write-Host "[PetitPad APK] NDK: $NdkRoot"
    $prevLinker = $env:CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER
    $prevRustflags = $env:RUSTFLAGS
    $env:CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER = $AndroidLinker
    $env:RUSTFLAGS = "-C link-arg=-Wl,-z,max-page-size=16384"
    Push-Location -LiteralPath (Join-Path $Root "rust")
    try {
        & $CargoExe build --release --target aarch64-linux-android -p petitpad-jni
        if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    } finally {
        Pop-Location
        $env:CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER = $prevLinker
        $env:RUSTFLAGS = $prevRustflags
    }
}
if (-not (Test-Path $RustTargetSo)) {
    throw "Missing native library: $RustTargetSo"
}
New-Item -ItemType Directory -Force -Path $NativeSoDir | Out-Null
Copy-Item -Force -LiteralPath $RustTargetSo -Destination (Join-Path $NativeSoDir "libpetitpad_core.so")

# 8. Package classes.dex and lib/arm64-v8a/libpetitpad_core.so into APK (STORED / uncompressed)
Write-Host "[PetitPad APK] Packaging classes.dex..."
& $JarExe uf0 $LinkedApk -C $DexDir classes.dex
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Host "[PetitPad APK] Packaging lib/arm64-v8a/libpetitpad_core.so (STORED)..."
& $JarExe uf0 $LinkedApk -C (Join-Path $BuildDir "native") lib/arm64-v8a/libpetitpad_core.so
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

# 9. Align APK (16KB page alignment -P 16 for Android 15/16)
$AlignedApk = Join-Path $BuildDir "aligned.apk"
Write-Host "[PetitPad APK] Running zipalign (-P 16)..."
& $Zipalign -f -P 16 -v 4 $LinkedApk $AlignedApk | Out-Null
if ($LASTEXITCODE -ne 0) {
    Write-Host "[PetitPad APK] Fallback zipalign (-p 4)..."
    & $Zipalign -f -p 4 $LinkedApk $AlignedApk
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}

& $Zipalign -c -P 16 -v 4 $AlignedApk | Out-Null
if ($LASTEXITCODE -ne 0) {
    & $Zipalign -c -p 4 $AlignedApk
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}

# 10. Export the aligned, unsigned package. Sign it with your own key before installing.
New-Item -ItemType Directory -Force -Path $OutputDirectory | Out-Null
$OutApk = Join-Path $OutputDirectory "PetitPad-aligned-unsigned.apk"
Copy-Item -LiteralPath $AlignedApk -Destination $OutApk -Force
Write-Host "[PetitPad APK] Unsigned build (16KB aligned): $OutApk"
Get-FileHash -Algorithm SHA256 -LiteralPath $OutApk
