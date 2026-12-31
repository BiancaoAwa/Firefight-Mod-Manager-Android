"""Patch a freshly decoded game tree: add ModGateActivity (the launcher gate) and the two manager
activities to AndroidManifest.xml, keep the game's own MyGame SDL activity behind the gate, keep
jpg assets stored (apktool.yml), ship the example mod under assets/Mod and make sure the game's
original MyGame.smali is in place (earlier manager versions replaced it and deleted it; the gate
design keeps it untouched).

Usage: python patch_worktree.py -w <work/v1341> -c <core>"""
import argparse
import io
import os
import shutil
import sys

# Mod packages use the .ffmod (single package) and .ffmods (bundle) extensions, which have no
# registered MIME type on most phones: match the file name instead for content and file URIs.
def _ffm_view_filters(ext):
    out = ""
    for scheme in ("content", "file"):
        out += (
            '            <intent-filter>\n'
            '                <action android:name="android.intent.action.VIEW"/>\n'
            '                <category android:name="android.intent.category.DEFAULT"/>\n'
            '                <data android:host="*" android:mimeType="*/*" android:pathPattern=".*\\.' + ext + '"'
            ' android:scheme="' + scheme + '"/>\n'
            '            </intent-filter>\n')
    return out

FFMOD_FILTERS = _ffm_view_filters("ffmod") + _ffm_view_filters("ffmods")

# 0.2.2: targetSdk 36 opts into predictive back, which bypasses Activity.onBackPressed();
# the manager navigates its pages there, so both activities keep the legacy back dispatch.
MANAGER_ACTIVITIES = (
    '        <activity android:configChanges="keyboardHidden|orientation|screenSize"'
    ' android:enableOnBackInvokedCallback="false"'
    ' android:exported="false" android:label="@string/app_name"'
    ' android:name="com.windowsgames.firefight.ModManagerActivity"'
    ' android:theme="@android:style/Theme.DeviceDefault.NoActionBar"/>\n'
    '        <activity android:configChanges="keyboardHidden|orientation|screenSize"'
    ' android:enableOnBackInvokedCallback="false"'
    ' android:excludeFromRecents="true" android:exported="true"'
    ' android:label="@string/app_name"'
    ' android:name="com.windowsgames.firefight.ModImportActivity"'
    ' android:theme="@android:style/Theme.DeviceDefault.Dialog">\n'
    '            <intent-filter>\n'
    '                <action android:name="android.intent.action.VIEW"/>\n'
    '                <category android:name="android.intent.category.DEFAULT"/>\n'
    '                <data android:mimeType="application/zip"/>\n'
    '            </intent-filter>\n'
    '            <intent-filter>\n'
    '                <action android:name="android.intent.action.VIEW"/>\n'
    '                <category android:name="android.intent.category.DEFAULT"/>\n'
    '                <data android:mimeType="application/x-zip-compressed"/>\n'
    '            </intent-filter>\n'
    '            <intent-filter>\n'
    '                <action android:name="android.intent.action.SEND"/>\n'
    '                <category android:name="android.intent.category.DEFAULT"/>\n'
    '                <data android:mimeType="application/zip"/>\n'
    '            </intent-filter>\n'
    + FFMOD_FILTERS +
    '        </activity>\n')

MYGAME = 'android:name="com.windowsgames.firefight.MyGame"'
GATE = 'android:name="com.windowsgames.firefight.ModGateActivity"'

# 0.3.0 gate design: the LAUNCHER entry becomes ModGateActivity (a plain Activity, no SDL). The
# game's own MyGame (extends SDLActivity) stays as a non-exported activity that only the gate or
# the manager's "start game" button starts, so no .so is loaded before the manager is done.
MYGAME_ACTIVITY = (
    '        <activity android:configChanges="keyboardHidden|orientation|screenSize"'
    ' android:exported="false" android:label="@string/app_name"'
    ' android:name="com.windowsgames.firefight.MyGame"/>\n')

# The manager checks and requests all-files access (Perms.java) and keeps legacy
# external storage for the API levels below Android 11. Without the manifest
# entries the "All files access" toggle in Settings is disabled.
STORAGE_PERMISSIONS = (
    '    <uses-permission android:name="android.permission.MANAGE_EXTERNAL_STORAGE"/>\n'
    '    <uses-permission android:name="android.permission.READ_EXTERNAL_STORAGE"'
    ' android:maxSdkVersion="32"/>\n'
    '    <uses-permission android:name="android.permission.WRITE_EXTERNAL_STORAGE"'
    ' android:maxSdkVersion="29"/>\n')

def read(path):
    with io.open(path, encoding="utf-8") as fh:
        return fh.read()

def write(path, text):
    with io.open(path, "w", encoding="utf-8", newline="\n") as fh:
        fh.write(text)

def patch_manifest(work, dry):
    path = os.path.join(work, "AndroidManifest.xml")
    if not os.path.isfile(path):
        return "manifest: cannot find %s" % path
    text = read(path)
    notes = []
    if "android.permission.MANAGE_EXTERNAL_STORAGE" not in text:
        head_end = text.find("?>")
        if head_end < 0:
            return "manifest: cannot find the XML header of %s" % path
        line_end = text.find("\n", head_end)
        if line_end < 0:
            return "manifest: malformed %s" % path
        line_end += 1
        text = text[:line_end] + STORAGE_PERMISSIONS + text[line_end:]
        notes.append("added the storage permissions")
    if "com.windowsgames.firefight.ModManagerActivity" not in text:
        at = text.find(MYGAME)
        if at < 0:
            return "manifest: the game's MyGame Activity was not found; the worktree may not be a Firefight APK"
        end = text.find("</activity>", at)
        if end < 0:
            return "manifest: the MyGame Activity is not closed properly"
        end = text.find("\n", end) + 1
        text = text[:end] + MANAGER_ACTIVITIES + text[end:]
        notes.append("inserted ModManagerActivity + ModImportActivity")
    elif "com.windowsgames.firefight.ModImportActivity" in text and ".ffmods" not in text:
        at = text.find("com.windowsgames.firefight.ModImportActivity")
        end = text.find("</activity>", at)
        if end > 0:
            if ".ffmod" in text:
                # earlier patch already added the .ffmod filters: only add the .ffmods pair
                ins = _ffm_view_filters("ffmods")
            else:
                ins = FFMOD_FILTERS
            text = text[:end] + ins + text[end:]
            notes.append("inserted the .ffmods intent filters into ModImportActivity")
    # Gate migration: the launcher entry becomes ModGateActivity (keeping its MAIN/LAUNCHER
    # filter), and the game's MyGame gets its own non-exported activity element behind it.
    if GATE not in text:
        at = text.find(MYGAME)
        if at < 0:
            return "manifest: the game's MyGame Activity was not found; the worktree may not be a Firefight APK"
        start = text.rfind("<activity", 0, at)
        end = text.find("</activity>", at)
        if start < 0 or end < 0:
            return "manifest: the MyGame Activity is malformed"
        end += len("</activity>")
        block = text[start:end]
        gate_block = block.replace(MYGAME, GATE)
        text = text[:start] + gate_block + "\n" + MYGAME_ACTIVITY.rstrip("\n") + text[end:]
        notes.append("turned the launcher entry into ModGateActivity and kept MyGame as a non-exported activity")
    if not notes:
        return "manifest: already patched, skipping"
    if not dry:
        write(path, text)
    return "manifest: " + "; ".join(notes)

def patch_assets(core, work, dry):
    src = os.path.join(core, "assets", "Mod")
    if not os.path.isdir(src):
        return "assets: core/assets/Mod does not exist, skipping (samples not wanted)"
    dst = os.path.join(work, "assets", "Mod")
    if os.path.isdir(dst):
        return "assets: target already exists, skipping"
    if not dry:
        os.makedirs(os.path.dirname(dst), exist_ok=True)
        shutil.copytree(src, dst)
    return "assets: copied the sample mods to assets/Mod"

def find_game_smali(work):
    """Find the game's MyGame.smali under every dex directory (smali / smali_classes2 / ...)."""
    hits = []
    for base, dirs, names in os.walk(work):
        rel = os.path.relpath(base, work).replace("\\", "/")
        if rel.split("/")[0].startswith("smali") and "MyGame.smali" in names:
            hits.append(os.path.join(base, "MyGame.smali"))
    return hits

def ensure_game_smali(core, work, dry):
    """The gate design keeps the game's own MyGame (extends SDLActivity): it is the SDL entry
    activity, only started after the manager is done. Earlier manager versions replaced it and
    deleted its smali, so restore the original from core/backup/MyGame.smali.orig when missing."""
    hits = find_game_smali(work)
    if hits:
        return "smali: game MyGame.smali present (%s)" % os.path.relpath(hits[0], work).replace("\\", "/")
    bak = os.path.join(core, "backup", "MyGame.smali.orig")
    if not os.path.isfile(bak):
        return "smali: MyGame.smali is missing and core/backup/MyGame.smali.orig does not exist; re-decode the game APK"
    dst = os.path.join(work, "smali", "com", "windowsgames", "firefight", "MyGame.smali")
    if not dry:
        os.makedirs(os.path.dirname(dst), exist_ok=True)
        shutil.copy2(bak, dst)
    return "smali: restored the game's MyGame.smali to smali/com/windowsgames/firefight/MyGame.smali"

def patch_do_not_compress(work, dry):
    """Keep jpg assets STORED: the 13.4.1 base APK has no jpg asset, so apktool.yml does not
    list the extension, and every map tile would be deflated inside the APK."""
    path = os.path.join(work, "apktool.yml")
    if not os.path.isfile(path):
        return "apktool.yml: not found, skipping"
    lines = read(path).splitlines()
    if "- jpg" in [l.strip() for l in lines]:
        return "apktool.yml: jpg already in doNotCompress, skipping"
    try:
        at = lines.index("doNotCompress:")
    except ValueError:
        lines += ["doNotCompress:", "- jpg"]
    else:
        lines.insert(at + 1, "- jpg")
    if not dry:
        write(path, "\n".join(lines) + "\n")
    return "apktool.yml: added jpg to doNotCompress (map tiles stay stored)"

def main():
    here = os.path.dirname(os.path.abspath(__file__))
    core_default = os.path.dirname(here)
    ap = argparse.ArgumentParser()
    ap.add_argument("-w", "--work", default=os.path.join(core_default, "work", "v1341"))
    ap.add_argument("-c", "--core", default=core_default)
    ap.add_argument("-n", "--dry-run", action="store_true")
    args = ap.parse_args()
    work = os.path.abspath(args.work)
    core = os.path.abspath(args.core)
    if not os.path.isdir(work):
        sys.exit("worktree does not exist: %s (run tools/prepare_work.ps1 first to decode)" % work)
    print("  - " + patch_manifest(work, args.dry_run))
    print("  - " + patch_do_not_compress(work, args.dry_run))
    print("  - " + patch_assets(core, work, args.dry_run))
    print("  - " + ensure_game_smali(core, work, args.dry_run))
    if args.dry_run:
        print("(dry-run, nothing written)")

if __name__ == "__main__":
    main()
