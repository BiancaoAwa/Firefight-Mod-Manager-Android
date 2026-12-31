# Offline checks: compile the manager sources against android.jar and run the JVM cases
# (PureTest: order helpers and the mod.txt tree scan; ModPackTest: the mod package reader
# and installZip; TakeoverTest: the launch takeover markers and boot decision table). Usage: pwsh -File core/tools/test/run.ps1 [-JdkHome <dir>] [-AndroidJar <jar>]
param([string]$Root, [string]$JdkHome = "", [string]$AndroidJar = "")
$ErrorActionPreference = "Continue"

. "$PSScriptRoot\..\common.ps1"

$core = if ($Root) { $Root } else { $CoreDir }
$tw = $PSScriptRoot
$out = Join-Path $core "build\test-classes"
$tmp = Join-Path $core "build\test-tmp"

if (-not $JdkHome) { $JdkHome = Resolve-JdkHome "" }
if (-not $JdkHome) { "JDK not found (javac required); pass -JdkHome <dir>"; exit 3 }
if (-not $AndroidJar) {
    $sdk = Resolve-AndroidSdk ""
    if ($sdk) { $AndroidJar = Resolve-PlatformJar $sdk }
}
if (-not $AndroidJar -or -not (Test-Path $AndroidJar)) { "android.jar not found: $AndroidJar"; exit 3 }
Remove-Item -Recurse -Force $out, $tmp -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path $out, $tmp | Out-Null

"=== javac sources + cases ==="
$srcs = @()
Get-ChildItem "$core\src" -Recurse -Filter *.java | ForEach-Object { $srcs += $_.FullName }
$srcs += "$tw\PureTest.java"
$srcs += "$tw\ModPackTest.java"
$srcs += "$tw\TakeoverTest.java"
& "$JdkHome\bin\javac.exe" --release 8 -Xlint:-options -nowarn -cp "$AndroidJar" -d $out @srcs
if ($LASTEXITCODE -ne 0) { "javac failed"; exit 1 }

"=== PureTest ==="
& "$JdkHome\bin\java.exe" -cp "$out;$AndroidJar" com.windowsgames.firefight.PureTest $tmp
$code1 = $LASTEXITCODE

"=== ModPackTest ==="
& "$JdkHome\bin\java.exe" -cp "$out;$AndroidJar" com.windowsgames.firefight.ModPackTest
$code2 = $LASTEXITCODE

"=== TakeoverTest ==="
& "$JdkHome\bin\java.exe" -cp "$out;$AndroidJar" com.windowsgames.firefight.TakeoverTest $tmp
$code3 = $LASTEXITCODE

if ($code1 -eq 0 -and $code2 -eq 0 -and $code3 -eq 0) { "RESULT: PASS" } else { "RESULT: FAIL" }
if ($code1 -ne 0) { exit $code1 }
if ($code2 -ne 0) { exit $code2 }
exit $code3
