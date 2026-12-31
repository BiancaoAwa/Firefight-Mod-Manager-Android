# Code structure

**English** | [中文](../zh-CN/architecture.md)

The manager is pure Java (no third-party dependencies, compiled with `--release 8`) and is
appended to the game APK as `classes4.dex`. All classes live in
`core/src/com/windowsgames/firefight/`:

| Class | Size | Responsibility |
| --- | --- | --- |
| `ModGateActivity` | ~190 | **Launcher gate** (`MAIN`/`LAUNCHER`, a plain `Activity`, no SDL): `onCreate` only does plain Activity setup and logging, **loads no `.so`**; `Takeover.onBoot()` decides manager first or straight into the game. The single game entry point `startGame(Activity, String)` (starts the game's own `MyGame` by class name) and the global uncaught-exception hook |
| `MyGame` (game's own) | ~25 | The game's original `SDLActivity` subclass. The patch no longer replaces or deletes its smali (`patch_worktree.py` restores it from the backup when missing) and only makes its manifest entry `exported="false"`. It is started only after the gate lets through or the manager's Start game button is pressed; only then does `SDLActivity.onCreate` load `SDL2*` and `libmain.so`, which now reads the final `Mod/` overlay |
| `Sandbox` | ~40 | The single sandbox-root entry point `rootOf(Context)` (used to live on the injected `MyGame`) |
| `Takeover` | ~250 | Marker files and the boot decision table (plain Java): `.ffm-takeover`, `.ffm-skip-takeover` (legacy one-shot marker from 0.2, still consumed), `.ffm-manager-fg`, `.ffm-takeover-fails`, `.ffm-crash`; no method throws |
| `ModManagerActivity` | ~2300 | The 0.2.0 Material-style UI: grey-olive `#858177` `Toolbar` (back arrow, title, language, overflow menu: Start game / About) + `TabBar` (Mods / Maps / About) + `ScrollView` content + bottom-right `FAB` (mod package or map package picker depending on the tab) + Snackbar host. `page` state: MODS / MAPS / ABOUT / MOD_DETAIL / MOD_DOC / META / HELP / AUTHOR / LICENSE. Mod row: drag handle, `#n`, 40dp round badge, name, state · version · size · key, prerequisite chips, switch, `⋮` menu (details / move up / move down / delete). Map row: drag handle, `#n`, thumbnail, name, code · size · state · load number, switch, `⋮` menu. Enable / disable / reorder / delete show an Undo snackbar; dependency conflicts use dialogs |
| `ModImportActivity` | ~530 | Dialog Activity for `VIEW`/`SEND` of `application/zip`, `.ffmod` and `.ffmods` (content/file). Collects `getData`, `ClipData` and `EXTRA_STREAM` (deduplicated, at most 32), imports with `ModImporter.importArchive`, shows a localized result dialog (per-archive upgrade notice, warnings, bundle member report, error code + detail); file names come from `OpenableColumns.DISPLAY_NAME` first |
| `ModImporter` | ~2050 | Library and import logic. **List model**: `Mod-disabled/<key>/` keeps the full payload + `.ffm-meta` of every installed mod; `Mod/` is a **derived overlay** rebuilt in list order (a later mod overrides files of an earlier one; written to `Mod.tmp_<ts>` then renamed); `.ffm-order` is the list order, `.ffm-enabled` the enabled keys. Import: `importArchive/importFile` → `installArchive(ArchiveSource, libRoot, name)` returns an `ImportOutcome` (single / bundle / fail, bundles carry per-member `MemberReport`); `installPackage()` derives the library key per spec, `extractSpec()` splits payload and package files (`Mod-disabled/.ffm-pack/<key>/`), bundle-level `README.md`/`LICENSE` go to `.ffm-pack/.bundle/<base>_<hash8>/`. Also `listSlots/enabledIds/orderIds/moveSlotTo/enable/disable/disableWithDependents/restoreState/deleteSlot/deleteSlots/libDir/packDir`, migration of the 0.1.4 single-enabled library, backups and `.ffm-meta` I/O |
| `ModPack` | ~1300 | Reader of the mod package specification 0.2.0 (plain Java): `normEntry()`, `classify()` (top-level layout: package / legacy package / bundle / reject, spec section 10.2), `inspect()` and `inspectPackage()` (metadata, `requires`, links, docs, warnings), `collectKeep()`, `listLinks/listDocs/readDoc` |
| `ArchiveSource` | ~560 | Archive back end: `of(byte[])` / `of(File)`, parses the central directory itself (Zip64 included), `listing()` validates names / encryption / method / symlinks / duplicate paths / limits, `open(Entry)` streams an entry, `read(Entry, cap)`, `sha256Hex()`; constants `MAX_ENTRIES=4096`, `MAX_MEMBERS=32`, `MAX_ENTRY_BYTES=256 MiB`, `MAX_TOTAL_BYTES=512 MiB`, `MAX_TOTAL_RATIO=100`, `MAX_META_BYTES=512 KiB` |
| `BundleReader` | ~120 | Feeds each member of a multi-member archive to `ModPack.inspectPackage()`; duplicate ids add `dup_id` to the later member; more than 32 members report `toomany` |
| `ModDeps` | ~260 | Pure dependency functions: `resolve` (exact key first, then accepted id), `resolveEnable` (DFS closure, prerequisite enable order and cycle), `normalize` (moves each enabled mod's prerequisites directly above it), `dependentsOf` |
| `Toml` | ~400 | Minimal TOML reader for the metadata (tables, arrays of tables `[[docs]]`, dotted keys, basic/literal strings, integers, floats, booleans, arrays, inline tables); returns `null` on a parse error |
| `MapImporter` | ~700 | Custom maps: unpack to `Custom Maps/<CODE>/`, `CustomMapCodeNames.txt` as the switch (at most `MAX_LOAD = 27`), `<name>` from `-scenarios`, `mapImage()` thumbnails. **0.2.0 has one order only**: `Custom Maps/.ffm-map-order` is the list order; every change projects the enabled maps in list order into the code table (`writeProjection`); `setEnabled/moveMapTo/remove/importZip` keep both in step |
| `Theme` | ~150 | 0.2.0 colour tokens (light / dark, chosen by `uiMode`): `toolbar/primary/primaryDark/accent/background/card/textPrimary/textSecondary/divider/snackbar/snackbarAction/ripple/iconBg/iconFg/fab/chips…`; grey-olive `#858177` primary (`primaryDark/accent #625E54`, dark toolbar `#514E46`, accent `#B5B1A4`) |
| `MdIcons` | ~350 | 28 code-drawn Material icons (`IconDrawable`, 24×24 viewport, stroke 2): menu, back, add, search, close, more, up, down, delete, check, warning, error, info, chevron, globe, extension, map, description, folder, folder_open, help, person, code, copy, link, drag, language |
| `Ui` | ~600 | Material widget factory and sizing helpers: `dp/theme/rounded/oval/ripple/card/panel/text/title/strong/body/subtitle/small/sectionHeader/flatButton/toolbar/iconButton/barIcon/fab/badge/chip/switchFor/divider/spacer/SearchBar/thumb/cardLp/fill/weight/pad`; all colours come from `Theme` |
| `L10n` | ~210 | Language resolution: maps the system locale to one of 28 languages, `t()` reads the generated `ffm_strings.xml`, falling back to English / the key name |
| `LogStore` | ~220 | Diagnostics log: appends events to `<Download>/Firefight-Mod-Manager/<package>/`, keeps the last `MAX_FILES = 10`; "About → Manager info → Copy diagnostics" copies it |
| `Perms` | ~55 | Permission helper: checks / opens `MANAGE_EXTERNAL_STORAGE` |

No compile-time stub is needed: the manager sources no longer reference `SDLActivity`; the game's
entry `com.windowsgames.firefight.MyGame` is resolved by class name at runtime
(`Intent.setClassName`) and supplied by the game dex.

For the repository layout and the artifact flow see [flow.md](flow.md).

---

## 1. How the UI is built

`ModManagerActivity.buildRoot()` returns a `FrameLayout`:

```
FrameLayout
├── vertical LinearLayout
│   ├── Toolbar (56dp): back arrow (subpages only) · title (weight=1) · language button · overflow ⋮
│   ├── TabBar (48dp): Mods / Maps / About, selected label in `primaryDark` with a 2dp `primaryDark` indicator
│   └── ScrollView (weight=1, bottom padding 88dp to clear the FAB)
│       └── listBox (vertical LinearLayout, rebuilt per page)
├── FAB (56dp, 16dp from right and bottom, accent 009688): Mods → pick a mod package, Maps → pick a map package
└── snackHost (bottom margin 88dp, 16dp sides): Snackbar (dark rounded bar, optional UNDO)
```

Subpages (details / docs / meta / help / author / licence) hide the TabBar and the FAB and show the
back arrow; the system back key and the toolbar arrow both call `goBack()`. Any exception while
building the UI is logged and `finish()` returns to the game.

**Mod row**: `[drag handle] [#n] [40dp round badge + extension icon] [title / subtitle / prerequisite chips] [switch] [⋮]`.
Subtitle `state · version · size · key`; prerequisite chips are coloured by resolved state (enabled /
installed / missing). Long-pressing the handle drags the row vertically (`translationY` + row height
+ 6dp step) and dropping commits the new order; dragging is disabled while the search box has text.
`⋮` menu: details / move up / move down / delete.

**Map row**: `[drag handle] [#n] [56dp thumbnail] [title / subtitle / load number] [switch] [⋮]`,
subtitle `code · size · state · load no`; `⋮` menu: details / copy path / move up / move down / delete.

**Interaction rules (0.2.0)**

* List order = final load order. Reordering (drag / move up / move down) calls
  `ModImporter.moveSlotTo()` or `MapImporter.moveMapTo()`; a mod reorder first runs
  `ModDeps.normalize()` (moves prerequisites of enabled mods directly above them, snackbar with
  Undo when something was adjusted) and then rebuilds the `Mod/` overlay.
* Turning a mod on calls `ModImporter.enable(key)` which returns `ModDeps.Enable`:
  * `OK` with newly enabled prerequisites → snackbar "Enabled X and prerequisites: …" + Undo
    (`restoreState`);
  * `OK` alone → snackbar "X enabled";
  * `MISSING` → dialog listing the missing tokens;
  * `CYCLE` → dialog listing the loop.
* Turning a switch off checks `ModImporter.dependents(key)` first: none → `disable()`; otherwise a
  dialog asks whether to disable them too (`disableWithDependents`) and the snackbar reports how
  many were disabled.
* Deleting a mod that is enabled and has dependents asks whether to delete them too
  (`deleteSlots`); otherwise a confirm dialog deletes one (`deleteSlot`).
* Map switch: `MapImporter.setEnabled(code, on)` (false when 27 are already enabled → limit
  message); reordering an enabled map goes through `moveMapTo`, which re-projects the code table.
* Import: `onActivityResult` runs `ModImporter.importArchive()` / `MapImporter.importZip()` on a
  worker thread. A single package with warnings shows the warning list, otherwise a snackbar; a
  failure opens an error dialog (`mm_err_<code>` + detail). A bundle shows the per-member report
  (`mm_report_title`, one line per member plus warning/rejection details). Imports `markDirty()`.

**Mod details page**: header card (name, state, size), prerequisite chips, `.ffm-meta` fields
(`ModPack.view(pack)` supplies links/docs), warnings list, `DOCS` rows opening the document page
(`ModPack.readDoc(pack, rel)`). Library directory from `ModImporter.libDir(c, slot)`
(`Mod-disabled/<key>/`), package files in `Mod-disabled/.ffm-pack/<key>/`.

**About page**: Help / Manager info (kv + copy diagnostics + permissions button + diagnostics text)
/ Site / Repo / Author / License; site and repository open the browser, the rest open in-app
subpages. The licence text is compiled into the dex.

**Snackbar**: `snack(msg, actionLabel, action, ms)` — dark rounded bar with an UNDO text button,
`alpha + translationY` entrance, `snackSeq` token against stale timeouts; `snackHost` sits above the
FAB (bottom margin 88dp) so the action label is never covered.

**Launch gate (before any `.so`)**: the launcher icon starts `ModGateActivity` (a plain
Activity). `Takeover.onBoot()` decides: normally it calls `startActivity(ModManagerActivity)` and
finishes itself while **no SDL library has been loaded**; the manager calls
`Takeover.managerReady()` as soon as its UI is built and writes/clears the foreground marker in
`onResume`/`onPause`. If the last takeover died before ready, or the last session died inside the
manager, this launch starts the game directly (safe boot) and bumps the failure counter; a failed
start only logs and continues the game.

**Start game**: changes only `markDirty()`. The overflow menu "Start game" (or Back on the list
page) has no confirmation dialog any more: it calls `ModGateActivity.startGame()`, which starts
the game's own `MyGame`; `SDLActivity.onCreate` only then loads `SDL2*` and `libmain.so` — the
first and only SDL initialisation in this process, reading the final `Mod/` overlay. No process
kill, no restart marker, no `SDLActivity` re-creation. When a new gate instance appears in a
process where the game already ran, the takeover is skipped and the game starts directly (the
manager is unreachable there, so SDL2 is never initialised twice in one process).

## 2. Fixed constants

| Constant | Value | Meaning |
| --- | --- | --- |
| `MAX_LOAD` (`MapImporter`) | 27 | at most 27 maps listed in `CustomMapCodeNames.txt` |
| `MAX_ENTRIES / MAX_MEMBERS` (`ArchiveSource`) | 4096 / 32 | archive entries / bundle members |
| `MAX_ENTRY_BYTES / MAX_TOTAL_BYTES / MAX_TOTAL_RATIO` | 256 MiB / 512 MiB / 100 | extraction limits |
| `SUPPORTED_SPEC` (`ModPack`) | `0.2.0` | specification version of the reader |
| `TAB_MODS / TAB_MAPS / TAB_ABOUT` | 0 / 1 / 2 | the three tabs |
| `PAGE_MODS … PAGE_LICENSE` | 0..8 | page state (lists / subpages) |
| `REQ_PICK_MOD / REQ_PICK_MAP` | 0x61 / 0x62 | file picker request codes |

Neither list is paged or capped: every installed mod and every map folder is one row in a single
scrolling list. The search box filters by name / code / number / key (case-insensitive).

## 3. Languages

* String keys use the `ffm_` prefix; the manager UI uses `ffm_mm_*`.
* `core/tools/l10n_data.py`, `l10n_extra.py` and `l10n_round3.py` … `l10n_round10.py` are the
  **only** source of strings; `core/tools/gen_l10n.py` merges them at build time and writes
  `core/work/v1341/res/values*/ffm_strings.xml` (English default + 28 languages). 304 keys in
  total. `l10n_round9.py` holds the 43 keys of 0.2.0 (order / stacking / requires help,
  `mm_err_toomany/toobig/conflict`, `mm_warn_dup_id/badreq`, import report, dependency dialogs,
  undo…), complete in 16 languages; `l10n_round10.py` holds the 21 keys of 0.2.0 (upgrade notice, batch report, overlay report, game version notice, import dialog and the six map detail labels `map_code/map_dir/map_files/map_state/map_codesfile/map_state_missing`), complete in zh-rCN / zh-rTW / ja / ko / ru; the rest fall back to English.
* `gen_l10n.py` scans every `t("key")` / `t(c, "key")` / `tf("key", …)` literal in
  `core/src/**/*.java`, checks every key is defined and no language has extra keys, validates
  format placeholders of every language against English (positions and conversions, no mixed
  indexed/automatic, contiguous positions, no stray `%`), requires every `ModPack` `ERR_*` /
  `WARN_*` code to have a `mm_err_*` / `mm_warn_*` key, rejects control/bidi characters in the
  tables and fails keys with placeholders that are not passed through `tf()`.
* aapt2 trims leading/trailing spaces and collapses space runs in unquoted `<string>` values,
  so `android_escape()` emits boundary spaces and runs longer than one as `\u0020` (tabs, CR
  and control characters are escaped too). The `id` and `he` tables are written twice, to
  `values-id`/`values-in` and `values-he`/`values-iw`, because Java's `Locale` maps them to the
  legacy codes `in` and `iw`.
* The UI language is chosen by `L10n`, independent of the system locale; switching language calls
  `rebuildUi()` and stays on the same tab.

## 4. Logs and diagnostics

`LogStore.event(context, "...")` appends a line to
`<Download>/Firefight-Mod-Manager/<package>/` (last 10 files kept). Visible in the manager:

* "Open mod folder" at the bottom of the Mods tab and "Open map folder" on the Maps tab;
* "About → Manager info" shows version / build / package / folders / language and offers
  "Copy diagnostics" and "Permissions".

The whole takeover is logged to `LogStore` and logcat (tag `FFM`): the SDL init result in
`MyGame.onCreate`, `Takeover.onBoot()`'s decision and reason, manager launch time/failure, manager
ready time, `onResume`/`onPause`, the straight-into-game marker, a failed UI build. `MyGame` also
installs `Thread.setDefaultUncaughtExceptionHandler`: an uncaught exception writes its summary and
top frames to the current log and leaves `.ffm-crash`, then is rethrown to the system handler.

Start here first, then `adb logcat`.
