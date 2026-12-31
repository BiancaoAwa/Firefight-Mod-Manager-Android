# Deploying the mod manager into a Firefight APK

**English** | [中文](../zh-CN/deploy.md)

This document is for anyone who has this source tree and wants to put it into their own
Firefight APK. The whole flow is two PowerShell commands: first decode the game APK
into a worktree and patch it, then build a new APK.

If you would rather do the injection on the phone, without a PC toolchain, see
[Injecting the mod manager with MT Manager (MCP)](deploy-mt-mcp.md).

---

## 1. What the manager is

The manager is a set of pure-Java Android UI code (`core/src/com/windowsgames/firefight/`)
appended to the Firefight APK as an **extra dex**, providing three Activities:

| Component | Role |
| --- | --- |
| `ModGateActivity` | **Launcher gate** (the desktop entry). A plain Activity that loads no `.so`; `Takeover` decides whether it opens the manager or starts the game directly. `startGame()` (called by the manager's "Start game") lives here |
| `MyGame` (game's own) | The game's original `SDLActivity` entry, kept untouched by the patch (`exported="false"` in the manifest). It is started only after the gate lets through or "Start game" is pressed — only then are `SDL2*` and `libmain.so` loaded |
| `ModManagerActivity` | The main manager screen: the Mods / Maps / About tabs, with a title bar that can switch the UI language and "Start game" (starts the game directly; the `.so` is loaded for the first time at that point) |
| `ModImportActivity` | Receives `.zip` files from a file manager or another app's "open with", and imports the mod package |

It does not change game logic; it borrows the game's package name and sandbox:

* **It must use the same package name and the same signature**, because the player installs
  "game + manager" as a single app: saves, the mod directory and permissions all belong to
  that app. The right approach is therefore to patch the manager into **your own modded
  Firefight APK**, not to build a new app from scratch.
* The manager needs to read and write the mod/map directories; `patch_worktree.py` adds
  `MANAGE_EXTERNAL_STORAGE` (plus `READ_EXTERNAL_STORAGE` / `WRITE_EXTERNAL_STORAGE` for
  Android 10 and older) to the manifest when the game does not declare them.

---

## 2. What you need

### 2.1 Input

* **Your own Firefight APK** (your modded build, or a newer stock APK). How to tell: it must
  decode into `smali/com/windowsgames/firefight/` and an `assets/` directory, with package
  name `com.windowsgames.firefight`. This project was built against `Sean's 13.4.1.APK`
  (203 MB, `versionCode 13410`); the older 13.2.0 Mod v35 package patches the same way.
* **The maps** (13.4.1 only). `Sean's 13.4.1.APK` is a base package: `assets/` holds only
  `Data`, `Images`, `Sounds` and `dexopt`, no `Maps`, and the game stops at
  "The map package: ASTM can't be found". Point `-MapsDir` at the `Maps` directory of the PC
  (Steam) Firefight install of the same version; its 36 map folders are copied to
  `work/v1341/assets/Maps/` and packed into the APK.
* Note: do **not** use the unmodded original package as input, otherwise the mod content you
  worked on will not be inside (the 13.4.1 base has no mod content of its own; the manager
  adds only the sample mods).

### 2.2 Toolchain

| Tool | Version | Purpose | How the script finds it |
| --- | --- | --- | --- |
| JDK | 17+ (25 used in development) | `javac` to compile the manager, `keytool` for signing, running apktool | `-JdkHome` or `JAVA_HOME` |
| Android SDK · platforms | containing `android.jar` (android-36.1 used in development) | `-cp`/`--lib` at compile time | `-AndroidSdk`, `ANDROID_HOME`, `ANDROID_SDK_ROOT`, default `%LOCALAPPDATA%\Android\Sdk` |
| Android SDK · build-tools | containing `d8.bat`, `zipalign.exe`, `apksigner.bat`, `aapt2.exe` (36.1.0 used in development) | dex conversion, alignment, signing, verification | same, highest version wins |
| Python | 3.8+ | generating localisation resources, injecting the dex, verifying the APK | `-Python` or `python` on PATH |
| apktool | 3.x jar | decoding / rebuilding the game | `-ApktoolJar`, `APKTOOL_JAR`, `core\tools\apktool.jar`, or an automatic search in `Downloads` |

You do not need to prepare the framework file apktool needs: the script extracts the bundled
`prebuilt/android-framework.jar` from the apktool jar, stores it as `core/framework/1.apk`
and passes it to `apktool -p`. (This framework file matches the one in the official apktool
release, SHA-256
`5DD984016ED5A5EB0EEF866E2C6E8CD352E1427828EC23ADB18005CF5648F3D7`, 4,488,013 bytes.)

You do not need to prepare a signing keystore either. Without `-Keystore` the script signs with
the public AOSP testkey shipped in the repository (`core/keystore/testkey.jks`, alias and
password both `testkey`, the same key the official Firefight mod packager uses); if that file
is absent it falls back to `keytool` creating an `androiddebugkey` (password `android`) at
`core/keystore/debug.keystore`. Both are test signatures only — use your own certificate
(`-Keystore` / `-KsPass` / `-KeyAlias` / `-KeyPass`) to publish.

### 2.3 Disk and system

* **3.5 GB or more of free disk space**: the worktree is about 340 MB (roughly 830 MB after
  the 36 maps are copied in), the build intermediates (unsigned/aligned/signed) about 2 GB,
  and the output package about 690 MB.
* Windows with PowerShell (`pwsh` 7 or Windows PowerShell 5.1; the examples use `pwsh`,
  replace it with `powershell` on 5.1). The scripts are PowerShell; porting them to
  Linux/macOS is up to you.

---

## 3. Three steps

Open PowerShell in the repository root:

```powershell
# 0) allow local script execution (for this session only)
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass -Force

# 1) decode the game + patch (2-4 minutes)
pwsh -File core/tools/prepare_work.ps1 -GameApk "D:\APK\Sean's 13.4.1.APK" `
    -MapsDir "D:\Program Files (x86)\Steam\steamapps\common\Firefight\Maps"

# 2) compile the manager and produce the package (5-10 minutes; rebuilding 600 MB+ with apktool is slow)
pwsh -File core/tools/build.ps1

# 3) static verification (optional but strongly recommended)
pwsh -File core/tools/verify_apk.ps1
```

Artifact: `out/Firefight-Mod-Manager-13.4.1-mgr0.2.0.apk` (about 690 MB with all 36 maps).

Install it on a device:

```powershell
adb install -r out\Firefight-Mod-Manager-13.4.1-mgr0.2.0.apk
```

If the device already has an app with the same package name but a different signature,
`adb install -r` reports `INSTALL_FAILED_UPDATE_INCOMPATIBLE`; uninstall the old package
first (this loses saves, back them up):

```powershell
adb uninstall com.windowsgames.firefight
```

---

## 4. What each command does

### 4.1 `prepare_work.ps1`

1. Resolves the toolchain and prepares `core/framework/1.apk`.
2. `apktool d -f -p core/framework -o core/work/v1341 <your APK>`; the decode log goes to
   `core/logs/decode.log`.
3. Runs `core/tools/patch_worktree.py`, which performs four idempotent patches:
   * **Register the gate and the two manager Activities**: rename the original `MyGame` launcher
     entry in `AndroidManifest.xml` to `ModGateActivity` (keeping `MAIN`/`LAUNCHER`), keep the
     game's `MyGame` as a separate `exported="false"` `<activity>`, and insert
     `ModManagerActivity` (`exported=false`) and `ModImportActivity` (`exported=true` with
     `VIEW application/zip`, `VIEW application/x-zip-compressed`, `SEND application/zip`, plus
     the `.ffmod` / `.ffmods` name filters). Running it again does not insert a second copy.
   * **Keep jpg assets stored**: add `jpg` to `doNotCompress` in `apktool.yml`. The 13.4.1
     base APK has no jpg asset, so apktool would otherwise deflate the 993 map tiles.
   * **Add the sample mods**: `core/assets/Mod/` -> `work/v1341/assets/Mod/`.
   * **Keep the game's `MyGame.smali`**: the original entry class is no longer replaced or
     deleted; an earlier manager version deleted it, so it is restored from
     `core/backup/MyGame.smali.orig` to `smali/com/windowsgames/firefight/MyGame.smali`.
4. With `-MapsDir <dir>`, copies `<dir>\*` (one folder per map code) to
   `work/v1341/assets/Maps/`. An existing `assets/Maps` is overwritten file by file.
5. Self-check: prints whether the gate, both manager Activities, the game's `MyGame` and its
   smali are in place; fails otherwise.
   gone, and exits with an error if not.

`-Force` deletes an existing worktree and starts over; `-SkipPatch` only decodes without
patching (for when you edit the worktree by hand).

### 4.2 `build.ps1` (7 steps)

| Step | What it does | Key point |
| --- | --- | --- |
| [1/7] | `gen_l10n.py` generates `res/values*/ffm_strings.xml` | 28 languages + default English; also validates that every `t("key")` used in Java is defined |
| [2/7] | Runs `patch_worktree.py` again | Idempotent: manifest gate / restore `MyGame.smali` / assets |
| [3/7] | `javac --release 8` compiles all of `core/src` -> `jar` | Prints the class count; no `SDLActivity` compile stub any more |
| [4/7] | `d8 --min-api 24 --release` produces `classes.dex` | |
| [5/7] | `apktool b -p core/framework -o core/build/unsigned.apk core/work/v1341` | Log at `core/logs/build-apktool.log` |
| [6/7] | `inject_dex.py` appends `classes.dex` to the APK as **`classes4.dex`** | Append-only: existing dex and `.so` entries are never rewritten, which keeps the huge `.so` entries `stored` (uncompressed) |
| [7/7] | `zipalign -f -p 4` + `apksigner sign` (v1+v2) | `-NoSign` stops before signing to leave an unsigned package |

The build script deliberately does **not** set `$ErrorActionPreference = "Stop"`:
`javac`/`d8`/`apksigner` write warnings to stderr, and in Stop mode PowerShell treats a
native command's stderr as a terminating error. Every step checks `$LASTEXITCODE`
explicitly.

---

## 5. What the manager adds to the APK (verify it yourself)

`pwsh -File core/tools/verify_apk.ps1` checks all of this automatically (G1-G9 must all be 0
to pass):

* `classes4.dex` exists and the original dex / `.so` entries were not rewritten (`.so` is
  still `stored`);
* `AndroidManifest.xml` contains `ModGateActivity` (the launcher entry), `MyGame`
  (`exported=false`), `ModManagerActivity`, `ModImportActivity`; the injected `classes4.dex`
  does not contain `MyGame` (no shadowing of the game's own class);
* `res` contains the manager strings such as `ffm_mm_*`, and the Chinese/Japanese
  translations can be found (`自定义地图`, `カスタムマップ`);
* `zipalign` and `apksigner` validation passes, package `com.windowsgames.firefight`,
  `versionCode 13410`.

---

## 6. Common problems

**It will not install / signature conflict.** The game you have and the package you are
installing were signed with different keys. Uninstall the old package on the device first, or
sign your package with the same certificate (`-Keystore`).

**Launching lands in the manager right away.** That is the intended behaviour: the icon opens
`ModGateActivity` (no `.so` loaded yet), which starts the manager; "Start game" in the title bar
(or Back on the list page) starts the game's own `MyGame` — the first time `libmain.so` is
loaded, reading the final `Mod/`. No restart confirmation, no process kill.

**Launching goes straight into the game without the manager.** That is a safe boot: the previous
takeover never became ready (the manager failed to start / the process was killed), or the last
session died while the manager was on screen. This launch skips the manager and the next launch
tries the takeover again. The reason is in `Download/Firefight-Mod-Manager/<package>/log_*.txt`
(search for `boot decision` and `FATAL`).

**The game stops at "The map package: ASTM can't be found".** The 13.4.1 base APK ships
without `assets/Maps`. Re-run `prepare_work.ps1` with `-MapsDir` pointing at the PC (Steam)
Firefight `Maps` directory, then rebuild.

**No mods/maps in the manager.** The manager reads the mod directory inside the game sandbox
and only lists *installed* custom mods and maps; with no custom content the list is empty and
shows a placeholder. Put something there first, using the game's own import or the manager's
"Import mod".

**Android 11+ and the manager cannot read/write external directories.** The patched manifest
declares `MANAGE_EXTERNAL_STORAGE`, so the "All files access" toggle is available; the manager
opens that system page on its first start, and "About -> Permissions" in the manager jumps to
it again.

**apktool reports `Could not create framework directory: C:\Users\<you>\AppData\Local\apktool\framework`.**
It wants to write the default framework directory but has no permission. This project's
scripts always pass `-p core/framework` and never touch that directory.

**Not enough disk / only want an unsigned package.** `pwsh -File core/tools/build.ps1 -NoSign`.

---

## 7. Rolling back

The manager does not modify the original APK's dex or resources; all changes live in the
worktree. To go back:

```powershell
# reinstall your own original APK
adb install -r "D:\APK\Sean's 13.4.1.APK"
# or wipe everything
Remove-Item -Recurse -Force core\work, core\build, out
```

`core/backup/MyGame.smali.orig` holds the replaced old entry-point smali, for when you need
to restore the worktree by hand.
