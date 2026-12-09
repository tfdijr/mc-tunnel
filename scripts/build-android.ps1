param(
    [string]$Jdk = "C:\Users\SJ\.jdks\openjdk-26",
    [string]$AndroidHome = "F:\1\1111\tools\android"
)

$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent $PSScriptRoot
$AndroidProject = Join-Path $Root "android"
$Shared = Join-Path $Root "shared\src"
$Build = Join-Path $Root "build\android"
$Dist = Join-Path $Root "dist"
$Platform = Join-Path $AndroidHome "platforms\android-35"
$BuildTools = Join-Path $AndroidHome "build-tools\35.0.1"
$AndroidJar = Join-Path $Platform "android.jar"
$Aapt2 = Join-Path $BuildTools "aapt2.exe"
$D8 = Join-Path $BuildTools "d8.bat"
$ZipAlign = Join-Path $BuildTools "zipalign.exe"
$ApkSigner = Join-Path $BuildTools "apksigner.bat"
$Javac = Join-Path $Jdk "bin\javac.exe"
$Jar = Join-Path $Jdk "bin\jar.exe"
$Keytool = Join-Path $Jdk "bin\keytool.exe"

foreach ($tool in @($Javac, $Jar, $Keytool, $Aapt2, $D8, $ZipAlign, $ApkSigner, $AndroidJar)) {
    if (-not (Test-Path $tool)) {
        throw "Missing build tool: $tool"
    }
}

if (Test-Path $Build) { Remove-Item $Build -Recurse -Force }
New-Item -ItemType Directory -Force -Path $Build, (Join-Path $Build "gen"),
    (Join-Path $Build "classes"), (Join-Path $Build "dex"), $Dist | Out-Null

Write-Host "[1/7] aapt2 compile"
& $Aapt2 compile --dir (Join-Path $AndroidProject "res") -o (Join-Path $Build "res.zip")
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

Write-Host "[2/7] aapt2 link"
& $Aapt2 link -o (Join-Path $Build "base.apk") `
    -I $AndroidJar `
    --manifest (Join-Path $AndroidProject "AndroidManifest.xml") `
    -R (Join-Path $Build "res.zip") `
    --java (Join-Path $Build "gen") `
    --min-sdk-version 24 --target-sdk-version 35 `
    --version-code 1 --version-name 1.0.0 `
    --auto-add-overlay
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

Write-Host "[3/7] javac"
$sources = @()
$sources += Get-ChildItem $Shared -Recurse -Filter "*.java" | ForEach-Object { $_.FullName }
$sources += Get-ChildItem (Join-Path $AndroidProject "src") -Recurse -Filter "*.java" | ForEach-Object { $_.FullName }
$sources += Get-ChildItem (Join-Path $Build "gen") -Recurse -Filter "*.java" | ForEach-Object { $_.FullName }
& $Javac --release 11 -encoding UTF-8 -cp $AndroidJar -d (Join-Path $Build "classes") $sources
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Write-Host "[4/7] d8"
& $Jar cf (Join-Path $Build "classes.jar") -C (Join-Path $Build "classes") .
if ($LASTEXITCODE -ne 0) { throw "jar failed" }
& $D8 --lib $AndroidJar --min-api 24 --output (Join-Path $Build "dex") (Join-Path $Build "classes.jar")
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

Write-Host "[5/7] package dex"
Copy-Item (Join-Path $Build "base.apk") (Join-Path $Build "unsigned.apk") -Force
& $Jar uf (Join-Path $Build "unsigned.apk") -C (Join-Path $Build "dex") classes.dex
if ($LASTEXITCODE -ne 0) { throw "package dex failed" }

Write-Host "[6/7] zipalign + sign"
& $ZipAlign -f -p 4 (Join-Path $Build "unsigned.apk") (Join-Path $Build "aligned.apk")
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }
$keystore = Join-Path $Root "build\mc-tunnel-debug.keystore"
if (-not (Test-Path $keystore)) {
    & $Keytool -genkeypair -keystore $keystore -alias mctunnel `
        -storepass mctunnel123 -keypass mctunnel123 `
        -keyalg RSA -keysize 2048 -validity 10000 `
        -dname "CN=MC Tunnel, OU=Local, O=Local, L=Local, ST=Local, C=CN"
    if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
}
$apk = Join-Path $Dist "MC-Tunnel-Android.apk"
& $ApkSigner sign --ks $keystore --ks-pass pass:mctunnel123 --key-pass pass:mctunnel123 `
    --out $apk (Join-Path $Build "aligned.apk")
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }

Write-Host "[7/7] verify"
& $ApkSigner verify --print-certs $apk
& $Aapt2 dump badging $apk | Select-Object -First 8
Write-Host "APK: $apk"
