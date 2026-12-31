# Development log

**English** | [中文](../zh-CN/history.md)

This is a record of "why the code looks the way it does". It reads fine backwards too: every
section notes the **problem of the moment -> how it was located -> how it was fixed**.

> Note: the version number is back at `0.2.0` (no bump before the first release). The 0.2.1 / 0.2.2
> labels in rounds 21 and 22 were internal iteration markers only; everything is folded into 0.2.0,
> and code, logs and artifact are `0.2.0` / `ffm-0.2.0` / `Firefight-Mod-Manager-13.4.1-mgr0.2.0.apk`.

---

## Round 29: code review continued -- map code detection, overlay path conflicts, transactional moves, log sinks, drag cancel

**Problem**: the user asked to continue. This pass re-read `LogStore`, `L10n`, `Ui`, `Sandbox`, `Perms`, `ModManagerActivity` and the slot/overlay/import code of `ModImporter`, finding these real defects:

* **`MapImporter.detectCode` had dead `looksLikeMap` logic**: it ended with `if (fromZip != null && looksLikeMap(dir)) return fromZip; return fromZip;`, so any zip named with four alphanumerics (for example `ABCD.zip` containing only `notes.txt`) was accepted as map `ABCD`; `looksLikeMap` also returned true for any directory, making the content check meaningless.
* **Failed map deletes still rewrote the projection**: `MapImporter.remove` only set `ok = false` when deleting the folder failed but still removed the code from `.ffm-map-order` and `CustomMapCodeNames.txt`, leaving a map folder on disk that silently became disabled.
* **File/directory type conflicts between mods broke overlay rebuilds**: when an earlier mod had directory `a/` and a later mod had file `a` (or vice versa), `mkdirs` / `FileOutputStream` threw in `copyPayload`, `rebuildOverlayLocked` abandoned the whole build, yet the UI showed the mods as enabled.
* **Reinstalling a same-signature mod could skip the overlay rebuild**: the signature only covered key, file count, bytes and `.ffm-meta` mtime/length, so an overwrite with the same payload size within the same millisecond matched the old signature; additionally an externally wiped `Mod/` was still treated as current when the signature line matched.
* **State-file keys were unvalidated and migration could overwrite a payload**: `enabledIds` / `readOrder` accepted any line; with an empty enabled list `migrateLocked` targeted `"Mod"` even when `Mod-disabled/Mod` already held data, and `moveData` deleted that folder first; `orderIds` also ran without the lock or migration.
* **`moveDir` deleted the old directory before placing the new one**: during a mod update the old payload/package folder was removed by `deleteTree(dst)` before rename/copy succeeded, so a failure lost the old version.
* **Log pruning and sinks disagreed**: `prune` never cleaned the fallback directory when `publicDir` existed; a successful MediaStore `insert` followed by a null stream or failed write left an empty row; a successful fallback write was not recorded as the active sink, so every later event rewrote the whole buffer and retried MediaStore; log directories checked existence but not writability.
* **Platform details**: `Sandbox.rootOf` only checked existence/mkdirs, so a non-writable hardcoded `/storage/emulated/0/...` path blocked the real fallback; `Perms.request` failed silently on OEM builds lacking `MANAGE_APP_ALL_FILES_ACCESS_PERMISSION`; `L10n.applyOverride` cached a configuration context created from an Activity.
* **Cancelled drags still committed reorders**: list drags handled `ACTION_CANCEL` like `ACTION_UP` and called `endDrag`; `keyDisplay` concatenated an overlay-report key into a path unchecked.

**Fix**:

* `MapImporter`: `detectCode` only uses the filename fallback when `fromZip != null && looksLikeMap(dir, 3)` and otherwise returns null; `looksLikeMap` recursively checks visible folders and skips hidden / `__MACOSX`; `remove` logs and returns `fail` before touching order/code files when folder deletion fails.
* `ModImporter`: `copyPayload` removes the opposite-type destination on file/directory conflicts, drops stale `owners` subtree entries and records the override; `rebuildOverlayLocked(c, force)` adds `force` plus a `hasData(mod)` check, with install and delete using force; `enabledIds` / `readOrder` filter with `isSafeKey`, `migrateLocked` validates the id and refuses to overwrite an existing payload, and `orderIds` locks and migrates; `moveDir` renames an existing destination to a hidden aside folder first and `restoreMoved` restores it on failure.
* `LogStore`: `prune` uses `pruneDir` for both the public and fallback directories; MediaStore write failures call `delete(u, null, null)`; a successful fallback write assigns `file = f` so later events append only new lines; `usableDir` requires `canWrite()` in `publicDir` / `fallbackDir`.
* `Sandbox` / `Perms` / `L10n`: `usable` requires writable candidate directories; API 30+ startup failure falls back to `Settings.ACTION_APPLICATION_DETAILS_SETTINGS`; `applyOverride` uses `getApplicationContext()` for the configuration context.
* `ModManagerActivity`: `ACTION_CANCEL` calls new `abortDrag()` and restores row visuals (translation, alpha, elevation); `cancelDrag` restores too; `keyDisplay` reads metadata only when `isSafeKey(key)` holds.
* Tests: `PureTest` adds `testReviewRound3` with 10 checks (`detectCode` rejects folder-only/non-map fallback, accepts image/nested/world.dat maps, overlay file↔directory conflict replacement) -> 245; `ModPackTest` stays 562 and `TakeoverTest` stays 53.

**Result**: `test/run.ps1` all green (`PureTest` 245, `ModPackTest` 562, `TakeoverTest` 53); `build.ps1` -> BUILD OK (`classes4.dex` 217844 bytes, APK 593,030,627 bytes / 565.6 MB, SHA-256 `3A62BC6FE582CB8BB61105B009A90435D5083FA52DB6975629FD4E864F35468E`); `verify_apk.ps1` -> RESULT: PASS (G2..G9 all 0, 304 ffm_ resources). Version remains `0.2.0`, not committed.

---

## Round 28: code review continued -- declared size enforcement, library key validation, transactional map replace, TOML depth, mixed CDATA

**Problem**: the user asked to continue the code review. This pass swept `ArchiveSource`, `ModImporter`, `MapImporter`, `ModPack`, `Toml` and `tagGet` again and found these real defects:

* **The central-directory declared size was never enforced while reading**: `ArchiveSource.open` handed out raw `ZipInputStream` / `ZipFile` / `openRaw` streams, while `validate` only used central `usize` for the limits and expansion ratio. A zip whose central `usize` was patched smaller (or a deflate stream expanding past its declared size) was still written in full by `extractSpec`, bypassing the 512 MB total cap and making validation decorative.
* **`deleteSlots` / `packDir` / `libDir` built paths straight from a key**: public callers could pass `../Mod` or internal folder names so `new File(lib, id)` deleted outside the library (for example the map or `Mod/` overlay); duplicate keys made the second delete fail and turned the overall result into `false`; `.backup/<key>` folders were also left behind after deleting a mod.
* **Map import replacement deleted the old map before placing the new one**: on an existing folder `MapImporter.importZip` renamed it to `.old/`, fell back to `deleteTree(dst)` when that rename failed, and had no rollback when copying the new content failed; every successful replace also left an `.old/` copy behind. The destination check only used the exact upper-case path, so a lower-case folder `abcd` on disk ended up alongside a new `ABCD`.
* **TOML arrays / inline tables had no nesting depth limit**: `Toml.value/array/inlineTable` were purely recursive; a crafted `Mod_Information.toml` with tens of thousands of `[` or `{a=` threw `StackOverflowError` (only `RuntimeException` was caught), crashing the import instead of returning `badmeta`.
* **`tagGet` only special-cased a value that started with CDATA**: `<name><![CDATA[A <b>]]> tail</name>` fell through to the generic path where `replaceAll("<[^>]*>"," ")` stripped `<b>` inside the CDATA, dropped the `tail`, and `xmlDecode` decoded `&amp;` inside the CDATA that should stay literal.
* **Text reads and legacy `installZip` were still unbounded**: `readText` loaded the whole `mod.txt` / `mod.json` / `.ffm-meta` into memory, so a 200 MB `mod.txt` in a legacy package could OOM the list/import; `installZip(InputStream)` copied the stream into memory with no cap, bypassing the 1 GiB limit round 27 added to `importArchive`.
* **Fields written to `.ffm-meta` were not cleaned**: `installPackage` copied raw TOML `name` fallback, `authors`, `license`, `description` and `bundleMember` into the metadata file; reads cleaned them, but the file on disk still carried bidi / control characters. Temp folder names used milliseconds and could collide in the same millisecond.
* **Doc validation counted junk entries as usable files**: `ModPack.validate` built its `files` set without excluding `junk` (`.DS_Store` etc.); a `[[docs]]` entry pointing at a junk file passed validation, but `extractSpec` skips junk so the doc page silently disappeared from the stored package.

**Fix**:

* `ArchiveSource`: new `CappedEntryInputStream` wraps every open path (memory `ZipInputStream`, `ZipFile`, `openRaw`) and counts against `e.size` from the central directory; once the declared size is reached, one more byte from the underlying stream raises `IOException("entry exceeds declared size")`; `read()` returns null and `extractSpec` fails the install with `fail:save` and cleans its temp folder.
* `ModImporter`: new `isSafeKey` (rejects empty, dot-leading, `/`, `\`, C0/DEL controls); `deleteSlots` logs and fails unsafe keys, ignores duplicate keys and removes `backupRoot(lib,id)`; `packDir` / `libDir` share the guard. `readText` reads at most `MAX_TEXT_BYTES = 1 MiB`; `installZip(InputStream)` uses `copyCapped(..., MAX_ARCHIVE_BYTES)` and returns `fail:toobig` on `TooBigException`; `installPackage` names its temp folder with `nanoTime` and applies `cleanDisplay` to `name`, `authors`, `license`, `description` and `bundleMember` before writing metadata.
* `MapImporter`: new `replaceMapFolder(root, code, content)` finds an existing folder case-insensitively, renames it into `.old/`, restores it on a failed placement, and removes the aside copy and an empty `.old` only after success; `importZip` delegates to it and appends a `nanoTime` suffix to its temp folder name.
* `Toml`: new `MAX_DEPTH = 64`; `value(depth)` / `array(depth)` / `inlineTable(depth)` throw `IllegalArgumentException` past it, and `parse` also catches `StackOverflowError` and returns null.
* `ModImporter.tagGet`: new `tagValue(src, from, close)` scanner -- comments are dropped, CDATA is appended verbatim (no entity decoding, no tag stripping), text outside CDATA is `xmlDecode`d, nested tags become spaces and a plain `<` in text stays; replaces both the early CDATA return and the regex stripping.
* `ModPack.validate`: the doc file set filters `!e.junk`, so `[[docs]]` targeting a junk file records `nodoc` and adds nothing to `p.docs`.
* Tests: `PureTest` adds 22 checks (mixed CDATA/entity/tail values, `isSafeKey` rejections, 1.5 MB `mod.txt` name read, transactional map replace with case-insensitive folder and `.old` cleanup) -> 235; `ModPackTest` adds 19 checks (TOML deep array/inline-table rejection and 20-level acceptance, junk doc `nodoc`, patched central `usize` stream/install rejection, cleaned stored metadata) -> 562; `TakeoverTest` stays 53.

**Result**: `test/run.ps1` all green (`PureTest` 235, `ModPackTest` 562, `TakeoverTest` 53); `build.ps1` -> BUILD OK (`classes4.dex` 216072 bytes, APK 593,030,627 bytes / 565.6 MB, SHA-256 `4BA55F0866C49A0A739A41F34248CB855D57F98FE44E81B824C8584ED0F1B7FA`); `verify_apk.ps1` -> RESULT: PASS (G2..G9 all 0, 304 ffm_ resources). Version remains `0.2.0`, not committed.

---

## Round 27: general code review -- zip limits and legacy entry names, metadata spoofing, map delete paths, launch gate

**Problem**: the user asked to continue the code review. This pass moved beyond display text and swept the file / archive / launch boundaries of `MapImporter`, `ArchiveSource`, `ModImporter`, `Takeover`, `ModGateActivity`, `ModImportActivity` and `ModManagerActivity`:

* **Map zips had no unpack limits and a wrong path filter**: `MapImporter.extractZip` used a crude `startsWith("/") || contains("..")` test, which rejected harmless names such as `map..v1` but did not apply the spec path rules (drive letters / empty segments); more importantly there was no cap on entry count or unpacked size (zip bomb / storage fill), and `ZipInputStream` / `FileOutputStream` were not closed in `finally` when reading failed.
* **Legacy-code-page zip entries were listed but could not be opened**: validation decodes non-UTF-8 names with the IBM437 fallback, yet `open()` looked them up through `ZipFile(File)` / `ZipInputStream` under UTF-8, so GBK names (old Chinese packages zipped on Windows) always returned null and payload extraction failed.
* **Map delete had a traversal hole and could not delete differently cased folders**: `MapImporter.remove` resolved `new File(root, code)` directly (so a `../x` code escaped the maps root), and a hand-copied folder named `abcd` appeared as code `ABCD` while deletion looked for the upper-case path, leaving the folder on disk.
* **A tampered `.ffm-meta` could impersonate another library key and inject raw display fields**: `readMeta` trusted `id` and `idAccepted` from the file unconditionally; `version`, `gameVersion`, `gameMin/Max`, `archive`, `warnings`, `source`, `time`, `bundle` and `requires` skipped `cleanDisplay`, and `metaName` / `ModEntry.label()` kept raw fallbacks.
* **Remaining raw UI concatenations**: the mod list / detail header / delete dialog slot id, requires chip tokens, warning text fallback, `updateLabel`, single-import key, `keyDisplay`, `toast`, `ModImportActivity`'s updateLabel / warnText / single key, and the map import snack code.
* **Crash text truncation could split a surrogate pair and reads were unbounded**: `Takeover.recordCrash` / `describe` used `substring(0, 4000/3800)`, so cutting at a high surrogate wrote a lone surrogate; `takeCrash` read a tampered huge `.ffm-crash` whole; `fails + 1` could overflow from a crafted huge counter.
* **Unbounded import stream**: `importArchive` copied an incoming stream to the temporary file without any size limit, letting a shared huge file fill storage.
* **Wrong backup order on update**: `installPackage` overwrote the package directory before backing up the old payload and ignored a backup failure; if the payload move or backup failed afterwards there was no rollback.
* **Launch gate was not an atomic once-only latch**: `ModGateActivity.startGame` set `gameStarted` after `startActivity` and did not check it on entry; a fast double tap on "Start game" or a recreated gate could start `MyGame` twice in one process, violating the single SDL initialisation rule.

**Fix**:

* `MapImporter.extractZip`: uses `ModPack.normEntry` for spec path checks (skips invalid / traversal entries while keeping valid names), drops entries with ASCII control characters, and enforces `MAX_ZIP_ENTRIES=4096`, `MAX_ZIP_ENTRY_BYTES=256 MB`, `MAX_ZIP_TOTAL_BYTES=512 MB`; exceeding a limit throws IOException so the import fails and cleans the temp folder; `zin` and every `fos` close in `finally` with a single `closeEntry()` per entry.
* `ArchiveSource`: `ModPack.Entry` gains `localOffset` / `compressedSize` filled by `validate`; `open()` falls back to `openRaw(e)` when `ZipFile` lookup fails or throws, reading the local header at the central-directory offset and streaming raw stored bytes or a raw-deflate `InflaterInputStream` through `BoundedInputStream`, for both file and memory archives; the memory `ZipInputStream` hit path no longer closes its stream prematurely.
* `MapImporter`: new `safeMapSegment` (rejects empty, hidden / dot-leading, `/`, `\` and C0/DEL controls) and `findMapDir` (exact path first, then a case-insensitive scan of visible directories); `remove` validates the segment and deletes the real folder; projection and logs still use the upper-case code.
* `ModImporter.readMeta`: `id` only takes effect when it equals the directory name, any mismatch clears a spoofed `idAccepted`; all display fields and `requires` tokens pass `cleanDisplay`; the empty-name fallback is cleaned; `metaName` cleans and trims; `label()` cleans the id fallback and version.
* `ModManagerActivity` / `ModImportActivity`: all remaining spots above pass `cleanDisplay`; `toast` cleans its text; `warnText` cleans before returning.
* `Takeover`: new surrogate-safe `cutText` for `recordCrash` / `describe`; `read` is limited to 64 KB; new saturating `nextFails` capped at 1,000,000.
* `ModImporter.importArchive`: new `MAX_ARCHIVE_BYTES = 1 GiB` with `copyCapped` / `TooBigException`; over-limit removes the temp file and reports `toobig`.
* `ModImporter.installPackage`: reads the old version and runs `backup` before touching the package directory; a failed backup returns `save` without changing old files, and a partial backup directory is cleaned on copy failure.
* `ModGateActivity.startGame`: checks and reserves `gameStarted` inside a synchronized block, logs and returns true (caller still finishes) when the game already started, and rolls the latch back if `startActivity` throws.
* Tests: `PureTest` adds 27 checks (map zip traversal / safe extraction, segment validation, case-insensitive map folder lookup, meta id spoofing / field cleaning, GBK-named entry read from memory and file archives) -> 213; `TakeoverTest` adds 3 checks (surrogate boundary in crash text / describe) -> 53; `ModPackTest` stays 543.

**Result**: `test/run.ps1` all green (`PureTest` 213, `ModPackTest` 543, `TakeoverTest` 53); `build.ps1` -> BUILD OK (`classes4.dex` 213988 bytes, APK 593,026,531 bytes / 565.6 MB, SHA-256 `CDF869AD83711FE00725918B79C6CEF438F549D232379EDF4F63E02D41B3181C`); `verify_apk.ps1` -> RESULT: PASS (G2..G9 all 0, 304 ffm_ resources). Version remains `0.2.0`, not committed.

---

## Round 26: adversarial text pass III -- invisible marks and tag block, `tagGet` scan, map folder names, log lines

**Problem**: the user said to continue. This pass went after glyph-level invisible text and the remaining XML / log readers:

* **Line separators and invisible format characters still reached the UI**: `cleanDisplay` left U+2028 / U+2029 (Unicode line / paragraph separators, which Android's text layout breaks lines on, so a metadata name could break single-line labels and dialogs), U+180E, U+2061..U+2064, U+206A..U+206F, U+FFF9..U+FFFB and the whole Unicode TAG block U+E0000..U+E007F (invisible, able to hide arbitrary text in a display name) alone; `safeName` kept them in library keys too.
* **`tagGet` could still be fooled by a `<name>` inside another element's CDATA or attribute text**: the round-25 version stripped comments globally and matched the first `<name` by regex, so `<description><![CDATA[<name>Fake</name>]]></description><name>Real</name>` returned Fake; `<info note="<name>Fake</name>"/>` matched inside the attribute value; a quoted `>` in an attribute cut the match short. Comments inside the value were also left in the text.
* **Non-code map folder names were shown raw**: `MapEntry.display` returned the folder name `code` when there was no scenario name, and `MapImporter.describe`, the map row subtitle (`sub.append(e.code)`) and the delete confirmation concatenated `e.code` directly; a hand-copied folder with bidi / control characters rendered verbatim.
* **Log lines could be injected with a newline from a file name**: `LogStore.event` appended the raw message, so a `displayName(Uri)` carrying `\n` / bidi could fake timestamped lines in the event log.

**Fix**:

* `ModImporter.cleanDisplay`: U+2028 / U+2029 become spaces like `\n`; new `isInvisibleFormat(char)` filters U+180E, U+2061..U+2064, U+206A..U+206F and U+FFF9..U+FFFB (alongside the existing U+FEFF / U+200B / U+2060 and bidi controls); surrogate pairs are checked by code point and pairs in U+E0000..U+E007F are dropped, while ordinary emoji and regional-indicator flags stay intact.
* `ModImporter.safeName`: those line separators, invisible marks, zero-width characters and tag-character pairs are replaced with `_`.
* `ModImporter.tagGet` rewritten as a sequential scanner: when locating the open tag it skips comments, CDATA blocks, `<?...?>`, `<!...>` and quoted attribute text (`tagEnd` handles `>` inside quotes), and the tag name must start at a valid name start character; the closing-tag search skips comments / CDATA / other tags too. Comments inside the value are dropped, CDATA stays verbatim, a plain `<` in text still reads, and a self-closing tag (even with attributes) returns empty.
* `MapImporter.MapEntry.display` falls back to `cleanDisplay(code)`; the code and folder path in `MapImporter.describe`, the map row subtitle and the delete confirmation in `ModManagerActivity` all pass through `cleanDisplay`.
* `LogStore.event` runs the message through `ModImporter.cleanDisplay`.
* `PureTest` adds 16 checks: `tagGet` cross-element CDATA / attribute text / comment in value / plain less-than / comment marker in CDATA / self-closing with attribute / processing instruction, `cleanDisplay` separators / tag char / annotation and kept flag emoji, `safeName` separator / tag chars / zero-width space, `MapEntry.display` code fallback.

**Result**: `test/run.ps1` all green (`PureTest` 186, `ModPackTest` 543, `TakeoverTest` 50); `build.ps1` -> BUILD OK (`classes.dex` 210020 bytes, APK 593,022,435 bytes / 565.6 MB, SHA-256 `696F9AF3F47A9FC93A642CE51930EDE10986AD690C3B782C13A8E16FA6CBCF16`); `verify_apk.ps1` -> RESULT: PASS (G2..G9 all 0). Version remains `0.2.0`, not committed.

---

## Round 25: adversarial text pass, continued -- state-file BOMs, map text, dialog details, locale casing

**Problem**: the user asked to keep researching. Sweeping the text edges left over from round 24 turned up more real defects:

* **A BOM broke the first line of state files**: `ModImporter.readText` / `MapImporter.readText` did not strip a UTF-8 BOM. When `.ffm-enabled`, `.ffm-order`, `CustomMapCodeNames.txt`, `.ffm-map-order`, `.ffm-meta` or legacy `mod.txt` / `mod.json` was saved as "UTF-8 with BOM" by a Windows editor, the first line gained U+FEFF: the first enabled key no longer matched (read as disabled), the saved map order dropped its first code, the first `.ffm-meta` line (`id=`) was ignored; `writeCodes` was worse — the BOM line failed `firstCode` and fell into comments while a fresh code line was appended, duplicating the code.
* **`writeCodes` added a blank line on every rewrite**: `text.split("\n", -1)` turned the empty string after the trailing newline into a content line, and the writer appended `\n` to every line, so each save (enable / disable / drag reorder) grew `CustomMapCodeNames.txt` by one trailing blank line.
* **Map names could still be spoofed by loose tags**: `MapImporter.mapName` used its own `<name[^>]*>\s*([^<]*)` regex, which did not skip XML comments (`<!-- <name>Fake</name> -->` was taken as the name), matched prefix tags such as `<names>` / `<namespace>`, and failed on `<name><![CDATA[...]]></name>`.
* **Dialog and report details were still raw**: `showErrorDialog`, `showReportDialog`, the batch import report, `ModImportActivity.describe`, detail-page `addKv` (archive name, version strings), overlay lines and the doc list language / file subline concatenated raw strings. Zip entry names (`normEntry` follows section 4.2 path rules but does not reject control characters) or provider file names with U+202E and friends could reverse or hide text inside error boxes and member lists.
* **Overlay report columns truncated at a tab**: `overlayOverrides` used `split("\t")` and took four columns, so a tab inside a relative path cut the path column; a trailing `\r` was not removed either.
* **Locale-sensitive upper-casing used the system locale**: `Ui.sectionHeader`'s `toUpperCase()` (no Locale), `Ui.flatButton` / tab bar `setAllCaps(true)` and the snackbar action's `toUpperCase(Locale.getDefault())` all upper-cased with the system locale instead of the selected UI language. A Turkish system locale dotted the `İ` in English labels, and an English system with the Turkish UI turned the dotted `i` in Turkish buttons into dotless `I`. `L10n.set(null, tag)` also returned before clearing the string cache.

**Fix**:

* `ModImporter` gains package-level `stripBom(String)`; `ModImporter.readText` and `MapImporter.readText` strip a BOM after decoding. `writeCodes` moved to the pure `rewriteCodes(text, want)` (strips BOM, treats the trailing newline as a terminator rather than a blank line, keeps comment / blank lines in place, skips duplicate wanted codes, normalises case); `readCodes` / `readOrder` moved to pure `parseCodes` / `parseOrder`.
* `MapImporter.mapName` now calls `ModImporter.tagGet(t, "name")` (skips comments, handles attributes / CDATA / entities, rejects prefix tags, cleans display); old `NAME_TAG` removed.
* `ModManagerActivity`: detail and member labels in `showErrorDialog` / `showReportDialog` / batch reports, every `addKv` metadata value, overlay paths, version strings in rows and `keyDisplay`, and the doc list `lang` / `file` subline go through `cleanDisplay`; report warning codes are trimmed. `ModImportActivity.describe` cleans archive names, member labels and details too.
* `ModImporter.overlayOverrides` uses `split("\t", 4)` and strips a trailing `\r`.
* `L10n` adds `activeLocale()` (selected language, else the system locale) and `set()` clears `strCache` before any early return; `Ui` adds `caps(String)`, used by `sectionHeader` / `flatButton` / tab labels / snackbar actions instead of `setAllCaps` and the default Locale.
* `PureTest` adds 13 checks: `stripBom`, `parseCodes` / `parseOrder` BOM and duplicates, `rewriteCodes` comments / single blank line / trailing newline stability / second pass / adding a missing code, `mapName` comment + `<names>` prefix + CDATA + bidi, overlay path with a tab.

**Result**: `test/run.ps1` all green (`PureTest` 170, `ModPackTest` 543, `TakeoverTest` 50); `build.ps1` -> BUILD OK (`classes.dex` 208536 bytes, APK 593,022,435 bytes / 565.6 MB, SHA-256 `2A9C0DBF9C0F17659827E74A563291AF0476FD749A048602AC730D426055603F`); `verify_apk.ps1` -> RESULT: PASS (G2..G9 all 0, 304 `ffm_` resources). Version remains `0.2.0`, not committed.

---

## Round 24: adversarial text pass -- spaces eaten by aapt2, Indonesian/Hebrew fallback, metadata parsing

**Problem**: the user asked to keep hunting bugs adversarially, especially around text. Sweeping the localisation generator, string resources, TOML/JSON/XML readers, file names and UI display turned up several real defects:

* **aapt2 trims and collapses spaces**: unquoted `<string>` values lose leading/trailing spaces and squeeze space runs into one. `Installed mods: ` (with a deliberate trailing space in the table) compiled to `Installed mods:`, so the stats bar rendered `Installed mods:3   Total size:1.2 MB`; the double-space separators in reports were flattened too. A minimal `aapt2 compile/link` test confirmed `\u0020` and `"..."` survive while plain spaces and raw tabs do not.
* **`id` / `he` always fell back to English**: Java's `Locale("id")` maps to the legacy code `in` and `Locale("he")` to `iw`; resource matching then looks in `values-in` / `values-iw`, but `gen_l10n.py` only wrote `values-id` / `values-he` and had no `ffm_*` entries there (the original APK's `values-in`/`values-iw` belong to the game's own strings). `aapt2 dump resources` showed `ffm_mm_title` had no `(in)`/`(iw)` configuration.
* **`tf()` formatted numbers with `Locale.getDefault()`**: under Arabic/Persian system locales `%d` produced Arabic-Indic digits while counts concatenated by Java stayed Western, mixing numeral systems on one line.
* **Map details used missing localisation keys**: `MapImporter.describe` referenced `map_code`, `map_dir`, `map_files`, `map_state`, `map_codesfile`, `map_state_missing`, none of which existed, so every language showed hard-coded English fallbacks.
* **Naive legacy `mod.json` / `mod.txt` parsing**: `jsonGet` ended a value at the first `"` (truncating at `\"`), did not decode `\uXXXX` or `\n`, and could pick a `"name": ...` quoted inside a description; `tagGet` only matched a bare `<name>` without attributes and ignored CDATA/entities/comments; `writeIndex`'s `esc` only escaped `\` and `"`, so a newline in a legacy name produced invalid JSON.
* **Display could be hijacked by bidi controls**: U+202E overrides, zero-width characters and C0/C1 controls in metadata names/descriptions, map names, doc titles and link titles reached the UI verbatim; `safeName` and the library-key `substring(0, 48)` truncation could also split a surrogate pair (emoji).
* Smaller items: `ModPack.readDoc` showed a UTF-8 BOM as the first character of docs; `compareNumeric` compared by length without stripping leading zeros, treating `1.02` and `1.2` as different.

**Fix**:

* `gen_l10n.py`: `android_escape` emits boundary spaces and runs longer than one as `\u0020`, and escapes tabs/CR/control/bidi characters; `id` writes both `values-id` and `values-in`, `he` writes `values-he` and `values-iw`. Build-time validation now compares `%` placeholders against English for every language (positions + conversions, no mixed indexed/automatic, contiguous positions, no stray `%`), rejects control/bidi characters in tables, scans `tf(...)` / ternary keys / `t(c, "key")`, requires an `mm_err_*`/`mm_warn_*` key for every `ModPack` `ERR_*`/`WARN_*` code, and fails keys with placeholders not passed through `tf()`. Added the six map keys to round 10 (translated in zh-rCN, zh-rTW, ja, ko, ru; 304 keys total).
* `ModManagerActivity.tf` / `ModImportActivity.tf` format with `Locale.US`.
* `ModImporter.jsonGet` is now a character-level JSON string scanner that decodes escapes and ignores key names inside string values; `tagGet` handles attributes, CDATA, comments, nested tags, entities and numeric references and rejects prefixes like `<namespace>`; `MapImporter.mapName` decodes entities too. `esc` escapes control characters and U+2028/U+2029.
* New `ModImporter.cleanDisplay` (drops bidi overrides/isolates, zero-width space, word joiner and U+FEFF; controls become spaces; lone surrogates become U+FFFD) is applied to mod names/descriptions, map names, doc titles, link titles and `label()`; `safeName` replaces C0/C1 and bidi controls and strips trailing dots; new surrogate-safe `cut()` replaces the 48/100-char truncations.
* `readDoc` strips the BOM; `compareNumeric` strips leading zeros. `PureTest` adds 22 adversarial text cases (jsonGet escapes/spoofed key, tagGet attributes/CDATA/entities/comments, cleanDisplay/safeName/cut, esc, xmlDecode, doc BOM, leading-zero version compare).

**Result**: `PureTest` 157 + `ModPackTest` 543 + `TakeoverTest` 50 all green; `build.ps1` -> BUILD OK (`classes.dex` 207812 bytes, APK 565.5 MB / 593,018,339 bytes); `verify_apk.ps1` -> RESULT: PASS (G2..G9 all 0, 304 `ffm_` resources); `aapt2 dump resources` confirms `ffm_mm_mods_count` compiled to `"Installed mods: "` (trailing space kept), report double spaces kept and `ffm_mm_title` now has `(id)`/`(in)`/`(he)`/`(iw)` configurations. Version remains `0.2.0`, not committed.

---

## Round 23: launch gate -- the manager opens before any `.so` is loaded

**Problem**: the user asked whether the manager really opens before the `.so` runs; it did not.
The old entry `MyGame` extended `SDLActivity`: its `onCreate` called `super.onCreate` first,
which loaded `SDL2*` and `libmain.so` and started the native thread before the manager appeared,
so the game already ran with the old `Mod/` setup. The launch takeover was effectively empty.

**Fix** (launch gate `ModGateActivity`):

* New `ModGateActivity` (plain `Activity`, `MAIN`/`LAUNCHER`): `onCreate` only logs, installs the
  crash hook and calls `Takeover.onBoot()`; no `.so` is loaded. Takeover decision ->
  `startActivity(ModManagerActivity)` + `finish()`; game decision -> `startGame()`. `startGame()`
  starts the game's own `com.windowsgames.firefight.MyGame` by class name
  (`Intent.setClassName`). The manager sources no longer reference `SDLActivity`; the
  compile-time stub `core/stub/org/libsdl/app/SDLActivity.java` is gone.
* The patch no longer replaces or deletes the game's `MyGame.smali` (`patch_worktree.py` restores
  it from `core/backup/MyGame.smali.orig` when missing); the manifest's launcher entry is renamed
  to `ModGateActivity` and the original `MyGame` stays as an `exported="false"` activity that
  only the gate or the manager can start.
* `MyGame.rootOfStatic` moved to the new `Sandbox.rootOf` (the game's own `MyGame` has no such
  static); the takeover markers, `Takeover` decision table and 50 `TakeoverTest` checks are
  unchanged.
* "Start game" in the manager (overflow menu or Back, dirty or not) no longer shows the
  "Restart now" dialog, no longer writes `.ffm-skip-takeover` and no longer calls `killProcess`:
  it calls `ModGateActivity.startGame()` directly. The `.so` is loaded for the first time at that
  point, and `libmain.so` reads the final `Mod/` overlay. A manager UI failure also falls back
  to starting the game directly.
* A new gate in a process where the game already ran skips the takeover and starts the game
  directly, so SDL2 is never initialised twice in one process.
* Toolchain: `build.ps1` is 7 steps (no stub compile, `[2/7]` runs `patch_worktree.py`);
  `verify_apk.ps1` G5 checks `launchable-activity=ModGateActivity`, G6 checks the injected dex
  contains `ModGateActivity`/`Sandbox` and not `MyGame` (no shadowing), G9 checks all four
  activities; `smoke_test.ps1` starts `ModGateActivity`; `test/run.ps1` needs no stub.

**Verified**: `test/run.ps1` all green (PureTest 119, ModPackTest 543, TakeoverTest 50);
`build.ps1` succeeded and `verify_apk.ps1` PASS; on emulator `emulator-5606`: after tapping the
icon the focused activity is `ModManagerActivity` and logcat has no `SDL`/`libmain.so` line until
"Start game" is tapped; tapping it logs `manager 0.2.0 start game` -> `game launch sent` ->
`manager paused`, then `SDL: onCreate()` and `Load .../libmain.so ... ok`; after a force-stop the
next launch opens the manager again.

---

## Round 22: 0.2.2 -- theme `#858177`, look fixes and predictive back

**Problem**: after the 0.2.1 delivery the user said the UI looked odd and asked for the theme
colour `#858177`. What looked odd: (1) every size under 1 MB showed `0.0 MB` (`ModImporter.mb`
always printed megabytes with one decimal); (2) the details page warned `Game version: The running
game is 13.4.1, newer than this mod supports (13.2.0)` for a mod that declares no `min`/`max` --
0.2.1 fell back to `target`, while package spec 0.2.0 section 6.3 says "When `min` or `max` is
absent, no bound on that side is declared"; (3) the extension icon was a thin U-shaped outline
that read as a missing-image placeholder; (4) the tab indicator used `accent` while the tab text
used `primaryDark`; (5) the three chip colours were too loud. The emulator walkthrough also found
that Android 16 (targetSdk 36) enables predictive back by default, which bypasses
`onBackPressed()`, so Back on a details page finished the whole manager.

**Fix**:
* `Theme.java` rewritten for the `#858177` grey-olive family: light toolbar/primary/fab `#858177`,
  primaryDark/accent `#625E54`, iconBg `#E5E3DA` / iconFg `#625E54`, chip `#EDEBE2`/`#5A5646`,
  chipOk `#E6EADF`/`#4C5940`, chipMissing `#F3E6E1`/`#8A4B3A`, selectedBg `#EDEBE2`, switchTrackOn
  `0x80858177`, snackbarAction `#D6D2C5`; dark toolbar `#514E46`, primary/primaryDark/accent/fab
  `#B5B1A4`, iconBg `#3A3833` / iconFg `#C7C3B6`, chip `#3B3934`/`#DAD6C9`, chipOk
  `#343C2F`/`#BBC8AB`, chipMissing `#4B3531`/`#E8B4A5`. The tab indicator now uses `primaryDark`.
* `ModImporter.mb` formats adaptively: `N B` / `%.1f KB` / `%.1f MB` / `%.2f GB`.
* `MdIcons.EXTENSION` is a solid Material `extension` puzzle path.
* `ModPack.gameCompatibility` only compares a declared `min` / `max` (never `target`);
  `gameCompatRange(min, max)` returns `min ~ max` / `min+` / `<= max` / empty.
* `patch_worktree.py` and the worktree manifest set `android:enableOnBackInvokedCallback="false"`
  on both manager activities; `verify_apk.ps1` G9 checks the attribute.
* `PureTest` got `testGameCompat` rewritten to 17 cases and `testHumanSize` with 8 (119 total);
  the version was then written `0.2.2` / `ffm-0.2.2` (now unified as `0.2.0` / `ffm-0.2.0`).

**Verified**: `PureTest` 119/119, `ModPackTest` 543/543, `TakeoverTest` 50/50, `verify_apk.ps1`
PASS; on `Pixel_9_API_36` (emulator-5606): the 7-mod list shows adaptive sizes `334 B` / `79 B` /
`42 B` / `892 B`, the puzzle icon and the grey-olive palette; Alpha details carry no version
warning; the imported `delta.bounds` (min 13.0 / max 13.3.0) warns `13.0 ~ 13.3.0`, `echo.bounds`
(min 13.5.0) warns `13.5.0+`; Back on a details page returns to the list; the dark palette works.

---

## Round 21: 0.2.1 -- status bar on Android 16, overlay report, update notice, batch import, `.ffmods` entry

**Problem**: on the API 36 emulator the status bar icons were invisible (white on the light
background) because `setStatusBarColor` is ignored under forced edge-to-edge; stacking mods gave
no per-file view of which mod overwrote which; re-importing a mod silently replaced it; the file
picker accepted one archive at a time; `.ffmods` bundles were not offered to `ModImportActivity`;
DocumentsUI returned a document id (`msf:40`) as the last path segment, which leaked into archive
names and legacy library keys; the list walked every mod directory on each render; the SHOULD
gesture of package spec 0.2.0 (game version outside `game_version` range) was still missing.

**Fix**:
* `ModManagerActivity` tracks top window inset and paints the root `FrameLayout` with a
  `LayerDrawable` (toolbar orange on top for `insetTop` px, theme background below); `applySystemBars`
  sets `FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS` and only sets `LIGHT_NAVIGATION_BAR` for the light theme,
  in `onCreate` and every `rebuildUi()`.
* `ModImporter.rebuildOverlayLocked` computes a signature of the enabled slot sequence plus each
  payload/meta size & mtime; skips the copy when `Mod/` exists and the signature matches
  `.ffm-overlay`; otherwise rewrites `Mod/` and the report `O<TAB>loser<TAB>winner<TAB>relPath`.
  `overlayOverrides()` / `overlayCounts()` feed chips in mod rows and a FILE OVERRIDES block in the
  details page (up to 8 rows, `… +N`).
* `ImportOutcome` / `MemberReport` carry `replaced/oldVersion/newVersion`, the manager shows
  `Updated: old -> new` in the snackbar, the member rows and the batch report; `ModImportActivity`
  got the same logic with a localized dialog.
* `pick()` sets `EXTRA_ALLOW_MULTIPLE` for mods; up to 20 URIs are imported in order and summarized
  in one report (`Installed N · warnings N · rejected N`, updates, failures).
* `patch_worktree.py` adds `.ffmods` content/file VIEW filters; `ModImportActivity` accepts
  `getData`, `ClipData` and `EXTRA_STREAM` lists (deduplicated, at most 32).
* `displayName(Uri)` and `fileName(Uri)` query `OpenableColumns.DISPLAY_NAME` before falling back
  to `getLastPathSegment()`.
* `.ffm-meta` gains `bytes=`; `ModEntry` caches `files`/`bytes` (`statsCached`) and `addSlots`
  reuses them instead of walking each mod directory.
* `ModPack.gameCompatibility` / `gameCompatRange` + `gameVersionName()` (own package `versionName`)
  show a warning card on the details page when the running game is outside the min/max range.
* Search inputs debounce 150 ms; l10n round 10 adds 15 keys (298 total); the version was then written `0.2.1` / `ffm-0.2.1` (now unified as `0.2.0` / `ffm-0.2.0`).

**Verified**: `PureTest` 105/105, `ModPackTest` 543/543, `TakeoverTest` 50/50, `verify_apk.ps1`
PASS; on `Pixel_9_API_36` (emulator-5606): orange status bar with visible icons, chips and FILE
OVERRIDES after enabling Alpha + Bravo, upgrade Bravo 2.0.0 → 2.1.0, multi-select batch import of
`UpgradeBravo.ffmod` + `TwoPack.ffmods` with batch report, VIEW intents for `.ffmod` and `.ffmods`,
game-version warning for Alpha (target 13.2.0 vs running 13.4.1).

---

## Round 20: 0.2.0 -- package specification 0.2.0, Material 1.x UI, list order as load order and prerequisites

**Goal**: take the manager from 0.1.4 to 0.2.0: a 0.2.0 reader for the mod package specification
(multi-member bundles, streamed archive access, new limits and error/warning codes, `requires`
metadata, import reports); a circa-2016 Material Design UI; and one rule for mods and maps --
the list order is the final load order, enabled mods are stacked into `Mod/` in that order, and
`requires` prerequisites are handled automatically when enabling, disabling or deleting.

**Archives and specification (A line)**

* New `ArchiveSource`: parses the central directory itself (Zip64 included) over `of(byte[])` or
  `of(File)`; `listing()` validates everything first (4096 entries, 32 members, 256 MiB per entry,
  512 MiB total, ratio 100, metadata 512 KiB, encryption, method, symlinks, duplicate paths) and
  `open()` then streams an entry. The old sequential `ZipInputStream` scan could not see the
  central directory or validate before extracting, which is why the reader was rewritten.
* New `BundleReader`: one archive may hold up to 32 members (`Mod/` or metadata -> package member;
  plain `mod.txt` -> legacy member; other folders ignored); each member goes through
  `ModPack.inspectPackage()`, and a duplicate `id` gives the later member `dup_id`.
* `ModPack.classify()` implements section 10.2: top level `Mod/` or metadata -> one package; top
  level `mod.txt` -> root-payload legacy package; top-level folders -> bundle; otherwise the
  unique folder with `mod.txt` at any depth -> legacy package; else `nomodtxt`. So a single-folder
  archive (`SomePack/mod.txt`) is now a one-member bundle and a stray `mod.txt` beside `Mod/` is
  `conflict` -- the old `ModPackTest` assertions were rewritten and 0.2.0 cases added (`requires`,
  `conflict`, bundle members and keys, duplicate ids, member isolation, bundle docs, 4096-entry /
  32-member limits, declared-size `toobig`, file-backed `ArchiveSource`).
* `ModPack.SUPPORTED_SPEC` is `0.2.0`; the default `spec_version` of a legacy package follows;
  0.2.0 no longer warns `spec_newer`, the test uses `0.2.1`.

**List model and dependencies (C line)**

* `ModImporter`: `Mod-disabled/<key>/` keeps the full payload of every installed mod (enabled or
  not); `Mod/` is a derived overlay rebuilt in list order -- a later mod overrides files of an
  earlier one, written to `Mod.tmp_<ts>` then renamed. `.ffm-order` is the single order,
  `.ffm-enabled` the enabled keys. The 0.1.4 one-enabled-at-a-time library is migrated on the
  first `listSlots()`.
* New `ModDeps` (plain Java): `resolveEnable` builds the DFS closure (prerequisites enabled first,
  cycle chain reported), `normalize` moves prerequisites directly above enabled dependents, and
  `dependentsOf` lists the still-enabled mods that depend on one. An enable that pulls in
  prerequisites shows an undoable snackbar; disabling or deleting a depended-on mod asks first;
  missing prerequisites or cycles are refused with an explanation.
* Import keys: accepted `id`, otherwise `name_archiveBase` for spec packages or the archive base
  for legacy members; multi-member bundles append `@<member dir>` (escaped per UTF-8 byte as
  `%XX`, at most 64 chars, whole key at most 100; single-member bundles add nothing).
  `escapeMember` first took the low two hex digits of UTF-16 units, which mangled CJK member
  names; caught by tests and switched to UTF-8 bytes.
* Fixed `installArchive` passing the archive name with its extension to `pairKey` on the single
  package path (`Mini_mini.ffmod`); it now passes the base name without the extension.
* `MapImporter` merged to one order: `.ffm-map-order` is the list order, and every change projects
  the enabled maps in list order into `CustomMapCodeNames.txt` (comments and blank lines keep
  their places).

**UI (B line)**

* New `Theme` (light / dark tokens, primary orange `#FF9800` / dark `#F57C00`, accent teal
  `#009688`), new `MdIcons` (28 hand-drawn Material icons), rewritten `Ui` (cards, ripples, round
  icon badges, chips, switches, search bar, FAB, snackbar factory).
* Rewritten `ModManagerActivity`: `FrameLayout` root + Toolbar + TabBar (Mods / Maps / About) +
  ScrollView list + FAB + snackbar host; mod and map rows carry a drag handle, number, round icon
  or thumbnail, prerequisite chips, switch and `⋮` menu; subpages with back navigation; bundle
  import reports; new `l10n_round9.py` (43 keys, 283 in total, 16 languages complete).
* Emulator walkthrough found the snackbar UNDO label hidden under the bottom-right FAB; the
  `snackHost` bottom margin went from 8dp to 88dp (above the FAB), and after the rebuild UNDO is
  fully visible and clickable.

**Artifact and verification**

* Tests: `PureTest` 74, `ModPackTest` 543, `TakeoverTest` 50 checks, all passing.
* Build: `out/Firefight-Mod-Manager-13.4.1-mgr0.2.0.apk`, 592,985,571 bytes (565.5 MB), SHA-256
  `AC0DF99486863442D4F6D836FC93F5D332344ED8E4E8A89D42EE64B2390613A9`; `verify_apk.ps1`
  `RESULT: PASS` (new G6 checks for `Theme/MdIcons/ArchiveSource/BundleReader/ModDeps` and G8
  checks for the 0.2.0 string keys).
* Emulator (`Pixel_9_API_36`, `emulator-5606`): cold launch takeover, a safe straight-into-game
  boot after a forced kill; with three seeded mods the list order, prerequisite chips and
  switches behave; enabling a dependent auto-enables its prerequisite and moves it directly
  above; the `Mod/` overlay shows the later mod's file winning; the snackbar reads "Enabled X and
  prerequisites" with a working UNDO (restores the previous state and the empty `Mod/`); turning
  off a depended-on mod shows the "disable dependents too" dialog and disables both; the About
  page shows `0.2.0 / ffm-0.2.0`; no crash in logcat.

**Docs**: READMEs (zh / en), `mod-format` gains section 1.7 and the new single-order map text,
`architecture` rewritten (zh / en), artifact names in `flow` / `deploy`, `CHANGELOG`
`[0.2.0] - 2026-12-31`.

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

**Why the restart flow changed**: with the previous flow the manager launched `MyGame` again in
the same process right after a change -- a second `MyGame` in one process means the SDL2 library
(`SDLActivity`'s static native state and SDL thread) is initialised again, which broke SDL2: the
game then loaded no music and no sound effects. 0.1.2 therefore never restarts anything: a change
only marks the session dirty, and the user closes the manager and opens the game again.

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

## Round 18: direct launch takeover + crash guards + full logging

**Request**: start taking the game launch over directly, avoid possible crashes, and add logs.

**What changed**:

* `MyGame`: the 0.1.4 prompt and its 15-second countdown are gone (`PROMPT_SECONDS`, `showPrompt`, `tick`, `promptText` removed). `onCreate` still calls `super.onCreate` first so the game initialises as usual, then `Takeover.onBoot()` decides: a normal launch calls `startActivity(ModManagerActivity)` from `ui.post` right away; a failed start only logs, drops the pending marker and lets the game continue. A recreated activity (`savedInstanceState != null`) or a process that already requested the takeover never stacks a second manager.
* New class `Takeover` (plain Java, offline-testable): five marker files under the sandbox root plus the decision table.
  - `.ffm-takeover`: written before starting the manager, removed by `managerReady()` once the manager built its UI; left behind = the last takeover never became ready.
  - `.ffm-skip-takeover`: written by `requestStartGame()` on "Restart now"; the next launch of `MyGame` consumes it and goes straight into the game.
  - `.ffm-manager-fg`: written in the manager's `onResume`, removed in `onPause`; left behind = the last session died while the manager was on screen.
  - `.ffm-takeover-fails`: consecutive failure counter, reset by `managerReady()` (logged only, no permanent off switch).
  - `.ffm-crash`: uncaught-exception text, copied into the next launch's log and removed.
  - Decision: skip marker -> straight into the game and clear pending/fg/failures; fg or pending marker -> straight into the game (safe boot) and failures + 1; neither -> write pending and take over.
* `ModManagerActivity`: the title-bar button label changes from `mm_exit_quit` to `mm_start_game` (Start game); `askExit()` finishes back to the already initialised game when nothing is dirty (log `close: game resumes`), and otherwise offers "Restart the game for the changes to take effect" + "Restart now" (`mm_restart_now`) / "Back to the manager"; `quitGame()` first calls `Takeover.requestStartGame()` to write the skip marker, then `finishAffinity()` and `killProcess`. `onCreate` wraps `setContentView/buildRoot/showTab/settleLayout` in one try/catch and on failure only logs and calls `finish()` (before, an exception in `showTab` etc. would have killed the whole game process); `onResume`/`onPause` keep the foreground marker; new `log()` helper.
* Logging: one `log()` writes to both `LogStore` and logcat (tag `FFM`). `MyGame` logs the SDL init result, recreation flag, state dir, `boot decision: action=... reason=... fails=...`, manager start time / failure and `onDestroy`; the manager logs `manager ready in ... ms`, `manager resumed / paused`, the restart and skip markers; every launch opens a new log file, so `MyGame` copies the last crash text into the current log.
* Crash hook: `MyGame` installs `Thread.setDefaultUncaughtExceptionHandler`; it first writes `FATAL uncaught exception on thread ...` with the stack (up to 3 causes x 8 frames, bounded to 3800 chars) to the log and to `.ffm-crash`, then hands the exception to the previous handler so the process ends as usual.
* SDL2 constraint: `MyGame` is the `SDLActivity` (SDL2) host. The takeover never launches a second `MyGame` in the same process -- closing the manager with no pending change only calls `finish()`, and the one `MyGame` resumes through `onPause`/`onResume` (`pauseNativeThread`/`resumeNativeThread` state machine; this SDL2 starts its SDL thread lazily on the first resume with a ready surface); "Restart now" writes the marker, then `finishAffinity()` + `killProcess`, so the next launch is a new process with a fresh SDL2 init. `MyGame` logs the number of live SDLActivity instances as `liveSdl=` (decremented in `onDestroy`) and warns when it exceeds 1 -- the trap the old in-place restart fell into; `quitGame()` also logs when `killProcess` returns or throws.
* Strings: new `l10n_round8.py` (`mm_start_game`, 28 languages) wired into `gen_l10n.py`; `mm_prompt_*` stay in the tables but are unused; `ffm_mm_start_game` added to the G8 key list of `verify_apk.ps1`.
* Tests: new `core/tools/test/TakeoverTest.java` (50 checks) wired into `test/run.ps1`.
* Docs: README (both languages), architecture / flow / deploy / history / project-layout under `docs/zh-CN` and `docs`, CHANGELOG and the ledger `Manager020Plan.zh.md` (section 4.9).

**Result**: 75 class files, `classes4.dex` 137816 bytes; 240 keys, all 84 keys referenced by Java covered; `PureTest` 35 + `ModPackTest` 457 + `TakeoverTest` 50 all green; `build.ps1` -> BUILD OK; `verify_apk.ps1` -> RESULT: PASS (`ffm_mm_start_game` present, 240 `ffm_` resources, injected dex contains `Takeover` / `Takeover$Decision`); artifact `out/Firefight-Mod-Manager-13.4.1-mgr0.1.4.apk` (592,866,787 bytes, 565.4 MB, testkey signed). Not run on a device (none connected): the on-device walkthrough of takeover / safe boot / straight-into-game is still open.
---

## Round 19: other optimisations (list filtering / localisation / logging / thumbnails)

**Request**: other optimisations.

**What changed**:

* `ModManagerActivity`: the mod and map filters scan once and return the matching 0-based positions (`matchedSlots` / `matchedMaps`); a row's number is its position + 1, so the per-row `ModImporter.indexOfId` and `maps.indexOf` searches are gone, and the counter and the rows share one filter result (it used to scan twice per keystroke). The maps tab reads the load order once per build (`loadPos` / `loadTotal`) and each card looks its code up (`loadPosOf`) instead of calling `loadIndexOf`, which re-read the code table, listed the map folders and searched linearly for every card. `applyModFilter()` / `applyMapFilter()` do "filter -> update counter -> fill rows" in one place.
* `Ui`: the light and dark palettes are shared constant arrays instead of a new `int[5]` per colour lookup; map thumbnails in `thumb()` go through a 4 MB `LruCache` keyed by path, last-modified stamp, byte size and pixel size, so typing in the search box or switching tabs no longer decodes every preview again.
* `L10n`: `lookup()` caches name -> resource id and `t()` caches the resolved string for the current language; `init()` / `set()` clear the string cache when the language changes. The caches are `ConcurrentHashMap`s, so lookups no longer run `getIdentifier` every time.
* `LogStore`: incremental append -- once the log file exists, `flush()` opens it with `FileOutputStream(file, true)` and writes only the new lines (`writtenLines` tracks how many were written) instead of rewriting the whole buffer on every event; one `SimpleDateFormat` is reused for timestamps.
* `MapImporter`: `listedPresent` and `permuteList` use `HashSet` lookups and dedup instead of linear `List.contains`; `mapName` uses a static `NAME_TAG` pattern.
* `ModImporter.applyOrder`: builds an id -> first position map once and places the entries in one pass instead of `indexOfId` + `ArrayList.remove` per order entry; two `PureTest` cases added (a repeated id is taken once, no order file keeps the read order).
* `ModImportActivity`: the import thread closes its input stream in `finally`.

**Result**: `PureTest` 37 + `ModPackTest` 457 + `TakeoverTest` 50 all green; `build.ps1` -> BUILD OK; `verify_apk.ps1` -> RESULT: PASS (G2..G9 all 0, `classes4.dex` 140744 bytes, 240 `ffm_` resources); artifact `out/Firefight-Mod-Manager-13.4.1-mgr0.1.4.apk` (592,870,883 bytes, 565.4 MB, testkey signature unchanged). Not run on a device.

---

## Traps hit (quick reference)

| Trap | Lesson |
| --- | --- |
| `weight` collapsing to 0 under `AT_MOST` | The hypothesis was wrong; disprove with measurements (red background + size probes) before changing code |
| The divider never drawn | `Ui.fill()` overwrites a widget's own `LayoutParams` with `WRAP_CONTENT`; such "sizing helpers" should either take explicit arguments or not be used |
| `javac: incompatible types: int cannot be converted to String` | When a return type changes, go back and search the call sites |
| `aapt2: unescaped apostrophe in string` | Escape `'`, `"`, newlines and leading `@`/`?` when generating XML strings (`android_escape()` in `gen_l10n.py`) |
| Trailing / repeated spaces in string resources vanish in the APK | aapt2 trims leading/trailing spaces of unquoted `<string>` values and collapses runs; emit boundary/repeated spaces as `\u0020` |
| Indonesian / Hebrew picked but still English | Java `Locale` maps `id` -> `in` and `he` -> `iw`; resource folders must also exist as `values-in` / `values-iw` |
| Text regex only catching `t("key")` misses `tf(...)` and dynamic keys | Build-time checks must cover `tf(`, ternary keys and the `mm_err_`/`mm_warn_` constant tables |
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
