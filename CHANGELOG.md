# Changelog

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
