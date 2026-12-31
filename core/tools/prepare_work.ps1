# Decode the game APK into core/work/v1341 and patch it.

[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$GameApk,
    [string]$JdkHome = "",
    [string]$ApktoolJar = "",
    [string]$Python = "",
    [string]$MapsDir = "",
    [switch]$Force,
    [switch]$SkipPatch
)

. "$PSScriptRoot\common.ps1"

foreach ($d in @($LogDir, $BakDir, (Join-Path $CoreDir "work"))) {
    New-Item -ItemType Directory -Force -Path $d | Out-Null
}

Write-Step "[0/4] checking the toolchain"
if (-not (Test-Path $GameApk)) { Fail "game-apk" "Firefight APK not found: $GameApk" }
$jdk = Resolve-JdkHome $JdkHome
if (-not $jdk) { Fail "jdk" "JDK not found. Install JDK 17+ or pass -JdkHome." }
$env:JAVA_HOME = $jdk
$apktool = Resolve-Apktool $ApktoolJar
if (-not $apktool) { Fail "apktool" "apktool jar not found. Put it in core/tools/apktool.jar or pass -ApktoolJar." }
$py = Resolve-Python $Python
if (-not $py) { Fail "python" "python not found. Install Python 3 or pass -Python <interpreter path>." }
Write-Output "  JDK     : $jdk"
Write-Output "  apktool : $apktool"
Write-Output "  python  : $py"
Write-Output "  input APK: $GameApk ($([math]::Round((Get-Item $GameApk).Length/1MB,1)) MB)"

if (-not (Ensure-Framework $apktool $FrameDir)) { Fail "framework" "Preparing the framework file failed (see the message above)." }

Write-Step "[1/4] decoding into $WorkTree"
if (Test-Path $WorkTree) {
    if (-not $Force) {
Fail "exists" "Worktree already exists: $WorkTree ; add -Force to regenerate it (it is deleted first)."
    }
    Remove-Item -Recurse -Force $WorkTree
}
$decodeLog = Join-Path $LogDir "decode.log"
& "$jdk\bin\java.exe" -Xmx4g -jar $apktool d -f -p "$FrameDir" -o $WorkTree $GameApk *> $decodeLog
if ($LASTEXITCODE -ne 0) { Get-Content $decodeLog -Tail 30; Fail "apktool-d" $LASTEXITCODE }
Write-Output "  decode finished, log: $decodeLog"

Write-Step "[2/4] applying the manager patches"
if ($SkipPatch) {
Write-Output "  -SkipPatch: skipped (use this when editing the worktree yourself)"
} else {
    & $py "$ToolsDir\patch_worktree.py" -w $WorkTree -c $CoreDir
    if ($LASTEXITCODE -ne 0) { Fail "patch" $LASTEXITCODE }
}
if ($MapsDir) {
    if (-not (Test-Path (Join-Path $MapsDir "*"))) { Fail "maps" "maps directory is empty or missing: $MapsDir" }
    $mapsDst = Join-Path $WorkTree "assets\Maps"
    New-Item -ItemType Directory -Force -Path $mapsDst | Out-Null
    Copy-Item -Path (Join-Path $MapsDir "*") -Destination $mapsDst -Recurse -Force
    $mf = @(Get-ChildItem $mapsDst -Recurse -File)
    Write-Output "  maps: copied $((Get-ChildItem $mapsDst -Directory).Count) maps ($($mf.Count) files, $([math]::Round(($mf | Measure-Object Length -Sum).Sum/1MB,1)) MB) to assets/Maps"
}

Write-Step "[3/4] self check"
$manifest = Join-Path $WorkTree "AndroidManifest.xml"
$okManifest = (Select-String -Path $manifest -Pattern "ModManagerActivity" -Quiet)
$okImport = (Select-String -Path $manifest -Pattern "ModImportActivity" -Quiet)
$okGate = (Select-String -Path $manifest -Pattern 'android:name="com.windowsgames.firefight.ModGateActivity"' -Quiet)
$okGame = (Select-String -Path $manifest -Pattern 'android:name="com.windowsgames.firefight.MyGame"' -Quiet)
$gameSmali = Get-ChildItem $WorkTree -Recurse -Filter "MyGame.smali" -ErrorAction SilentlyContinue |
            Where-Object { $_.FullName -like "*\smali*" }
$okSmali = [bool]$gameSmali
Write-Output "  ModGateActivity registered    : $okGate"
Write-Output "  ModManagerActivity registered : $okManifest"
Write-Output "  ModImportActivity registered  : $okImport"
Write-Output "  game MyGame activity present  : $okGame"
Write-Output "  game MyGame.smali present     : $okSmali"
if (-not ($okManifest -and $okImport -and $okGate -and $okGame)) { Fail "selfcheck" "the AndroidManifest.xml patch did not take effect" }
if (-not $okSmali) { Fail "selfcheck" "the game's original MyGame.smali is missing from the worktree: $WorkTree" }

Write-Step "[4/4] next step"
Write-Output "  pwsh -File core/tools/build.ps1"
Write-Output "=== PREPARE OK ==="
