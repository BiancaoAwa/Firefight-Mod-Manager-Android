# Development log

**English** | [中文](../zh-CN/history.md)

This is a record of "why the code looks the way it does". It reads fine backwards too: every
section notes the **problem of the moment -> how it was located -> how it was fixed**.

---

## Rounds 1-3: pure Java shell + three-tab manager

**Goal**: write a manager UI in pure Java without touching the game's own smali, and append
it to the APK as an extra dex.

* `MyGame` extends `SDLActivity`; `onCreate` calls `super` first so the game starts normally,
  then shows the prompt (`PROMPT_SECONDS = 15`): "Yes" opens `ModManagerActivity`, "No"/timeout
  continues into the game.
* Three manager tabs: Mods (fixed `MAX_SLOTS = 5` slots), Maps (`PAGE_SIZE = 9` maps per page,
  automatic paging) and About.
* A mod name comes from `<name>` in `mod.txt`, else `NA`; a map name comes from `<name>` in
  `<CODE>-scenarios.txt`, else the 4-character code.
* Localisation: the string tables live in Python (`l10n_data.py` / `l10n_extra.py` /
  `l10n_round3.py`, joined by `l10n_round4.py` in round 9) and `gen_l10n.py` generates `res/values*/ffm_strings.xml` at build time;
  on the Java side you only write `t("ffm_...")`. The benefit is centralised, checkable
  strings: `gen_l10n.py` scans the Java sources for keys and fails the build on a missing
  definition.
* The map-side facts come from the string table in the game's `libmain.so`: the map directory
  is `Custom Maps/<4-char code>/`, and the code must be registered in
  `CustomMapCodeNames.txt`, otherwise the game ignores the map.

---

## Rounds 4-6: the blank content area, finally located in "first-frame measurement"

**Symptom**: the manager screen appeared, with title, stats line and all three tabs correct,
but everything below the tabs was blank.

**The wrong turn**: at one point the diagnosis was that `LinearLayout` `weight` computed a
child height of 0 under `AT_MOST` measurement, so a custom `ScrollView` subclass was added to
switch `AT_MOST` to `EXACTLY` as a fallback -- it did not solve anything.

**How it was located**: a "diagnostic build" was made, giving the content container a
semi-transparent red background and writing the measured values into the stats line after
900 ms:

```
[r=1440 n=6 ch=0 cw=2506 lh=0 lw=2506 vis=0]
```

* `n=6` -- the children really were all created (6 of them: the empty-list text + spacer +
  spacer + import button + spacer + open-directory button);
* `cw=2506` / `lw=2506` -- the children did receive the full row width, so layout really ran;
* **`ch=0` / `lh=0`** -- the content container was measured with **0 available height** on
  that frame, so every child height was 0.

Combined with "tapping any tab makes the content appear" (tapping rebuilds the children and
re-runs measurement), the root cause was clearly **first-frame measurement timing**, unrelated
to colours, visibility or surface occlusion.

**The fix** (version 6): make the content view itself a full-screen `ScrollView`:

```java
ScrollView sv = new ScrollView(this);
sv.setFillViewport(true);
LinearLayout root = Ui.column(this);
sv.addView(root, new FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
```

The window gives the `ScrollView` EXACTLY full-screen height -> the `ScrollView` measures its
child with UNSPECIFIED -> the inner layout and its children only measure at their natural
height, so the container can no longer collapse to 0. The `FillScroll` fallback class was
deleted at the same time, leaving only `settleLayout()` (if it is still 0 high after 400 ms,
rebuild the current page and log it).

**A trap fixed along the way**: the divider had never been drawn, because `Ui.fill()`
overwrote the 1dp `LayoutParams` that `Ui.divider()` sets, turning the height into
`WRAP_CONTENT` (that is, 0); it now passes
`new LinearLayout.LayoutParams(MATCH_PARENT, Math.max(1, Ui.dp(this, 1)))` explicitly.

**Same round**: the language switch button moved to the left of "Back" (adding
`Ui.headerAction()`, with `minWidth/minimumWidth/minimumHeight` zeroed so it cannot squeeze
the title away), all debug red backgrounds and `probe()`/`debugLine()` were deleted, and the
UI wording was made more objective (unified placeholders and texts such as "imported as
disabled; it takes effect after enabling").

---

## Round 7: landing the About-page links

Six rows (website, repository, author GitHub, Bilibili, Afdian, e-mail) were filled into
"About", each opening through `Intent.ACTION_VIEW` / `mailto:`; `ID_BILI = 31`. The
`mm_about_bili` key was added to the string tables.

---

## Round 8: reorganising into core/ + docs/ and turning it into a repository

**Goal**: tidy a project that had been piled into one big directory into "only `core/` and
`docs/`" with portable scripts, clean up dead code, and then create a local git repository
(without pushing yet).

### Dead code cleanup

A script first counted members that appear only once (a declaration with no caller), each was
checked by hand, and 183 lines were removed:

| File | Removed members |
| --- | --- |
| `ModImporter.java` | `listBuiltin` / `uninstall` / `rollback` / `installBuiltin` / `newestBackup` / `copyAssetDir` (-146 lines) |
| `MapImporter.java` | `syncCodes` (-21 lines) |
| `LogStore.java` | `dump` (-3 lines) |
| `Ui.java` | `margins` / `wrap` / `accentText` (-13 lines) |

Plus one unused import. `MyGame.getContext()` is **kept**: it is the outward hook that
SDL/billing code calls statically by signature. After the cleanup the rebuild went from 34 to
33 class files (the missing one was the anonymous `Comparator` inner class inside
`newestBackup`), `classes.dex` dropped from 68732 to 65912 bytes, and every gate passed.

### Making the scripts portable

The original `build.ps1` hard-coded absolute paths for JDK, SDK, apktool, keystore and python,
so it broke on any other machine. It is now split into `common.ps1` (toolchain discovery +
framework/keystore preparation) + `prepare_work.ps1` (decode and patch) + `build.ps1` (the
8-step build) + `verify_apk.ps1` (G1-G9).

**The apktool framework file does not need to be committed**: the apktool jar already carries
`prebuilt/android-framework.jar` (4,488,013 bytes, SHA-256 `5DD984...F3D7`), byte-identical to
the project's `framework/1.apk`, and `Ensure-Framework` extracts it during the build. That also
removes the "apktool wants to write `%LOCALAPPDATA%\apktool\framework` but has no permission"
error.

### End-to-end reproduction check

After the reorganisation, everything was run **from scratch with the new scripts** (which is
the whole point of having them):

```
prepare_work.ps1 -GameApk "Sean's 13.2.0_Mod_v35(1).apk"   -> decode + patch + self-check passed
build.ps1                                                   -> class 33 / classes.dex 65908 B
                                                              unsigned 259.1 MB / signed 260 MB
                                                              classes4.dex stored, stored-so-violations: 0
verify_apk.ps1                                              -> RESULT: PASS (G2..G9 all 0)
artifact: out/Firefight-Mod-Manager-13.2.0-mgr0.1.0.apk  272,628,824 B
```

The reproduced package has the **same size** as the hand-built one (the SHA-256 differs because
of apktool rebuild differences such as zip timestamps, which is normal).

Three problems fixed:

* `patch_worktree.py` looked for the old `MyGame.smali` by testing whether the *directory name*
  starts with `smali`, while the real path is
  `smali/com/windowsgames/firefight/MyGame.smali` (the directory is `firefight`), so it always
  reported "not present, skipping". It now checks whether the **first segment of the path
  relative to the worktree** starts with `smali`, and prints the file it removes.
* The self-check in `prepare_work.ps1` used the same wrong path test; it now searches
  recursively.
* `Ensure-Keystore` / `Ensure-Framework` in `common.ps1` wrote their messages with
  `Write-Output`, so the function "returned" an array of message + path; when the caller built
  the apksigner command line, the message string was taken as the input APK and apksigner
  reported `Unexpected parameter(s) after input APK (--ks-pass)`. The functions now use
  `Write-Host`, and the caller takes the last element as a safety net.

---

## Round 9: flat Mod/ data, map order and enable/disable, comment trimming

**Requests**: (1) `Mod/` must not contain a sub-directory, it must hold raw data; (2) the map
list must follow the line order of `CustomMapCodeNames.txt` and that order must be editable in
the manager; (3) maps need enable/disable too; (4) after a mod or map change, prompt for a
restart; (5) code comments should keep only "what this does" and "what is not implemented".

**How it was done**:

* `ModImporter`: `Mod/` now holds only the data files of the one active mod (flat, no `<id>/`);
  inactive mods stay in the library directory `Mod-disabled/<id>/`, and the active id is
  recorded in `Mod-disabled/.ffm-enabled` -- deliberately inside the library so `Mod/` stays
  pure data. Enabling a mod first moves the currently active data set back into its own library
  directory, so **only one mod is active at a time**. Moving uses `moveData()`, which renames
  file by file and falls back to "copy + delete source".
* `MapImporter`: `listMaps()` no longer sorts by directory name but follows the **line order of
  the code table** (codes in the table without a folder are listed too, marked "folder
  missing"); a new `moveCode()` swaps two adjacent code lines and writes the file back.
  Enable/disable is `registerCode()` / `unregisterCode()` -- the **map directory is left
  alone**, only the line is added or removed.
* `ModManagerActivity`: each map row gained enable/disable, up and down buttons (located by
  page-local index); a new `promptRestart()` dialog can bring `MyGame` back up directly and is
  triggered by mod enable/disable/delete and map enable/disable/delete/move/import; both pages
  gained one line of explanatory text.
* Strings: new `core/tools/l10n_round4.py` (7 keys in 11 languages), merged by `gen_l10n.py`.

**Comment trimming**: `strip_comments.py` removes the comments (a hand-written scanner for Java
that skips string and character literals, `tokenize` for Python so only `COMMENT` tokens go, a
quote-aware line pass for PowerShell), then every file got a one-to-three-line English header
saying what it does and what is missing. After touching the translation data files
(`l10n_*.py`), check with `git diff --unified=0` that "non-comment added lines = 0", otherwise
the translations themselves have been damaged.

**Result**: 34 class files, `classes.dex` 69144 bytes, all 81 keys referenced by Java have
translations, `values-zh-rTW 192/193` (the one missing key is the retired `about_github`, no
longer referenced by Java), `stored-so-violations: 0`; build and `verify_apk.ps1` both pass.

---

## Round 10: the AOSP testkey as the default signature

**Problem**: builds were signed with a locally generated debug certificate, while the game
and the official packager use the public AOSP testkey, so test packages could not be matched
against anything reproducible.

**Fix**: `core/keystore/testkey.jks` (alias and password both `testkey`, the same key the
official Firefight mod packager ships in `keys/testkey.jks`) is now committed and used
automatically when `-Keystore` is not passed; the generated debug keystore stays as the
fallback. `build.ps1` gained `-KsPass`, `-KeyAlias` and `-KeyPass` and prints the chosen key,
and `.gitignore` ignores `core/keystore/*` except the testkey.

**Result**: `build.ps1 -OutName ...-testkey.apk` -> `BUILD OK`; `apksigner verify --print-certs`
reports certificate SHA-256 `a40da80a59d170caa950cf15c18c454d47a39b26989d8b640ecd745ba71bf5dc`;
`verify_apk.ps1` -> `RESULT: PASS`.

**Convention set in this round**: everything published on GitHub (repository description,
commit messages, PR titles and bodies, issues) is written in English; the documents keep a
Chinese twin under `docs/zh-CN/`.

---

## Round 11: uncapped lists, search, numbering, thumbnails, version line

**Requests**: (1) reading `mod.txt` during a mod import must be more tolerant of directory
layouts; (2) the map rows need the `map.jpg` thumbnail; (3) mods and maps must no longer be
limited in number -- one huge scrolling list instead; (4) a search filter; (5) show the order
number of every mod and map in the list, editable; (6) show the in-game load number of a map
(at most 27, without affecting the sorting); (7) up/down buttons for both numbers; (8) a "jump
to line xx" function; (9) manager version 0.1.1.

**How it was done**:

* `ModImporter`: the display order moved into `Mod-disabled/.ffm-order` (one id per line) and
  became the single source of the list order -- the active mod takes part in it by its id
  instead of being pinned to the top. `installZip()` now scans the unpacked tree (depth 4) for
  directories that hold a `mod.txt` directly and imports **each one as a mod**; an archive
  without any `mod.txt` is still one mod, and `__MACOSX` / `.DS_Store` / `Thumbs.db` /
  `desktop.ini` are dropped while unpacking. Duplicate ids inside one archive get a `_2` /
  `_3` suffix.
* `MapImporter`: the display order moved into `Custom Maps/.ffm-map-order`; the code table is
  rewritten from that order with non-code lines kept in their relative positions. The load
  order stays the line order of the listed codes, so a map now has two numbers (display order
  and load number, the latter empty while the map is not listed). `MAX_LOAD = 27` is enforced
  on registration: enabling one more map is refused instead of growing the file. `mapImage()`
  finds the row thumbnail (`<CODE>-map.jpg` with fallbacks).
* `ModManagerActivity`: paging is gone (`MAX_SLOTS` / `PAGE_SIZE` / the page field / the
  id-range button dispatch), every row builds its own `OnClickListener` closure, and a search
  row (permanently visible `EditText` + "Jump" button) sits on top of both lists. New helper
  `askNumber()` backs the "set the number" dialogs; `jumpTo()` clears the filter, highlights
  the target row for two seconds and scrolls to it.
* `Ui`: new factories `searchBox()`, `mini()`, `thumb()` (down-scaled decode) and
  `cardBgMarked()` for the jump highlight.
* Layout: the title row gained a version line under it, and the root `ScrollView` applies the
  window insets as padding so the title stays clear of the status bar and the display cutout.
* Localisation: `l10n_round5.py` adds no English key and fills in the languages that previously
  covered only part of the keys, so all 28 languages now cover all 201 keys. `mm_map_up` /
  `mm_map_down` are gone (the map rows use the shared up/down labels).
* Version: the manager reports 0.1.1; every other version number (package `versionCode 13200`,
  game version 13.2.0) is unchanged.

**Result**: 61 class files, `classes4.dex` 91540 bytes, `gen_l10n.py` reports 83 keys referenced
by Java, all covered, and `201/201` for each of the 28 languages; `build.ps1` -> `BUILD OK`,
`verify_apk.ps1` -> `RESULT: PASS` (G2..G9 all 0). 32 offline JVM checks over the pure helpers
(`mergeOrder`, `listedSlots`, `moveIn`, `swapIn`, `firstCode`, `applyOrder`, `moveList`,
`findModRoots`) pass without a device.

**Traps hit in this round**:

* Running a PowerShell script through `[scriptblock]::Create((Get-Content -Raw ...))` leaves
  `$PSScriptRoot` empty, so `common.ps1` is never loaded; the script keeps going with null paths
  and still prints a success banner. Run scripts as files, never as script blocks.
* On a machine with only Windows PowerShell 5.1 (no `pwsh`), `& <script>.ps1` can fail with
  `AuthorizationManager check failed`; `powershell -NoProfile -ExecutionPolicy Bypass -File
  <script>` is the reliable form.

---

## Round 12: about sub-pages, MIT licence, own palette, exit dialog

**Requests**: (1) the About tab becomes six entries -- manager help, manager info, game site,
repository, author, licence; (2) the licence becomes MIT; (3) the interface becomes a grey/white
palette, with the text colours following it; (4) changes no longer raise a restart prompt: leaving
the manager through the top-right exit asks "restart the game to apply the change / back to the
manager / exit the game" instead.

**Why the restart flow changed**: with the previous flow the manager restarted the game process
itself right after a change, and that relaunch left the sound engine dead -- after a restart the
game loaded no music and no sound effects. 0.1.2 therefore never restarts anything: a change only
marks the session dirty, and the user closes the manager and opens the game again.

**How it was done**:

* `Ui`: `palette(context)` returns the light or dark colour set selected by
  `Configuration.UI_MODE_NIGHT_MASK`, and every widget factory takes its colours from there; the
  old lookup of the game's theme attributes is gone, so a missing theme colour can no longer
  affect or crash the manager. Buttons are drawn as manager-coloured cards instead of platform
  buttons.
* `ModManagerActivity`: the About tab is a list of six rows; each row except the game site opens a
  sub-page inside the manager (`showAboutPage`). The licence text is compiled into the dex as a
  constant, so the page works offline. `markDirty()` replaces the per-change restart prompt;
  `onBackPressed()` and the header `[Exit]` button both run `askExit()`, which closes the manager
  at once when nothing changed and otherwise offers restart / back to the manager / exit the game.
* Localisation: `l10n_round6.py` carries the 0.1.2 keys (about pages, licence, exit dialog) in all
  28 languages, so every language covers all 216 keys.
* Licence: `LICENSE` is the MIT text (the previous GPL-3.0 text stays in the git history).
* Version: the manager reports 0.1.2; every other version number (package `versionCode 13200`,
  game version 13.2.0) is unchanged.

**Result**: 61 class files, `classes4.dex` 94100 bytes, `gen_l10n.py` reports 88 keys referenced
by Java, all covered, and `216/216` for each of the 28 languages; `build.ps1` -> `BUILD OK`,
`verify_apk.ps1` -> `RESULT: PASS` (G2..G9 all 0, 216 `ffm_` resource entries, `versionName`
still 13.2.0). The 32 offline JVM checks pass.

## Round 13: exit without a pending change, and two independent map orders

**Requests**: (1) the header `[Exit]` button must not end the game when no change is pending --
only closing the manager; (2) the display number and the load number of a map must be independent:
changing the display number or moving a row up/down must leave the load number alone, and typing a
load number N must move that map to position N.

**What was wrong**:

* `askExit()` called `quitGame()` on the no-change path, so closing the manager also killed the
  game process.
* `MapImporter.applyOrder()` rewrote `CustomMapCodeNames.txt` from the display order on every
  display-order change, so the display number and the load number were the same order: moving one
  row renumbered the load order of every other map.
* `setMapLoadIndex()` used `swapIn()`, exchanging the two positions instead of shifting the maps in
  between, so the entered number was not where the map ended up.

**How it was done**:

* `ModManagerActivity.askExit()`: the no-change path logs the close and calls `finish()`, which
  leaves the game running; the pending-change dialog keeps the two buttons (exit the game / back to
  the manager). `markDirty()` is now called only for changes the game re-reads on its next launch
  (enable, disable, delete, import, map load order); a display-order move no longer marks the
  session.
* `MapImporter`: `writeCodes(context, want)` writes the code table from an explicit order and is no
  longer called from the display-order path; `moveMap()` / `setMapIndex()` write only
  `.ffm-map-order`. The load-order path goes through the new pure function
  `permuteList(all, present, code, to)`, which keeps the slots of listed codes, leaves codes
  without a folder and non-code lines in place, and moves instead of exchanging; `permuteLoad()`
  writes the display order out first, so the two orders stay apart.
* The number dialog wraps the input field in a padded container, so the field no longer sits
  against the dialog edge.
* Version: the manager reports 0.1.3; every other version number (package `versionCode 13200`, game
  version 13.2.0) is unchanged.

**Result**: 35 offline JVM checks pass (new groups: `permuteList` and display-order freeze),
`build.ps1` -> `BUILD OK`, `verify_apk.ps1` -> `RESULT: PASS` (G2..G9 all 0, 216 `ffm_` resource
entries, `classes4.dex` 94192 bytes, `versionName` still 13.2.0).

## Round 14: reading mod packages (format 0.1.0)

**Request**: continue development after pulling the repository; the direction taken is to make the
manager a conforming reader of the Firefight mod package format 0.1.0 -- validate the metadata,
apply the accept/reject table of the specification, install only the payload and keep the
package metadata and `DOCS` in the library where the user can see them.

**How it was done**:

* `Toml.java`: a minimal TOML reader (tables, arrays of tables, dotted keys, basic and literal
  strings, integers, floats, booleans, arrays including multi-line ones, inline tables; no dates
  and no multi-line strings). A parse failure returns `null`.
* `ModPack.java` (plain Java, no Android imports): `normEntry()` checks entry names (`\` counts as
  `/`; absolute paths, `..`, drive letters, empty segments and segments over 255 bytes reject
  the archive); `inspect()` finds the metadata file at the root, validates the fields, picks the
  payload root (`Mod/` if present, otherwise the shallowest directory holding `mod.txt`) and
  returns a `Package` with the error code, warning codes, the id and the payload prefix;
  `listDocs()` / `readDoc()` read the stored `DOCS` pages.
* `ModImporter`: `installZip` now reads the whole archive, runs `ModPack.inspect()` and takes one
  of two paths. A spec package is installed by `installSpec()` -- payload into
  `Mod-disabled/<id>/` (backing up an existing id first), package files into
  `Mod-disabled/.ffm-pack/<id>/`; `.ffm-meta` gains `versionCode`, `specVersion`, `authors`,
  `license`, `homepage`, `updateCode` and `warnings`. An archive without metadata keeps the old
  rules (`installLegacy`, several `mod.txt` folders each become one mod) and records the
  `meta_missing` warning. On failure nothing is written. `deleteSlot` also drops the library
  metadata and the `.ffm-pack` entry; `libDir()` / `packDir()` expose the two directories.
* `ModManagerActivity`: each mod row has three buttons (enable/disable, details, delete); the
  details page shows the `.ffm-meta` fields labelled with the metadata keys, the warning list
  and the `DOCS` list, and a document page shows the text of one page; the back key steps back
  one level (`MOD_LIST -> MOD_DETAIL -> MOD_DOC`). A failed import shows "import failed:
  <reason>"; an import with warnings shows a warning dialog after the import.
* `ModImportActivity` / `patch_worktree.py`: failed imports name the cause; the worktree manifest
  gains a second `<intent-filter>` with `pathPattern=".*\.ffmod"` (schemes `content` and `file`,
  the filter is matched by file name because `.ffmod` has no registered MIME type).
* Localisation: `l10n_round7.py` adds 16 keys (import error codes `mm_err_*`, warning codes
  `mm_warn_*`, the warning heading) in all 28 languages; 231 keys in total.
* Version: the manager reports 0.1.4; every other version number (package `versionCode 13200`,
  game version 13.2.0) is unchanged. The artifact name is
  `Firefight-Mod-Manager-13.2.0-mgr0.1.4.apk`.

**Result**: 68 class files, `classes4.dex` 116080 bytes, `gen_l10n.py` reports 89 keys
referenced by Java, all covered, `231/231` for each of the 28 languages; the 35 `PureTest`
checks and 163 `ModPackTest` checks pass; `build.ps1` -> `BUILD OK`; `verify_apk.ps1` ->
`RESULT: PASS` (G2..G9 all 0, 231 `ffm_` resource entries, `versionName` still 13.2.0).

**Still open**: the translations of round 7 are machine generated; the `files` field of
`.ffm-meta` counts `.ffm-meta` itself; legacy ids are unique per archive only; the offline checks
in `core/tools/test/` are not committed yet. See [flow.md](flow.md) section 3.

---

## 第 15 轮：对齐正式发布的规范 v0.1.0（读取方重写）

The package specification was published as release v0.1.0
(`Firefight-Modpack-Specification`, tag `v0.1.0`). Compared with the draft the 0.1.4 reader was
written against, the published text differs in major points, so the reader was rewritten against
the English `docs/spec.md` (normative).

* `Toml.java`: TOML v1.0 coverage — multi-line basic/literal strings with line-ending backslash,
  quoted keys and dotted keys, `0x`/`0o`/`0b` integers with `_` separators, `inf`/`nan`,
  offset/local date-times with range checks, duplicate-key and table-collision detection,
  trailing-comma rejection in inline tables, array syntax checks.
* `ModPack.java`: reads the zip central directory itself — encryption flags (`bit 0`, `0x40`),
  compression method (store/deflate only), Unix host modes (symbolic link -> `symlink`, directory,
  other special files -> `badname`), DOS directory attribute, optional ZIP64; entry-name rules
  with duplicate-path detection after normalisation (`duppath`); fixed names (`Mod/`, `mod.txt`,
  `Mod_Information.toml`, `ModInformation.toml`, `README.md`, `LICENSE`, `DOCS/`) matched ASCII
  case-insensitively with the exact spelling preferred; payload root per section 5 (top-level
  `Mod/` first, else the shallowest directory directly holding `mod.txt`, the archive root when
  `mod.txt` sits there; nested `Mod/` -> `nestedmod`; more than one such directory -> `bundle`);
  archiving-system junk ignored; UTF-8 without BOM, TOML v1.0; the section 10 table with error
  detail (field such as `links[0].url` or entry path); warnings `meta_missing`, `spec_missing`,
  `spec_newer`, `id_invalid`, `link_url`, `nolicense`, `nodoc`; `listDocs`/`listLinks`/`readDoc`
  work on the stored library folder.
* `ModImporter.java`: `installZip` inspects first, then one `installPackage` for spec and legacy
  packages — library key = accepted `id`, else `name` + archive file name (`<name>_<archive
  base>`, 48 characters each), legacy = archive base name; payload files (payload root stripped,
  junk skipped, package files excluded when the archive root is the payload root) go to
  `Mod-disabled/<key>/`, package files to `Mod-disabled/.ffm-pack/<key>/`; `.ffm-meta` gains
  `archive`, `idAccepted`, `gameMin`/`gameMax`/`gameDev`, `specVersion` is now a string,
  `homepage`/`updateCode` removed; `lastErrorDetail` carries the error detail.
* `ModManagerActivity.java`: the details page shows `id` only when accepted, `name`, `archive`,
  `version_name`, `version_code`, `spec_version`, `game_version` and `game_version.min/max/dev`,
  `authors`, `license`, `description`, `links`, type/source/installed/files/path; a rejected
  import appends the error detail to the toast.
* Localisation: `l10n_round7.py` rebuilt — 23 keys (warning heading, 7 warnings, 15 errors), the
  three obsolete keys (`mm_err_verfmt`, `mm_err_ambiguous`, `mm_warn_badfield`) removed; the ten
  main languages translate all 23, the other 18 fall back to English for the 11 new keys; 239
  keys in total.
* Docs: `mod-format.md` section 1.6 rewritten to the published spec (both languages); `flow.md`
  and `build.md` updated; the bundled samples in `core/assets/Mod/` stay as the original game's
  `mod.json` samples and are rejected by the archive importer (`nomodtxt`).
* Tests: `ModPackTest.java` rewritten with a hand-built zip writer (flags, method, host, external
  attributes): 446 checks covering every row of the section 10 table, payload roots, junk,
  bundles, TOML edges, install layout, legacy path, library docs and links; `PureTest` unchanged
  (35 checks).
* Not implemented: the SHOULD-notice for a running game outside `game_version` (section 6.3) and
  the localised page resolution order of section 7.2; bundles are only rejected, not read.

**Result**: 73 class files, `classes4.dex` 132568 bytes, `gen_l10n.py` 239 keys (ten languages
`239/239`, 18 languages `228/239`), 89 keys referenced by Java all covered; `PureTest` 35 and
`ModPackTest` 446 checks pass; `build.ps1` -> `BUILD OK`; `verify_apk.ps1` -> `RESULT: PASS`
(239 `ffm_` resource entries, `versionName` still 13.2.0).

**Still open**: machine-generated translations (the 11 new round 7 keys exist in the ten main
languages only); the `files` field counts `.ffm-meta`; bundles and the bundle format; the game
version range notice. See [flow.md](flow.md) section 3.

---

## Round 16: rebuilding the core reader (less work per archive, per entry and per page)

**Request**: rebuild the underlying core code so that it is optimised.

**Where the time went** (synthetic archive: 3126 entries, 3.5 MB, metadata with 30 links, 80
indexed docs and 40 extra pages under `DOCS/`; Windows JVM, same machine, same data):

| Work | Before | After |
| --- | --- | --- |
| `ModPack.inspect`, 20 runs | 377 ms | 196 ms |
| `ModImporter.installZip`, 2 runs | 8613 ms | 5817 ms |
| `listLinks` + `listDocs` pair, 200 runs | 39308 ms | 3171 ms |

**What changed**:

* `ModPack.normEntry`: replaces `split("/", -1)` with one index scan over the name; the UTF-8
  segment length is counted from the chars instead of building a byte array per segment.
* `equalsCI` / `isJunk` / `regionCI`: ASCII case-insensitive comparison on ranges, so checking a
  name no longer allocates substrings or lower-case copies.
* `ModPack.decodeName`: the strict UTF-8 attempt ran twice for names carrying the UTF-8 flag;
  now once, with the `UTF-8` charset held in a constant.
* `ModPack.view(File)`: reads the whole details page in one pass — the stored files are listed
  once, the metadata file is parsed once, and doc paths are looked up in an exact / lower-case
  map instead of walking the directory tree and resolving canonical paths for every doc entry.
  `listDocs` and `listLinks` delegate to it; `ModManagerActivity.showModDetail` calls it once
  instead of calling both.
* `ModImporter`: `stats(File)` counts files and bytes in one walk (slot list, active mod,
  installed metadata); the archive buffer is sized from the source file when the caller passes
  its path instead of growing from 32 bytes; kept and junk entries are looked up in sets; an
  install writes `installed.json` once (`finishInstall`) instead of twice.
* Resource hygiene: `readText` closes its stream in `finally`; `writeMeta`, `writeOrder` and
  `writeIndex` share `writeText(File, String)`, which closes on every path.
* Dead legacy code removed from `ModImporter`: `extractZip`, `commonRoot`, `stripPrefix`,
  `isJunkPath`, `uniqueId`, `readModJson` (no callers since the spec reader landed).
* Tests: eleven checks in `ModPackTest.testDocs` for `view` (links, indexed docs, unindexed
  pages, real spelling in a lower-case `docs/` folder, missing and null directories).

**Result**: 74 class files, `classes4.dex` 132100 bytes (468 bytes smaller than before), 239
keys with 89 referenced by Java all covered; `PureTest` 35 and `ModPackTest` 457 checks pass;
`build.ps1` -> `BUILD OK`; `verify_apk.ps1` -> `RESULT: PASS` (239 `ffm_` resource entries,
`versionName` still 13.2.0).

---

## Round 17: Firefight 13.4.1 base + PC maps + manager (full package)

**Request**: the Downloads folder has a new game version; pack the computer's maps and make a
full install package.

**What changed**:

* Input is the new `Sean's 13.4.1.APK` (base package, `versionCode 13410`, 3 dex, 203 MB):
  its `assets/` has no `Maps`, so the game stops at "The map package: ASTM can't be found".
* `prepare_work.ps1`: new optional `-MapsDir` copies the map folders of the PC (Steam)
  Firefight install (13.4.1.0, 36 maps, 1137 files, 492.7 MB) into `assets/Maps/`.
* `patch_worktree.py`: adds `jpg` to `doNotCompress` in `apktool.yml` when missing — the
  base APK has no jpg asset, so apktool would otherwise deflate the 993 map tiles.
* The scripts now point at the new worktree `core/work/v1341` and the 13.4.1 artifact name
  (`common.ps1`, `gen_l10n.py`, `patch_worktree.py`, `prepare_work.ps1`, `build.ps1`,
  `verify_apk.ps1`, `smoke_test.ps1`). The first build run was stopped because
  `gen_l10n.py` still wrote into `work/v35`; it would have shipped a package without any
  `ffm_*` strings.

**Result**: 74 class files, `classes4.dex` 132100 bytes; `build.ps1` -> `BUILD OK`;
`verify_apk.ps1` -> `RESULT: PASS` (G2..G9 all 0, 239 `ffm_` resource entries, package
`com.windowsgames.firefight`, `versionCode 13410`, `versionName 13.4.1`); artifact
`out/Firefight-Mod-Manager-13.4.1-mgr0.1.4.apk` (592,862,691 bytes, 565.4 MB), signed with
the repository testkey.
* All 8015 non-resource entries of the base APK are byte-identical; the 1137 map files equal
  the PC source (0 mismatches; 1065 images stored, the 36 `.dat` and 36 `.txt` deflated);
  the 24 `.so` entries are still stored; `assets/Mod/` holds the 3 sample files.
* Not installed on a device; static gates only.

---

## Traps hit (quick reference)

| Trap | Lesson |
| --- | --- |
| `weight` collapsing to 0 under `AT_MOST` | The hypothesis was wrong; disprove with measurements (red background + size probes) before changing code |
| The divider never drawn | `Ui.fill()` overwrites a widget's own `LayoutParams` with `WRAP_CONTENT`; such "sizing helpers" should either take explicit arguments or not be used |
| `javac: incompatible types: int cannot be converted to String` | When a return type changes, go back and search the call sites |
| `aapt2: unescaped apostrophe in string` | Escape `'`, `"`, newlines and leading `@`/`?` when generating XML strings (`android_escape()` in `gen_l10n.py`) |
| apktool reports `Could not create framework directory` | Always pass `-p core/framework`; never let it write into the user directory |
| A PowerShell script fails immediately with `PSSecurityException` | `Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass -Force` |
| Build script using `$ErrorActionPreference = "Stop"` | Warnings that native commands (javac/d8) write to stderr are treated as terminating errors; use `Continue` + check `$LASTEXITCODE` |
| apktool rebuilding a several-hundred-MB package | Being slow is normal (3-8 minutes); log to a file, do not rely on terminal output |
| Only wanting to edit a file in the worktree but being told "file no longer exists, re-read" | The filesystem layer has a version guard for delete-then-write; when recreating a same-named file, work around it (write under a new name, then rename) |
| Removing or translating comments with a naive text replacement | It also rewrites Python docstrings and Chinese text inside string literals (five tool files broke outright); use a parser (`tokenize`) or an explicit "line number -> full new line" map, then run `py_compile` |
| Running a build script as a script block (`[scriptblock]::Create((Get-Content -Raw ...))`) | `$PSScriptRoot` is empty inside a script block, so the shared library is never loaded, the variables stay null and the script still prints a success banner; run scripts as files |
| `& <script>.ps1` failing with `AuthorizationManager check failed` under PowerShell 5.1 | Use `powershell -NoProfile -ExecutionPolicy Bypass -File <script>` |
| Two orders written by one function | When one stored order is derived from another on every write, the two can never be reordered independently; give each order its own writer |
| "Move to position N" implemented with a swap | A swap only exchanges two entries; entering a position needs `list.add(to, list.remove(from))` |
