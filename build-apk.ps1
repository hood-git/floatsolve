param(
    [ValidatePattern('^[0-9]+\.[0-9]+\.[0-9]+$')][string]$VersionName = "1.2.7",
    [ValidateRange(1,2100000000)][int]$VersionCode = 10,
    [string]$OutputDir = ""
)

$ErrorActionPreference = "Stop"
$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $scriptDir
if (-not $OutputDir) { $OutputDir = Join-Path $scriptDir "dist" }
if (-not (Test-Path $OutputDir)) { New-Item -ItemType Directory -Path $OutputDir | Out-Null }
$OutputDir = (Resolve-Path $OutputDir).Path

function Fail-IfLastExit([string]$Step) {
    if ($LASTEXITCODE -ne 0) { throw "$Step failed with exit code $LASTEXITCODE" }
}

# --- Locate JDK ---------------------------------------------------------------
$javaHome = $env:JAVA_HOME
$jdkCandidates = @(
    $javaHome,
    "C:\Program Files\Android\Android Studio\jbr",
    "C:\Program Files\Android\Android Studio\jre",
    "C:\Program Files\Java\jdk-21",
    "C:\Program Files\Java\jdk-17"
)
$resolvedJdk = $null
foreach ($candidate in $jdkCandidates) {
    if ($candidate -and (Test-Path (Join-Path $candidate "bin\javac.exe"))) {
        $resolvedJdk = $candidate
        break
    }
}
if (-not $resolvedJdk) { throw "JDK not found. Set JAVA_HOME to a JDK 17 or 21 installation." }
$env:JAVA_HOME = $resolvedJdk
$env:Path = (Join-Path $resolvedJdk "bin") + ";" + $env:Path
$javac = Join-Path $resolvedJdk "bin\javac.exe"
$jarTool = Join-Path $resolvedJdk "bin\jar.exe"
Write-Host "JDK: $resolvedJdk"

# --- Locate Android SDK -------------------------------------------------------
$sdk = $env:ANDROID_HOME
if (-not $sdk) { $sdk = $env:ANDROID_SDK_ROOT }
if (-not $sdk) { $sdk = Join-Path $env:LOCALAPPDATA "Android\Sdk" }
if (-not (Test-Path $sdk)) { throw "Android SDK not found. Set ANDROID_HOME." }

$buildToolsDir = Get-ChildItem (Join-Path $sdk "build-tools") -Directory |
    Sort-Object { [version]$_.Name } -Descending | Select-Object -First 1
if (-not $buildToolsDir) { throw "Android build-tools not found under $sdk" }
$bt = $buildToolsDir.FullName
$aapt2 = Join-Path $bt "aapt2.exe"
$d8 = Join-Path $bt "d8.bat"
$zipalign = Join-Path $bt "zipalign.exe"
$apksigner = Join-Path $bt "apksigner.bat"
foreach ($tool in @($aapt2, $d8, $zipalign, $apksigner)) {
    if (-not (Test-Path $tool)) { throw "Missing build tool: $tool" }
}

$platformDir = Get-ChildItem (Join-Path $sdk "platforms") -Directory |
    Where-Object { Test-Path (Join-Path $_.FullName "android.jar") } |
    Sort-Object Name -Descending | Select-Object -First 1
if (-not $platformDir) { throw "Android platform android.jar not found under $sdk\platforms" }
$androidJar = Join-Path $platformDir.FullName "android.jar"
Write-Host "Build tools: $bt"
Write-Host "Platform jar: $androidJar"

# --- Clean build directory ----------------------------------------------------
$buildDir = Join-Path $scriptDir ("build/" + [guid]::NewGuid().ToString("N"))

New-Item -ItemType Directory -Path $buildDir | Out-Null
$genDir = Join-Path $buildDir "gen"
$classDir = Join-Path $buildDir "classes"
$dexDir = Join-Path $buildDir "dex"
New-Item -ItemType Directory -Path $genDir, $classDir, $dexDir | Out-Null

# --- Compile and link resources ----------------------------------------------
Write-Host "[1/6] Compiling resources..."
$resZip = Join-Path $buildDir "res.zip"
& $aapt2 compile --dir "res" -o $resZip
Fail-IfLastExit "aapt2 compile"

Write-Host "[2/6] Linking resources..."
$baseApk = Join-Path $buildDir "base.apk"
& $aapt2 link -o $baseApk -I $androidJar --manifest "AndroidManifest.xml" --java $genDir `
    --min-sdk-version 26 --target-sdk-version 34 --version-code $VersionCode --version-name $VersionName `
    --auto-add-overlay $resZip
Fail-IfLastExit "aapt2 link"

# --- Compile Java -------------------------------------------------------------
Write-Host "[3/6] Compiling Java sources..."
@"
package com.mcode.floatsolve;
final class BuildVersion {
    static final String NAME = "$VersionName";
    static final int CODE = $VersionCode;
}
"@ | Set-Content -Path (Join-Path $genDir "BuildVersion.java") -Encoding utf8NoBOM
$sourceFiles = @()
$sourceFiles += Get-ChildItem (Join-Path $scriptDir "java") -Recurse -Filter "*.java" | ForEach-Object { $_.FullName }
$sourceFiles += Get-ChildItem $genDir -Recurse -Filter "*.java" | ForEach-Object { $_.FullName }
$sourcesList = Join-Path $buildDir "sources.txt"
Set-Content -Path $sourcesList -Value ($sourceFiles | ForEach-Object { '"' + $_.Replace("\","/") + '"' }) -Encoding utf8NoBOM
& $javac -encoding UTF-8 --release 11 -classpath $androidJar -d $classDir "@$sourcesList"
Fail-IfLastExit "javac"
# --- Dex ----------------------------------------------------------------------
Write-Host "[4/6] Converting bytecode to dex..."
$classFiles = @()
$classFiles += Get-ChildItem $classDir -Recurse -Filter "*.class" | ForEach-Object { $_.FullName }
$d8List = Join-Path $buildDir "d8-inputs.txt"
Set-Content -Path $d8List -Value $classFiles -Encoding utf8NoBOM
& $d8 --release --min-api 26 --lib $androidJar --output $dexDir "@$d8List"
Fail-IfLastExit "d8"
$dexFile = Join-Path $dexDir "classes.dex"
if (-not (Test-Path $dexFile)) { throw "classes.dex was not produced" }

# --- Package, align, sign -----------------------------------------------------
Write-Host "[5/6] Packaging and signing..."
$unalignedApk = Join-Path $buildDir "unaligned.apk"
Copy-Item $baseApk $unalignedApk
& $jarTool --update --file $unalignedApk -C $dexDir "classes.dex" -C $scriptDir assets
Fail-IfLastExit "jar update"
$alignedApk = Join-Path $buildDir "aligned.apk"
& $zipalign -f -p 4 $unalignedApk $alignedApk
Fail-IfLastExit "zipalign"


$keystore = $env:FLOATSOLVE_KEYSTORE
if (!$keystore -or !(Test-Path -LiteralPath $keystore) -or !$env:FLOATSOLVE_STORE_PASS) {
    throw "Supply FLOATSOLVE_KEYSTORE and FLOATSOLVE_STORE_PASS to sign the APK."
}
if (!$env:FLOATSOLVE_KEY_PASS) { $env:FLOATSOLVE_KEY_PASS = $env:FLOATSOLVE_STORE_PASS }
$outApk = Join-Path $OutputDir ("floatsolve-" + $VersionName + ".apk")
& $apksigner sign --ks $keystore --ks-key-alias floatsolve --ks-pass env:FLOATSOLVE_STORE_PASS `
    --key-pass env:FLOATSOLVE_KEY_PASS --v4-signing-enabled false --out $outApk $alignedApk
Fail-IfLastExit "apksigner sign"
Write-Host "[6/6] Verifying..."
& $apksigner verify --print-certs $outApk
Fail-IfLastExit "apksigner verify"
Write-Host "APK: $outApk"
Write-Host "SHA256:" (Get-FileHash $outApk).Hash
