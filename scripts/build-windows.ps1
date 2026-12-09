param(
    [string]$Jdk = "C:\Users\SJ\.jdks\openjdk-26"
)

$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent $PSScriptRoot
$Build = Join-Path $Root "build\windows"
$Classes = Join-Path $Build "classes"
$AppInput = Join-Path $Build "app"
$Runtime = Join-Path $Build "runtime"
$Dist = Join-Path $Root "dist"
$Stage = Join-Path $Dist "MC-Tunnel-Windows"
$Jar = Join-Path $Jdk "bin\jar.exe"
$Javac = Join-Path $Jdk "bin\javac.exe"
$JLink = Join-Path $Jdk "bin\jlink.exe"
$Csc = "C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe"
$Icon = Join-Path $Root "windows\icon.ico"

foreach ($tool in @($Jar, $Javac, $JLink, $Csc, $Icon)) {
    if (-not (Test-Path $tool)) { throw "Missing build tool: $tool" }
}
if (Test-Path $Build) { Remove-Item $Build -Recurse -Force }
New-Item -ItemType Directory -Force -Path $Classes, $AppInput, $Dist | Out-Null

Write-Host "[1/5] javac"
$sources = @()
$sources += Get-ChildItem (Join-Path $Root "shared\src") -Recurse -Filter "*.java" | ForEach-Object { $_.FullName }
$sources += Get-ChildItem (Join-Path $Root "windows\src") -Recurse -Filter "*.java" | ForEach-Object { $_.FullName }
& $Javac --release 17 -encoding UTF-8 -d $Classes $sources
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Write-Host "[2/5] jar"
$jarPath = Join-Path $AppInput "mc-tunnel.jar"
& $Jar --create --file $jarPath --main-class io.udp2tcp.win.WindowsApp -C $Classes .
if ($LASTEXITCODE -ne 0) { throw "jar failed" }

Write-Host "[3/5] jlink runtime"
& $JLink --add-modules java.base,java.desktop,java.logging,java.naming,jdk.crypto.ec,jdk.crypto.cryptoki `
    --strip-debug --no-header-files --no-man-pages --compress=zip-6 --output $Runtime
if ($LASTEXITCODE -ne 0) { throw "jlink failed" }

Write-Host "[4/5] stage + native launcher"
if (Test-Path $Stage) { Remove-Item $Stage -Recurse -Force }
New-Item -ItemType Directory -Force -Path (Join-Path $Stage "app") | Out-Null
Copy-Item $jarPath (Join-Path $Stage "app\mc-tunnel.jar")
Copy-Item $Runtime (Join-Path $Stage "runtime") -Recurse
Copy-Item (Join-Path $Root "windows\README-Windows.txt") (Join-Path $Stage "README-Windows.txt")
Copy-Item (Join-Path $Root "windows\Start-MC-Tunnel.bat") (Join-Path $Stage "Start-MC-Tunnel.bat")
& $Csc /nologo /target:winexe /platform:x64 /optimize+ /codepage:65001 `
    /win32icon:$Icon /out:"$(Join-Path $Stage 'MC-Tunnel.exe')" `
    (Join-Path $Root "windows\Launcher.cs")
if ($LASTEXITCODE -ne 0) { throw "csc failed" }

Write-Host "[5/5] zip"
$zip = Join-Path $Dist "MC-Tunnel-Windows-x64.zip"
if (Test-Path $zip) { Remove-Item $zip -Force }
Compress-Archive -Path $Stage -DestinationPath $zip -CompressionLevel Optimal
$size = (Get-ChildItem $Stage -Recurse -File | Measure-Object Length -Sum).Sum
Write-Host ("EXE: " + (Join-Path $Stage "MC-Tunnel.exe"))
Write-Host ("ZIP: " + $zip + " (" + [math]::Round($size / 1MB, 1) + " MB uncompressed)")
