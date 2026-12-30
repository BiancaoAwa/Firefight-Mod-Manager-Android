# Offline checks: compile the manager sources against android.jar and run the JVM cases
# (PureTest: order helpers and the mod.txt tree scan; ModPackTest: the mod package reader
# and installZip). Usage: pwsh -File core/tools/test/run.ps1 [-JdkHome <dir>] [-AndroidJar <jar>]
param([string]$Root, [string]$JdkHome = "", [string]$AndroidJar = "")
$ErrorActionPreference = "Continue"

. "$PSScriptRoot\..\common.ps1"

$core = if ($Root) { $Root } else { $CoreDir }
$tw = $PSScriptRoot
$out = Join-Path $core "build\test-classes"
$stubOut = Join-Path $core "build\test-stub"
$tmp = Join-Path $core "build\test-tmp"

if (-not $JdkHome) { $JdkHome = Resolve-JdkHome "" }
if (-not $JdkHome) { "JDK not found (javac required); pass -JdkHome <dir>"; exit 3 }
if (-not $AndroidJar) {
    $sdk = Resolve-AndroidSdk ""
    if ($sdk) { $AndroidJar = Resolve-PlatformJar $sdk }
}
if (-not $AndroidJar -or -not (Test-Path $AndroidJar)) { "android.jar not found: $AndroidJar"; exit 3 }
Remove-Item -Recurse -Force $out, $stubOut, $tmp -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path $out, $stubOut, $tmp | Out-Null

"=== javac stub ==="
& "$JdkHome\bin\javac.exe" --release 8 -Xlint:-options -nowarn -cp "$AndroidJar" -d $stubOut "$core\stub\org\libsdl\app\SDLActivity.java"
if ($LASTEXITCODE -ne 0) { "javac stub failed"; exit 1 }

"=== javac sources + cases ==="
$srcs = @()
Get-ChildItem "$core\src" -Recurse -Filter *.java | ForEach-Object { $srcs += $_.FullName }
$srcs += "$tw\PureTest.java"
$srcs += "$tw\ModPackTest.java"
& "$JdkHome\bin\javac.exe" --release 8 -Xlint:-options -nowarn -cp "$AndroidJar;$stubOut" -d $out @srcs
if ($LASTEXITCODE -ne 0) { "javac failed"; exit 1 }

"=== PureTest ==="
& "$JdkHome\bin\java.exe" -cp "$out;$AndroidJar;$stubOut" com.windowsgames.firefight.PureTest $tmp
$code1 = $LASTEXITCODE

"=== ModPackTest ==="
& "$JdkHome\bin\java.exe" -cp "$out;$AndroidJar;$stubOut" com.windowsgames.firefight.ModPackTest
$code2 = $LASTEXITCODE

if ($code1 -eq 0 -and $code2 -eq 0) { "RESULT: PASS" } else { "RESULT: FAIL" }
if ($code1 -ne 0) { exit $code1 }
exit $code2
