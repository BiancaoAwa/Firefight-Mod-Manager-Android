# Changelog

## [0.2.0] - 2027-01-01

### Code review round 3 (map code detection, overlay conflicts, transactional move, log sinks, UI drag cancel)
- fix(map): `MapImporter.detectCode` ended with two identical `return fromZip;` branches, so the `looksLikeMap` guard was dead code and any zip named `ABCD.zip` (even containing only `notes.txt`) was accepted as map `ABCD`; filename fallback now requires actual map-like content, and `looksLikeMap` recurses through visible folders instead of returning true for any directory
- fix(map): `MapImporter.remove` now aborts before rewriting `.ffm-map-order` / `CustomMapCodeNames.txt` when the map folder could not be deleted, so a failed delete no longer leaves a still-present folder silently disabled in the projection
- fix(overlay): `ModImporter.copyPayload` now handles file/directory path conflicts between stacked mods (deletes the conflicting destination type first, replaces folder children with a later file and vice versa, and drops stale owner entries from the override report) instead of failing the whole overlay rebuild
- fix(overlay): `rebuildOverlayLocked` verifies `Mod/` still has data when enabled mods exist and supports a forced rebuild; archive installs and deletes force it so a reinstall with an unchanged cached meta signature (same size/same millisecond) cannot leave the old overlay in place
- fix(state): `enabledIds` / `readOrder` reject unsafe keys (traversal, separators, controls, dot-leading internal folders), `migrateLocked` checks the target key and refuses to overwrite an existing library payload, and `orderIds` migrates/serialises under `LOCK`; `moveDir` now swaps an existing destination aside and restores it when placing/copying the new directory fails
- fix(log): `LogStore` prunes both the public Downloads directory and the fallback app-files directory (previously fallback logs were never cleaned when publicDir existed), deletes a MediaStore row when its stream cannot be opened/written, keeps the fallback file as the active sink so later events append only new lines instead of rewriting the buffer or retrying MediaStore, and requires writable log directories
- fix(platform): `Sandbox.rootOf` requires each candidate directory to be writable before selecting it (a non-writable hardcoded `/storage/emulated/0/...` path no longer blocks fallback to the app's external files dir); `Perms.request` falls back to the app details settings page when the OEM lacks `MANAGE_APP_ALL_FILES_ACCESS_PERMISSION`; `L10n.applyOverride` derives its configuration context from the application context so a static cache no longer holds an Activity
- fix(ui): a dragged list row now aborts cleanly on `ACTION_CANCEL` instead of committing the reorder, restores translation/alpha/elevation, and `keyDisplay` rejects unsafe keys parsed from a tampered overlay report
- tests: `PureTest` adds 10 checks (map code detection rejects non-map folder-only fallback, accepts image/nested/world.dat maps, overlay payload file↔directory conflict replacement) → 245; `ModPackTest` stays 562; `TakeoverTest` stays 53

### Code review round 2 (entry size enforcement, key validation, map swap, TOML depth, mixed CDATA)
- fix(archive): `ArchiveSource.open` now wraps every entry stream (memory/file, ZipInputStream/ZipFile/raw reader) in a `CappedEntryInputStream` that enforces the uncompressed size declared in the central directory; a zip whose central `usize` lies smaller than its real payload now throws instead of letting `extractSpec` write the extra bytes, and an entry that expands past its declared size fails the install instead of being silently truncated
- fix(import): `ModImporter.deleteSlots` validates each key with `isSafeKey` (no `..`, separators, controls or dot-leading internal names) before building payload/package paths, ignores duplicate keys, and removes the key's `.backup` folder; `packDir` and `libDir` apply the same guard, closing the `deleteSlot("../Mod")`-style escape from the public API
- fix(map): `MapImporter.importZip` replaces the destructive delete-first swap with transactional `replaceMapFolder`: it finds an existing folder case-insensitively, renames it into `.old/`, restores it if placing the new content fails, and deletes the aside copy only after success (no stranded `.old` documents or lost map on failed replace)
- fix(meta): `Toml` now caps array / inline-table nesting at 64 and catches `StackOverflowError`, so a crafted `Mod_Information.toml` with deeply nested `[` or `{` returns null metadata instead of crashing the import with a stack overflow
- fix(meta): `ModImporter.tagGet` decodes the element body with a real `tagValue` scanner: CDATA stays verbatim (including markup and `&amp;` text inside it) while entities in text outside CDATA are decoded, comments and nested tags are dropped, and mixed `<![CDATA[...]]> tail` values no longer lose the tail or get regex-stripped
- fix(meta): all manager text reads (`readText`) are capped at `MAX_TEXT_BYTES = 1 MiB`, so a legacy package with a huge `mod.txt`/`mod.json` no longer loads the whole file into memory during list/install; legacy `installZip(InputStream)` now uses the same 1 GiB cap as `importArchive` and reports `toobig`
- fix(meta): `installPackage` cleans the display fields before writing `.ffm-meta` (`name`, `authors`, `license`, `description`, `bundleMember`), so bidi/control characters from TOML metadata are never stored in the metadata file even though reads also clean them; temp folder names use `nanoTime` to avoid same-millisecond collisions
- fix(docs): `ModPack.validate` excludes junk entries (`.DS_Store` etc.) from the doc-file lookup, so a `[[docs]]` entry pointing at a junk file warns `nodoc` instead of being accepted and then missing from the stored package files
- tests: `PureTest` adds 22 checks (mixed CDATA/entity `tagGet`, `isSafeKey`, huge `mod.txt` name read, transactional map replace with case-insensitive folder and `.old` cleanup) → 235; `ModPackTest` adds 19 checks (TOML depth limits, junk doc rejection, patched central `usize` enforcement and install reject, cleaned stored metadata) → 562; `TakeoverTest` stays 53

### Text hardening (adversarial pass on strings, localisation and metadata)
- fix(l10n): aapt2 trims leading/trailing spaces and collapses space runs in unquoted `<string>` values, so labels such as `Installed mods: ` lost their trailing space and the stats bar rendered as `Installed mods:3`; `gen_l10n.py` now emits boundary spaces and runs longer than one as `\u0020`, and tabs / CR / control characters as escapes
- fix(l10n): the Indonesian and Hebrew tables are also written to `values-in` and `values-iw`, because Java's `Locale` maps `id` to `in` and `he` to `iw` and resource matching then looked for the legacy qualifier (both languages used to fall back to English in the picker)
- fix(l10n): `tf()` in `ModManagerActivity` and `ModImportActivity` formats with `Locale.US`, keeping `%d` digits consistent with the counts concatenated as text (Arabic/Persian locales no longer mix numeral systems)
- fix(l10n): `MapImporter.describe` used six keys (`map_code`, `map_dir`, `map_files`, `map_state`, `map_codesfile`, `map_state_missing`) that were never defined, so all languages showed hard-coded English; added them to round 10 (translated in zh-rCN, zh-rTW, ja, ko, ru; 304 keys in total)
- feat(l10n): `gen_l10n.py` now validates format placeholders against English for every language (conversion types, argument positions, no mixed positional/automatic, contiguous positions, no stray `%`), scans `tf(...)`, ternary picks and `t(c, "key")` calls, requires every `ERR_*`/`WARN_*` code of `ModPack` to have a `mm_err_`/`mm_warn_` key, rejects control/bidi characters in the tables and fails keys with placeholders that are not passed through `tf`
- fix(meta): `ModImporter.jsonGet` is a real JSON string scanner — it decodes `\" \\ \/ \b \f \n \r \t \uXXXX`, ignores a key name quoted inside another string value and skips escaped quotes (legacy `mod.json` names such as `Cafe "Bar"` used to be cut at the first escaped quote)
- fix(meta): `ModImporter.tagGet` accepts attributes (`<name lang="en">`), CDATA, XML entities and numeric references, ignores commented-out tags, strips nested markup and rejects tag prefixes such as `<namespace>`; `MapImporter.mapName` decodes entities the same way
- fix(meta): `ModImporter.esc` (index JSON writer) escapes control characters as `\b \f \n \r \t \u00XX` and U+2028/U+2029, so names from legacy `mod.txt` can no longer produce invalid JSON
- fix(ui): `ModImporter.cleanDisplay` drops bidi overrides/isolates and zero-width marks, replaces control characters with spaces and lone surrogates with U+FFFD; applied to mod names and descriptions, map names, doc titles, link titles and `label()`, so a crafted metadata name cannot reverse or hide its row
- fix(meta): `safeName` replaces C0/C1 controls and bidi controls and strips trailing dots; library key truncation uses the new surrogate-safe `cut()` (no split emoji at the 48/100-char limits, including bundle member keys and bundle doc folders)
- fix(docs): `ModPack.readDoc` strips a leading UTF-8 BOM from `README.md` / `DOCS` pages; `compareNumeric` strips leading zeros so `1.02` and `1.2` compare equal in game version bounds
- tests: `PureTest` adds adversarial cases for `jsonGet`, `tagGet`, `cleanDisplay`, `safeName`, `cut`, `esc`, `xmlDecode`, BOM stripping and leading-zero version compare (157 checks)

### Code review round 1 (zip limits, legacy archive names, metadata spoofing, map delete, launch guard)
- fix(map): `MapImporter.extractZip` replaces the naive `startsWith("/") || contains("..")` filter (which rejected harmless names like `map..v1` and missed spec path rules) with `ModPack.normEntry`, drops entries with ASCII control characters, and enforces limits for entry count (4096) and unpacked size (256 MB per entry / 512 MB total) so a crafted map zip cannot act as a zip bomb or fill storage; streams are now closed in `finally` blocks so a failed entry no longer leaks file handles
- fix(archive): legacy zip entry names stored in a non-UTF-8 code page (GBK/CP437) were listed correctly via the IBM437 fallback, but opening them failed because `ZipFile(File)` and `ZipInputStream` look names up after UTF-8 decoding; `ArchiveSource.open` now falls back to a raw reader that reads the local header and compressed bytes at the central-directory offset (`Entry.localOffset` / `compressedSize`), covering both file and in-memory archives
- fix(map): `MapImporter.remove` accepted any string as `code` (so `../x`-style values were resolved against the maps root) and failed to delete hand-copied folders whose on-disk name only matched in lower case; added `safeMapSegment` (single visible folder segment, no separators/controls/leading dot) and `findMapDir` (case-insensitive lookup of the real folder)
- fix(meta): a crafted `.ffm-meta` could set `id` / `idAccepted` to another library key, and `readMeta` returned `version`, `gameVersion`, `gameMin/Max`, `archive`, `warnings`, `source`, `time`, `bundle`, `requires` raw; the metadata id must now equal the directory name, spoofed `idAccepted` is cleared, all display-only fields and `requires` tokens pass `cleanDisplay`, and `metaName` / `ModEntry.label()` clean their fallbacks
- fix(ui): closed remaining raw display gaps — mod list / detail header and delete dialog slot id, requires chips, warning text fallbacks, `updateLabel`, single-import key, `keyDisplay`, toasts, `ModImportActivity` updateLabel / warnText / single key; map import snack code cleaned
- fix(takeover): crash text and `describe()` truncation could split a surrogate pair at the 4000 / 3800-character caps; added surrogate-safe `cutText`, bounded `takeCrash` reads to 64 KB (a tampered `.ffm-crash` is no longer loaded whole) and saturated the failure counter so a crafted huge value cannot overflow `fails + 1`
- fix(import): `importArchive` streamed an incoming archive of unlimited size into the temporary file; the copy is now capped at 1 GiB and reports `toobig`
- fix(import): an update backed up the old payload only after overwriting the package directory, and ignored backup failure; the backup now runs before any package files are replaced, aborts with `save` when it fails, and cleans up a partial backup
- fix(launch): `ModGateActivity.startGame` now atomically refuses to start the game a second time in the same process (returns true as "already started" so the caller finishes) and rolls the latch back if `startActivity` throws, preventing a double SDL initialisation from a repeated tap or recreated gate
- tests: `PureTest` adds 27 checks (map zip slip / limits-safe extraction, map segment and case-insensitive folder lookup, metadata spoofing / cleaning, GBK-named zip read from memory and file) → 213; `TakeoverTest` adds 3 checks (surrogate boundary in crash text and describe) → 53; `ModPackTest` remains 543

### Text hardening round 3 (invisible marks, tag scan, map codes, log lines)
- fix(ui): `cleanDisplay` turns U+2028/U+2029 line/paragraph separators into spaces and drops the remaining invisible format marks (U+180E, U+2061..U+2064, U+206A..U+206F, U+FFF9..U+FFFB) and the whole Unicode TAG block U+E0000..U+E007F (supplementary pairs), closing the last routes for hidden or line-breaking metadata names while keeping emoji / regional-indicator flags intact
- fix(meta): `safeName` replaces those line separators, invisible format marks, U+200B / U+2060 / U+FEFF and tag-character pairs with `_`, so library keys derived from legacy archive names cannot carry hidden or line-breaking characters
- fix(meta): `ModImporter.tagGet` is now a real scanner: it skips comments, CDATA sections, processing instructions, declarations and quoted attribute text while locating `<tag>` and its closing tag, so a `<name>` mentioned inside another element's CDATA or attribute value can no longer spoof the value; comments inside the value are dropped, CDATA stays verbatim, a plain `<` in text still reads and self-closing tags with attributes return empty
- fix(ui): a map folder whose name is not a 4-alphanumeric code (copied in by hand) is cleaned on display — `MapEntry.display` fallback, `MapImporter.describe` code/folder and the map row subtitle / delete dialog now pass `cleanDisplay`
- fix(log): `LogStore.event` writes one cleaned line per event (`cleanDisplay`), so provider file names with newlines or bidi controls cannot inject fake timestamped lines into the event log
- tests: `PureTest` adds 16 checks (tagGet CDATA/attribute/comment/less-than/PI/self-closing spoofing, U+2028/U+2029/tag/annotation cleaning, flag emoji kept, safeName separators / tag chars / zero-width, map entry code fallback) — 186 checks

### Text hardening round 2 (state files, map text, dialog details, locale casing)
- fix(meta): `ModImporter.readText` and `MapImporter.readText` strip a leading UTF-8 BOM, so `.ffm-meta`, `.ffm-enabled`, `.ffm-order`, `CustomMapCodeNames.txt`, `.ffm-map-order` and legacy `mod.txt` / `mod.json` still parse when a Windows editor saved them with a BOM (previously the first enabled key / order code was silently dropped and a BOM code-table line was duplicated on rewrite); new `ModImporter.stripBom` keeps the rule in one place
- fix(map): `MapImporter.writeCodes` no longer turns the trailing newline of `CustomMapCodeNames.txt` into an extra blank line on every rewrite, and drops a leading BOM; the rewrite moved to the pure `rewriteCodes(text, want)` (keeps comment / blank lines in place, idempotent, skips duplicate wanted codes), `readCodes` / `readOrder` now go through pure `parseCodes` / `parseOrder`
- fix(map): `MapImporter.mapName` uses `ModImporter.tagGet` instead of its own loose regex — a commented-out `<name>`, a `<names>` / `<namespace>` prefix tag or a CDATA section could previously spoof or blank the scenario name
- fix(ui): dialog and report details (error dialogs, bundle report member labels and detail brackets, batch file names, overlay override paths), detail-page metadata values (archive name, row/title version strings, doc language / file subline) now pass through `cleanDisplay`, so bidi or control characters in archive entry names or provider file names cannot reverse or hide dialog text
- fix(meta): `ModImporter.overlayOverrides` splits a report row on the first three tabs only and strips a trailing CR, so a tab inside a relative path no longer truncates the path column
- fix(l10n): `Ui.sectionHeader`, `Ui.flatButton`, the tab bar and the snackbar action upper-case with the selected UI language (`L10n.activeLocale()`) instead of the system locale / `setAllCaps` — a Turkish system locale no longer yields dotted `İ` in English labels or dotless `I` in Turkish ones; `L10n.set(null, tag)` clears the string cache before returning
- tests: `PureTest` adds 13 checks (BOM strip, `parseCodes` / `parseOrder`, `rewriteCodes` comments / blank lines / idempotence, `mapName` comment / CDATA / prefix / bidi, overlay path with a tab) — 170 checks

### Launch gate: the manager now opens before any `.so` is loaded
- feat(launch): new `ModGateActivity` is the `MAIN`/`LAUNCHER` activity — a plain `Activity` that never touches SDL; `onCreate` only logs, installs the crash hook and asks `Takeover.onBoot()`. Entering the manager therefore happens with no native library loaded, so `libmain.so` reads `Mod/` only after the player is done choosing mods (previously `MyGame` extended `SDLActivity` and `super.onCreate` loaded `SDL2*` + `libmain.so` before the manager appeared)
- feat(launch): the game's own `MyGame` (the original `SDLActivity` subclass) is kept untouched in the game dex; the patch stops deleting `MyGame.smali` (`patch_worktree.py` restores it from `core/backup/MyGame.smali.orig` when missing) and its manifest entry becomes `exported="false"`; the launcher entry is renamed to `ModGateActivity`
- feat(launch): the single game entry point `ModGateActivity.startGame(Activity, String)` starts `com.windowsgames.firefight.MyGame` by class name (`Intent.setClassName`); the manager sources no longer reference `SDLActivity` and the compile-time stub `core/stub/org/libsdl/app/SDLActivity.java` is removed
- refactor: `MyGame.rootOfStatic(Context)` moved to the new `Sandbox.rootOf(Context)` (used by `MapImporter`, `ModImporter`, `ModManagerActivity`)
- feat(manager): "Start game" (overflow menu and Back on the list page, dirty or not) calls `ModGateActivity.startGame()` directly — no "Restart now" dialog, no `.ffm-skip-takeover` write, no `Process.killProcess`; a manager UI failure also falls back to starting the game directly
- fix(launch): when a new gate appears in a process where the game already ran, the takeover is skipped and the game starts directly, so SDL2 is never initialised twice in one process
- build/verify: `build.ps1` is 7 steps (`[2/7]` runs `patch_worktree.py`, stub compile removed); `verify_apk.ps1` G5 checks `launchable-activity=ModGateActivity`, G6 checks `ModGateActivity`/`Sandbox` are in the injected dex and `MyGame` is not (no shadowing), G9 checks all four activities; `smoke_test.ps1` launches `ModGateActivity`

> 0.2.0 发行说明：原内部迭代号 0.2.1、0.2.2 已全部并入 0.2.0，界面、日志与产物名统一为 `0.2.0` / `ffm-0.2.0` / `Firefight-Mod-Manager-13.4.1-mgr0.2.0.apk`。下文按主题合并列出整个 0.2.0 的内容。

### Polish before release (previously tracked as 0.2.1 / 0.2.2)
- style(theme): palette is the `#858177` grey-olive family — light `toolbar/primary/fab` `#858177`, `primaryDark/accent` `#625E54`, icon background/foreground `#E5E3DA`/`#625E54`, chip `#EDEBE2`/`#5A5646`, chip ok `#E6EADF`/`#4C5940`, chip missing `#F3E6E1`/`#8A4B3A`, selected row `#EDEBE2`; dark `toolbar` `#514E46`, accent `#B5B1A4`, icon `#3A3833`/`#C7C3B6`, chip `#3B3934`/`#DAD6C9`; the tab indicator uses `primaryDark` like the tab text, and the status bar band follows the toolbar colour
- fix(ui): status bar is painted in the toolbar colour and the navigation bar follows the window background (`applySystemBars` + `LayerDrawable` root background with a band of `insetTop` px in the toolbar colour), fixing the white clock/battery on the light background; also works on Android 15/16 where `setStatusBarColor` is ignored
- fix(ui): sizes (list header total, mod/map rows, details page, delete dialog) are formatted adaptively (`N B`, `N.N KB`, `N.N MB`, `N.NN GB`) instead of every small value reading `0.0 MB`
- fix(ui): the extension icon (`MdIcons.EXTENSION`) is a solid puzzle piece (Material `extension` path) instead of the thin outline that read as a missing-image placeholder
- fix(meta): `ModPack.gameCompatibility` follows package spec 0.2.0 section 6.3 strictly — only a declared `min` / `max` bounds the range; `target` is never used as a fallback, so a mod without `min`/`max` shows no warning against another game version; `gameCompatRange(min, max)` returns `min ~ max` / `min+` / `<= max` / empty
- fix(manifest): `ModManagerActivity` and `ModImportActivity` set `android:enableOnBackInvokedCallback="false"` — targetSdk 36 opts into predictive back, which bypassed `onBackPressed()`, so Back on a details page finished the whole manager instead of returning to the list (`patch_worktree.py` + worktree manifest; `verify_apk.ps1` G9 checks the attribute)
- fix(import): `displayName(Uri)` (manager) and `fileName(Uri)` (`ModImportActivity`) query `OpenableColumns.DISPLAY_NAME` first — DocumentsUI returns document ids such as `msf:40` as the last path segment, which used to become the archive name and the legacy library key
- perf(ui): the mod and map search boxes debounce the row rebuild by 150 ms (`scheduleSearch`) instead of re-rendering on every keystroke

### Added before release (overlay report, batch import, system entry)
- feat(overlay): `Mod/` rebuild is skipped when the enabled sequence and every payload/meta fingerprint are unchanged; `Mod-disabled/.ffm-overlay` stores the signature on line 1 and one `O<TAB>loser<TAB>winner<TAB>relPath` row per overridden file. New helpers `ModImporter.overlayOverrides(libRoot)` and `overlayCounts(libRoot, key)`
- feat(ui): mod rows show override chips (`Overrides N file(s) of earlier mods` / `Overridden by later mods: N file(s)`); the detail page lists the overriding files with the previous owner and the files overwritten by later mods, or "Shares no file name with other enabled mods"
- feat(ui): the detail page compares the running game version (`PackageManager.versionName`) with `game_version` (`ModPack.gameCompatibility`, result `low` / `high`) and shows a warning card when a declared `min` / `max` bound is violated
- feat(import): re-installing an existing library key is reported as an update (`ImportOutcome.replaced/oldVersion/newVersion`, `MemberReport` likewise) in the snackbar, the bundle report and the import log
- feat(import): the mod picker allows selecting several archives at once (`EXTRA_ALLOW_MULTIPLE`); the manager imports them in order and shows one batch report (per-archive summary, updates, failures)
- feat(import): `ModImportActivity` is localized through `L10n`, uses `ModImporter.importArchive` (same validation, warnings, bundle report, upgrade notice as the manager), accepts several URIs (`EXTRA_STREAM` list / `ClipData`) and shows the result in a dialog
- feat(manifest): `ModImportActivity` also handles `.ffmods` (bundle) for `content://` and `file://` VIEW intents (`patch_worktree.py` + worktree manifest); `verify_apk.ps1` checks both suffixes
- feat(meta): `.ffm-meta` stores `bytes=` next to `files=`; `ModImporter.readMeta` returns the cached `files`/`bytes` (`statsCached`) and only walks the directory when either is missing; `finishInstall` collects both in a single walk
- chore(l10n): round 10 — 21 new keys (upgrade notice, batch report, overlay report, game version notice, import dialog, map detail keys), 304 keys in total; zh-rCN, zh-rTW, ja, ko and ru complete, the rest fall back to English

### Base 0.2.0 work

### Added
- feat(modpack): spec 0.2.0 — `ArchiveSource` (central-directory listing with Zip64, entry streams over bytes or a file, SHA-256) and `BundleReader` (one archive may hold up to 32 mod members, validated and installed member by member); new reject codes `toomany`, `toobig`, `conflict` and warning codes `dup_id`, `badreq`; entry limit 4096, 256 MiB per entry, 512 MiB total, expansion ratio 100, 512 KiB metadata
- feat(modpack): `requires = ["id", ...]` in `Mod_Information.toml` — 1-64 char ids, invalid entries skipped with `badreq`, duplicates dropped, stored in `.ffm-meta`
- feat(mods): library list model — every installed mod (enabled or not) keeps its full payload in `Mod-disabled/<key>/`; `Mod/` is a derived overlay rebuilt in list order (a later mod overrides files of an earlier one) inside a temp folder that is renamed into place
- feat(mods): `ModDeps` — dependency closure on enable (prerequisites enabled first and moved directly above the dependent, undoable), missing-token and cycle reporting (`A -> B -> A`), dependents lookup for disable/delete prompts
- feat(bundle): import report per member (ok / warn / rejected with code and detail), bundle-level `README.md` and `LICENSE` kept under `Mod-disabled/.ffm-pack/.bundle/<base>_<hash8>/`
- feat(ui): 2016-era Material Design UI — `Theme` (light/dark tokens, orange primary), `MdIcons` (28 hand-drawn Material icons), `Ui` factory (cards, ripples, chips, switches, search bar, FAB, snackbar), rewritten `ModManagerActivity` (toolbar + tab bar Mods / Maps / About, card rows with drag handle, numbered order, prerequisite chips, overflow menu, Undo snackbars, detail/docs/meta/help/author/licence subpages)
- feat(maps): one list order — `.ffm-map-order` is the single order, the enabled maps in that order are projected to the game's code list (at most 27), `setEnabled` / `moveMapTo` / `remove` / `importZip` keep order and projection in step
- chore(l10n): round 9 — 43 new keys (order/stacking/requires help, new error/warning/report texts, dependency prompts), 283 keys in total, 16 languages complete, the rest fall back to English

### Changed
- refactor(ui): mods and maps share the same single-list interaction — drag the handle or use the overflow menu (move up / move down), the row number is the list position, and map rows show their in-game load number next to it
- refactor(importer): `installPackage` keys — accepted `id`, otherwise `name_archiveBase` for spec packages, the archive base for legacy members; multi-member bundles append `@<escaped member dir>` (UTF-8 `%XX`, at most 64 chars, total key at most 100); single-member bundles keep the base key
- refactor(importer): classic single-folder archives (`SomePack/mod.txt`) are now a one-member bundle; a root `mod.txt` wins over sub folders; a `Mod/` payload beside a stray `mod.txt` (or a `Mod/` folder beside a folder-root `mod.txt`) is a `conflict`
- fix(ui): the snackbar sits above the floating action button so the Undo label is never covered
- test: `ModPackTest` updated to the 0.2.0 semantics and extended (requires, conflict, bundle members and keys, duplicate ids, member isolation, bundle docs, 4096-entry and 32-member limits, declared-size `toobig`, file-backed `ArchiveSource`) — 543 checks; `PureTest` (119 checks) covers `ModDeps`, member-key escaping, `gameCompatibility` / `gameCompatRange`, the overlay report parser and counter, the `.ffm-meta` cache/fallback and the human-readable size formatter; `TakeoverTest` 50 checks; `verify_apk.ps1` checks the new classes in the dex and the new strings
- feat(launch): the manager takes the game launch over directly — `MyGame` starts `ModManagerActivity` right after `super.onCreate` instead of showing the 15-second prompt; the title-bar button becomes `[Start game]` (`mm_start_game`, 28 languages) and the pending-change dialog offers "Restart now"
- feat(launch): `Takeover` marker files under the sandbox root (`.ffm-takeover`, `.ffm-skip-takeover`, `.ffm-manager-fg`, `.ffm-takeover-fails`, `.ffm-crash`) with a boot decision table: a takeover that never became ready or a session that died inside the manager makes the next launch boot straight into the game (safe boot) and bumps the failure counter; a ready manager resets it; "Restart now" writes the one-shot skip marker so the next launch goes straight into the game
- feat(logs): the whole takeover is logged to `LogStore` and logcat (tag `FFM`) — SDL init result, boot decision and reason, manager start time/failure, manager ready time, resume/pause, start-game marker, failed UI build
- feat(logs): `MyGame` installs a default uncaught-exception handler that writes the exception into the current log and a `.ffm-crash` marker (copied into the next log); `ModManagerActivity` logs and finishes instead of crashing when building its UI fails
- test: `TakeoverTest` (offline JVM cases for the boot decision table and marker files) wired into `core/tools/test/run.ps1`; two more `applyOrder` cases in `PureTest`

### Changed
- perf(lists): the mod and map filters scan once per keystroke and return the matching positions, so each row takes its number from its position instead of searching the list again, and the counter shares the same result; the maps tab reads the load order once per build and each card looks its position up in that map instead of re-reading the code table and listing the map folders
- perf(l10n): resolved resource ids and resolved strings are cached per language (cleared when the language changes); the light/dark palettes are shared constant arrays instead of a new `int[5]` per colour lookup
- perf(ui): decoded map thumbnails go through a 4 MB `LruCache` keyed by path, file stamp and pixel size, so typing in the search box or switching tabs no longer decodes every preview again
- perf(logs): `LogStore` appends only the new lines to the log file it already wrote instead of rewriting the whole buffer on every event, and reuses one timestamp formatter
- perf(map): `listedPresent` and `permuteList` use hash-set lookups, `mapName` keeps one compiled pattern, `ModImporter.applyOrder` places ids in one pass without shifting the pool, and `ModImportActivity` closes its input stream
- fix(launch): uncaught takeover failures can no longer close the app — every step in `MyGame.onCreate`, the takeover decision and `startActivity` is guarded, and a failed start logs and lets the game continue
- fix(launch): the takeover never re-initialises SDL2 in one process — closing the manager with no pending change only resumes the one `MyGame`/`SDLActivity`, and "Restart now" ends the process so the next launch gets a fresh SDL2 init; `MyGame` logs the live `SDLActivity` count (`liveSdl=`) and warns if a second instance appears (the old in-place restart bug); `quitGame()` logs a failing `killProcess`
- fix(perms): declare `MANAGE_EXTERNAL_STORAGE` (plus legacy `READ_EXTERNAL_STORAGE` up to API 32 and `WRITE_EXTERNAL_STORAGE` up to API 29) in the patched manifest — the game does not declare them, so on Android 11+ the "All files access" page the manager opens had a disabled toggle and could never be granted
- test(smoke): `smoke_test.ps1` defaults to the real package id `com.windowsgames.firefight`; `verify_apk.ps1` checks the storage permissions are declared
- removed: the launch prompt (`PROMPT_SECONDS`, `showPrompt`, countdown) in `MyGame`; the `mm_prompt_*` strings stay in the tables but are unused

## [0.1.4] - 2026-12-31

### Added
- feat(modpack): read Firefight mod packages per the published specification v0.1.0 — central-directory checks (encryption, compression method, symbolic links, duplicate paths), the payload-root rules of section 5, metadata validation of sections 6 and 10, and the DOCS index of section 7
- feat(modpack): TOML v1.0 reader (`Toml.java`: multi-line strings, literal/quoted/dotted keys, hex/octal/binary integers, `inf`/`nan`, date-times, duplicate-key detection) and the package reader (`ModPack.java`, plain Java without Android dependencies)
- feat(mods): per-mod details page showing `id` (when accepted), `name`, `archive`, `version_name`, `version_code`, `spec_version`, `game_version` (with `min`/`max`/`dev`), `authors`, `license`, `description`, `links`, the import warnings and the `DOCS` pages, with a plain-text document viewer
- feat(mods): warn after an import that carried warnings; a rejected import names the cause together with the offending field or entry
- feat(mods): accept `.ffmod` in "open with" (matched by file-name suffix)

### Changed
- refactor(importer): one install path for spec and legacy packages — payload files go to `Mod-disabled/<key>/`, package files (metadata, `README.md`, `LICENSE`, `DOCS/`) to `Mod-disabled/.ffm-pack/<key>/`; the library key is the accepted `id`, otherwise the pair `name` + archive file name; legacy packages use the archive base name and keep the `meta_missing` warning
- fix(modpack): archives carrying several mods (a bundle) are rejected with `bundle`, and an archive without `mod.txt` with `nomodtxt`; they used to be installed as several mods or as one loose mod
- refactor(meta): `.ffm-meta` stores `archive`, `idAccepted`, `gameMin`/`gameMax`/`gameDev` and `specVersion` as a string; `homepage`/`updateCode` removed (the format uses `links` and the `game_version` table)
- chore(l10n): 239 keys; round 7 rebuilt for the published error and warning codes (23 keys, ten main languages complete, the rest fall back to English)
- perf(modpack): `normEntry` scans segments in place instead of `split("/")`, UTF-8 segment lengths are counted from the chars, ASCII case-insensitive compares no longer build substrings or lower-case copies, and `decodeName` decodes each entry name once
- perf(modpack): `ModPack.view(File)` returns links and docs in one pass — stored files listed once, metadata parsed once, doc paths resolved through a map instead of a per-segment directory walk; `listDocs`/`listLinks` delegate to it and the details page calls it once
- perf(importer): one walk for file count and byte size (`stats`), archive buffer sized from the source file when its path is passed, set lookups for kept/junk entries, `installed.json` written once per install
- fix(io): metadata readers close their stream on every path; metadata, order and index files go through one writer that closes in `finally`
- removed: dead legacy helpers in `ModImporter` (`extractZip`, `commonRoot`, `stripPrefix`, `isJunkPath`, `uniqueId`, `readModJson`)

## [0.1.3] - 2026-10-15

### Changed
- fix: closing the manager with no pending change ends the manager only and leaves the game running
- fix: the map display order and the in-game load order are independent; typing a load number moves the map to that position

## [0.1.2] - 2026-10-14

### Added
- feat(about): about sub-pages inside the manager, licence text compiled in
- feat(ui): own light/dark palette; exit dialog with "restart now" / "back to the manager"

### Changed
- chore(licence): MIT licence text
- fix(ui): no restart prompt per change; a pending change is applied on the next game launch

## [0.1.1] - 2026-10-13

### Added
- feat(mods): search row, display numbers, jump to a row, map thumbnails
- feat(l10n): 28 languages

## [0.1.0] - 2026-10-11

### Added
- feat: mod manager sources (three tabs, mod and map import), portable build scripts, deployment docs
