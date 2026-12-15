#Requires -Version 5.1
Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem

$Root = Split-Path -Parent $PSScriptRoot
$Version = "1.2.1"
$ModId = "auto-pass"
$NemesisPkgId = "auto.pass"
$ModDisplayName = "Auto Pass"

# Cross-check version consistency with AndroidManifest.xml
$ManifestRaw = [System.IO.File]::ReadAllText((Join-Path $Root "app\AndroidManifest.xml"), [System.Text.Encoding]::UTF8)
if ($ManifestRaw -notmatch 'android:versionName="([^"]+)"' -or $Matches[1] -ne $Version) {
    throw "Version mismatch: app/AndroidManifest.xml versionName != '$Version'"
}
if ($ManifestRaw -notmatch 'android:versionCode="(\d+)"') {
    throw "Missing android:versionCode in app/AndroidManifest.xml"
}

function Resolve-ExistingPath([string[]]$Candidates, [string]$Label) {
    foreach ($c in $Candidates) {
        if ($c -and (Test-Path $c)) {
            return (Resolve-Path $c).Path
        }
    }
    throw "Could not locate $Label. Checked:`n  - $($Candidates -join "`n  - ")"
}

$NemesisRoot = Split-Path -Parent $Root
$LauncherTools = Resolve-ExistingPath @(
    (Join-Path $NemesisRoot "launcher\build\Gen5WLauncher\.build-tools"),
    (Join-Path $NemesisRoot "build\Gen5WLauncher\.build-tools")
) "Gen5WLauncher .build-tools"

$JdkBin = Resolve-ExistingPath @(
    (Join-Path $LauncherTools "jdk\jdk-11.0.21+9\bin"),
    $(if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME "bin" } else { $null })
) "JDK 11 bin directory"

$Jar = Join-Path $JdkBin "jar.exe"
$Javac = Join-Path $JdkBin "javac.exe"
$Java = Join-Path $JdkBin "java.exe"
$Keytool = Join-Path $JdkBin "keytool.exe"

$AndroidJar = Resolve-ExistingPath @(
    (Join-Path $LauncherTools "android-sdk\platforms\android-28\android.jar"),
    $(if ($env:ANDROID_HOME) { Join-Path $env:ANDROID_HOME "platforms\android-28\android.jar" } else { $null })
) "android-28 android.jar"

$Bt = Resolve-ExistingPath @(
    (Join-Path $LauncherTools "android-sdk\build-tools\28.0.3"),
    $(if ($env:ANDROID_HOME) { Join-Path $env:ANDROID_HOME "build-tools\28.0.3" } else { $null })
) "Android build-tools 28.0.3"

$Aapt = Join-Path $Bt "aapt.exe"
$D8Jar = Join-Path $Bt "lib\d8.jar"
$ZipAlign = Join-Path $Bt "zipalign.exe"
$ApkSignerJar = Join-Path $Bt "lib\apksigner.jar"

# Used ONLY at build time for KitKat mksh/toolbox ScriptCheck validation
$HmgApiRef = Resolve-ExistingPath @(
    $env:HMGAPI_REPO,
    (Join-Path $NemesisRoot "launcher\build\HMG-API"),
    (Join-Path $NemesisRoot "build\HMG-API")
) "HMG-API repository (for ScriptCheck)"

$BuildDir = Join-Path $Root "build"
$DistDir = Join-Path $Root "dist"
$KeysDir = Join-Path $Root "keys"

if (Test-Path $BuildDir) { Remove-Item -Recurse -Force $BuildDir }
New-Item -ItemType Directory -Force -Path $BuildDir, $DistDir, $KeysDir | Out-Null

function Invoke-Checked([string]$Exe, [string[]]$ArgList, [string]$StepName) {
    Write-Host "[$StepName]" -ForegroundColor Cyan
    & $Exe @ArgList
    if ($LASTEXITCODE -ne 0) {
        throw "$StepName failed with exit code $LASTEXITCODE"
    }
}

function Write-Utf8Lf([string]$Path, [string]$Content) {
    $parent = Split-Path -Parent $Path
    if ($parent -and !(Test-Path $parent)) { New-Item -ItemType Directory -Force -Path $parent | Out-Null }
    $normalized = $Content -replace "`r`n", "`n" -replace "`r", "`n"
    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    [System.IO.File]::WriteAllText($Path, $normalized, $utf8NoBom)
}

function Copy-FileNormalizedLf([string]$Src, [string]$Dst) {
    $text = [System.IO.File]::ReadAllText($Src, [System.Text.Encoding]::UTF8)
    Write-Utf8Lf $Dst $text
}

function Create-ForwardSlashZip([string]$SourceDir, [string]$OutZip) {
    if (Test-Path $OutZip) { Remove-Item -Force $OutZip }
    $srcFull = (Resolve-Path $SourceDir).Path.TrimEnd('\', '/')
    $fs = [System.IO.File]::Open($OutZip, [System.IO.FileMode]::Create)
    $zip = New-Object System.IO.Compression.ZipArchive($fs, [System.IO.Compression.ZipArchiveMode]::Create)
    try {
        $files = Get-ChildItem -Path $srcFull -Recurse -File | Sort-Object FullName
        foreach ($f in $files) {
            $rel = $f.FullName.Substring($srcFull.Length + 1).Replace('\', '/')
            $entry = $zip.CreateEntry($rel, [System.IO.Compression.CompressionLevel]::Optimal)
            $entryStream = $entry.Open()
            $inStream = [System.IO.File]::OpenRead($f.FullName)
            try { $inStream.CopyTo($entryStream) } finally { $inStream.Dispose(); $entryStream.Dispose() }
        }
    } finally {
        $zip.Dispose()
        $fs.Dispose()
    }
}

# 1. Compile ScriptCheck tool from HMG-API (build-time kitkat mksh lint only; ZERO runtime dependency)
$ScriptCheckClasses = Join-Path $BuildDir "scriptcheck"
New-Item -ItemType Directory -Force -Path $ScriptCheckClasses | Out-Null
$EngineSrcFiles = Get-ChildItem (Join-Path $HmgApiRef "core\runtime\java\hmgapi\engine") -Filter "*.java" | Select-Object -ExpandProperty FullName
Invoke-Checked $Javac (@(
    "--release", "8", "-encoding", "UTF-8", "-Xlint:-options", "-nowarn",
    "-cp", $AndroidJar,
    "-d", $ScriptCheckClasses
) + $EngineSrcFiles) "Compile KitKat ScriptCheck linter"

# 2. Dedicated APK signing keystore (KitKat v1 JAR scheme)
$AppKeystore = Join-Path $KeysDir "auto-pass-app.p12"
if (!(Test-Path $AppKeystore)) {
    Invoke-Checked $Keytool @(
        "-genkeypair",
        "-keystore", $AppKeystore,
        "-storetype", "PKCS12",
        "-storepass", "autopasskey",
        "-keypass", "autopasskey",
        "-alias", "autopass",
        "-keyalg", "RSA",
        "-keysize", "2048",
        "-validity", "10000",
        "-dname", "CN=Gen5W Auto Pass"
    ) "Generate dedicated APK keystore"
}

# 3. Stage standalone NEMESIS package directory
$NemesisStage = Join-Path $BuildDir "nemesis-stage"
$NemesisAppDir = Join-Path $NemesisStage "app"
$NemesisSvcDir = Join-Path $NemesisStage "svc"
$NemesisBinDir = Join-Path $NemesisStage "bin"
$NemesisScriptsDir = Join-Path $NemesisStage "scripts"
New-Item -ItemType Directory -Force -Path $NemesisAppDir, $NemesisSvcDir, $NemesisBinDir, $NemesisScriptsDir | Out-Null

# 4. Build root Dalvik service JAR (svc/auto-pass-svc.jar)
$SvcClasses = Join-Path $BuildDir "svc-classes"
New-Item -ItemType Directory -Force -Path $SvcClasses | Out-Null
$SvcSrcFiles = Get-ChildItem (Join-Path $Root "svc\java") -Recurse -Filter "*.java" | Select-Object -ExpandProperty FullName
Invoke-Checked $Javac (@(
    "--release", "8", "-encoding", "UTF-8", "-Xlint:-options", "-nowarn",
    "-cp", $AndroidJar,
    "-d", $SvcClasses
) + $SvcSrcFiles) "Compile AutoConsentDaemon root service"

$SvcInputJar = Join-Path $BuildDir "svc-input.jar"
Invoke-Checked $Jar @("cf", $SvcInputJar, "-C", $SvcClasses, ".") "Bundle service classes"
$OutSvcJar = Join-Path $NemesisSvcDir "auto-pass-svc.jar"
Invoke-Checked $Java @(
    "-Xmx1024M", "-jar", $D8Jar,
    "--release", "--min-api", "19",
    "--lib", $AndroidJar,
    "--output", $OutSvcJar,
    $SvcInputJar
) "Dex AutoConsentDaemon -> svc/auto-pass-svc.jar"

# 5. Build AutoPass APK (app/AutoPass.apk)
$AppWork = Join-Path $BuildDir "app"
$AppGen = Join-Path $AppWork "gen"
$AppClasses = Join-Path $AppWork "classes"
$AppDex = Join-Path $AppWork "dex"
New-Item -ItemType Directory -Force -Path $AppGen, $AppClasses, $AppDex | Out-Null

$BaseApk = Join-Path $AppWork "base.apk"
Invoke-Checked $Aapt @(
    "package", "-f", "-m",
    "-J", $AppGen,
    "-S", (Join-Path $Root "app\res"),
    "-M", (Join-Path $Root "app\AndroidManifest.xml"),
    "-I", $AndroidJar,
    "-F", $BaseApk
) "Package resources & manifest with aapt"

$AppJavaFiles = @(Get-ChildItem (Join-Path $Root "app\java") -Recurse -Filter "*.java" | Select-Object -ExpandProperty FullName) +
                @(Get-ChildItem $AppGen -Recurse -Filter "*.java" | Select-Object -ExpandProperty FullName)
Invoke-Checked $Javac (@(
    "--release", "8", "-encoding", "UTF-8", "-Xlint:-options", "-nowarn",
    "-cp", $AndroidJar,
    "-d", $AppClasses
) + $AppJavaFiles) "Compile AutoPass APK Java"

$AppInputJar = Join-Path $AppWork "app-input.jar"
Invoke-Checked $Jar @("cf", $AppInputJar, "-C", $AppClasses, ".") "Bundle APK classes"
Invoke-Checked $Java @(
    "-Xmx1024M", "-jar", $D8Jar,
    "--release", "--min-api", "19",
    "--lib", $AndroidJar,
    "--output", $AppDex,
    $AppInputJar
) "Dex AutoPass APK -> classes.dex"

$UnsignedApk = Join-Path $AppWork "unsigned.apk"
$AlignedApk = Join-Path $AppWork "aligned.apk"
Copy-Item $BaseApk $UnsignedApk -Force
$apkZip = [System.IO.Compression.ZipFile]::Open($UnsignedApk, [System.IO.Compression.ZipArchiveMode]::Update)
try {
    $dexFile = Join-Path $AppDex "classes.dex"
    $dexEntry = $apkZip.CreateEntry("classes.dex", [System.IO.Compression.CompressionLevel]::Optimal)
    $dstStream = $dexEntry.Open()
    $srcStream = [System.IO.File]::OpenRead($dexFile)
    try { $srcStream.CopyTo($dstStream) } finally { $srcStream.Dispose(); $dstStream.Dispose() }
} finally {
    $apkZip.Dispose()
}

Invoke-Checked $ZipAlign @("-f", "4", $UnsignedApk, $AlignedApk) "Zipalign APK"

$OutApk = Join-Path $NemesisAppDir "AutoPass.apk"
Invoke-Checked $Java @(
    "-Xmx1024M", "-jar", $ApkSignerJar,
    "sign",
    "--ks", $AppKeystore,
    "--ks-pass", "pass:autopasskey",
    "--min-sdk-version", "19",
    "--v1-signing-enabled", "true",
    "--v2-signing-enabled", "false",
    "--out", $OutApk,
    $AlignedApk
) "Sign APK (v1 JAR scheme only for KitKat)"

# 6. Populate standalone NEMESIS descriptor & scripts (strict LF)
$TemplateIn = [System.IO.File]::ReadAllText((Join-Path $Root "nemesis\NEMESIS.data.in"), [System.Text.Encoding]::UTF8)
$Descriptor = $TemplateIn.
    Replace("@PACKAGE_ID@", $NemesisPkgId).
    Replace("@NAME@", $ModDisplayName).
    Replace("@PACKAGE_VERSION@", $Version).
    Replace("@SHORT_DESC@", "Automatically passes the boot safety disclaimer (Agree) screen").
    Replace("@DETAILED_DESC@", "Automatically passes the initial boot safety disclaimer (Agree) screen on Hyundai/Kia/Genesis Gen5W head units via official Binder APIs. Standalone NEMESIS package (no HMG-API required). (by Digilog-ELM)").
    Replace("@OS@", "any").
    Replace("@DEPENDS@", "!hmgapi.auto-pass")
Write-Utf8Lf (Join-Path $NemesisStage "NEMESIS.data") $Descriptor

Copy-FileNormalizedLf (Join-Path $Root "nemesis\bin\start.sh") (Join-Path $NemesisBinDir "start.sh")
Copy-FileNormalizedLf (Join-Path $Root "nemesis\bin\open.sh") (Join-Path $NemesisBinDir "open.sh")
Copy-FileNormalizedLf (Join-Path $Root "nemesis\scripts\postinstall.sh") (Join-Path $NemesisScriptsDir "postinstall.sh")
Copy-FileNormalizedLf (Join-Path $Root "nemesis\scripts\preuninstall.sh") (Join-Path $NemesisScriptsDir "preuninstall.sh")

# 7. Lint every shell script for KitKat mksh/toolbox compatibility
$UnitCmds = Join-Path $HmgApiRef "core\runtime\unit-commands.txt"
$AllScripts = @(Get-ChildItem $NemesisStage -Recurse -Filter "*.sh" | Select-Object -ExpandProperty FullName)
Invoke-Checked $Java (@("-cp", $ScriptCheckClasses, "hmgapi.engine.ScriptCheck", $UnitCmds) + $AllScripts) "Check shell scripts for KitKat mksh/toolbox compatibility"

$NemesisPkgZip = Join-Path $DistDir "$ModId-$Version-nemesis-package.zip"
Create-ForwardSlashZip $NemesisStage $NemesisPkgZip

# 8. Build USB stick ZIP (NEMESIS.data + packages/auto.pass.zip + README.txt + README_KO.txt)
$NemesisStickStage = Join-Path $BuildDir "nemesis-stick"
$NemesisStickPkgs = Join-Path $NemesisStickStage "packages"
New-Item -ItemType Directory -Force -Path $NemesisStickPkgs | Out-Null
Copy-Item $NemesisPkgZip (Join-Path $NemesisStickPkgs "$NemesisPkgId.zip") -Force
Write-Utf8Lf (Join-Path $NemesisStickStage "NEMESIS.data") "[nemesis]`nversion=1.0`ntype=install`npath=packages/$NemesisPkgId.zip`n"

Copy-FileNormalizedLf (Join-Path $Root "README_KO.txt") (Join-Path $NemesisStickStage "README_KO.txt")
$ReadmeIn = [System.IO.File]::ReadAllText((Join-Path $Root "nemesis\README.txt"), [System.Text.Encoding]::UTF8)
$ReadmeOut = $ReadmeIn.
    Replace("@VERSION@", $Version).
    Replace("@PACKAGE_ID@", $NemesisPkgId)
Write-Utf8Lf (Join-Path $NemesisStickStage "README.txt") $ReadmeOut

$NemesisZip = Join-Path $DistDir "$ModId-$Version-nemesis.zip"
Create-ForwardSlashZip $NemesisStickStage $NemesisZip

# 9. Verification assertions
Write-Host "[Verify Artifacts]" -ForegroundColor Cyan
$XmlDump = & $Aapt dump xmltree $OutApk AndroidManifest.xml | Out-String
if ($LASTEXITCODE -ne 0) { throw "aapt dump xmltree failed" }
foreach ($req in @("MainActivity", "BootReceiver", "ACTION_ACC_STATUS_CHANGED", "GET_TASKS")) {
    if ($XmlDump -notmatch [regex]::Escape($req)) {
        throw "Verification failed: '$req' missing from compiled AndroidManifest.xml"
    }
}
Write-Host "ok  APK manifest checks passed (MainActivity, BootReceiver, ACTION_ACC_STATUS_CHANGED, GET_TASKS)"

$VerifyOut = & $Java -Xmx512M -jar $ApkSignerJar verify --verbose --min-sdk-version 19 $OutApk 2>&1 | Out-String
if ($LASTEXITCODE -ne 0) { throw "APK signature verify failed:`n$VerifyOut" }
if ($VerifyOut -notmatch "Verified using v1 scheme \(JAR signing\): true") {
    throw "APK v1 signature missing:`n$VerifyOut"
}
if ($VerifyOut -notmatch "Verified using v2 scheme \(APK Signature Scheme v2\): false") {
    throw "APK v2 signature must be false for KitKat:`n$VerifyOut"
}
Write-Host "ok  APK signature strictly v1=true, v2=false"

$svcArchive = [System.IO.Compression.ZipFile]::OpenRead($OutSvcJar)
try {
    if ($null -eq $svcArchive.GetEntry("classes.dex")) { throw "svc/auto-pass-svc.jar missing classes.dex" }
    Write-Host "ok  auto-pass-svc.jar: classes.dex present"
} finally {
    $svcArchive.Dispose()
}

# Verify zero HMG-API dependency in NEMESIS.data
$DescCheck = [System.IO.File]::ReadAllText((Join-Path $NemesisStage "NEMESIS.data"), [System.Text.Encoding]::UTF8)
if ($DescCheck -match 'depends="[^"]*hmgapi@') {
    throw "Standalone package must not depend on hmgapi!"
}
if ($DescCheck -notmatch '\[service\.0\]') {
    throw "Standalone package missing [service.0] boot service!"
}
Write-Host "ok  Standalone NEMESIS.data verified (no hmgapi dependency, [service.0] boot present)"

$LfTargets = @(Get-ChildItem $NemesisStage -Recurse -Include "*.sh","NEMESIS.data") +
             @(Get-ChildItem $NemesisStickStage -Recurse -Include "NEMESIS.data","README.txt","README_KO.txt")
foreach ($lfFile in $LfTargets) {
    $bytes = [System.IO.File]::ReadAllBytes($lfFile.FullName)
    if ($bytes -contains 13) { throw "CRLF found in $($lfFile.FullName)" }
}
Write-Host "ok  All scripts and descriptors strictly LF (0 CR bytes)"

foreach ($z in @($NemesisPkgZip, $NemesisZip)) {
    $za = [System.IO.Compression.ZipFile]::OpenRead($z)
    try {
        foreach ($e in $za.Entries) {
            if ($e.FullName.Contains('\')) { throw "Backslash ZIP entry '$($e.FullName)' in $z" }
        }
        Write-Host "ok  ZIP forward-slash entries clean: $(Split-Path -Leaf $z) ($($za.Entries.Count) entries)"
    } finally {
        $za.Dispose()
    }
}

# 10. Host JVM unit tests
$HostTestDir = Join-Path $BuildDir "host-test-classes"
New-Item -ItemType Directory -Force -Path $HostTestDir | Out-Null
$TestSrc = Join-Path $Root "tests\host\AutoPassHostTest.java"
Invoke-Checked $Javac @(
    "--release", "8", "-encoding", "UTF-8", "-Xlint:-options", "-nowarn",
    "-cp", "$AndroidJar;$SvcClasses;$AppClasses",
    "-d", $HostTestDir,
    $TestSrc
) "Compile host unit tests"

Invoke-Checked $Java @("-cp", "$HostTestDir;$SvcClasses;$AppClasses;$AndroidJar", "com.gen5w.autoconsent.svc.AutoPassHostTest") "Run host unit tests"

Write-Host "`nSTANDALONE BUILD SUCCEEDED" -ForegroundColor Green
Write-Host "  NEMESIS Package ZIP : $NemesisPkgZip"
Write-Host "  NEMESIS USB ZIP     : $NemesisZip"
