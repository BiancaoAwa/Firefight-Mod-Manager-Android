# Changelog

## [0.1.4] - 2026-12-31

### Added
- feat(modpack): read Firefight mod package format 0.1.0 — validate `Mod_Information.toml`, apply the accept/reject table of the specification, install only the payload and keep the package files in `Mod-disabled/.ffm-pack/<id>/`
- feat(modpack): TOML reader (`Toml.java`) and the package reader (`ModPack.java`, plain Java without Android dependencies)
- feat(mods): per-mod details page showing the stored metadata, the import warnings and the `DOCS` pages, with a plain-text document viewer
- feat(mods): warn after an import that carried warnings; failed imports name the cause
- feat(mods): accept `.ffmod` in "open with" (matched by file-name suffix)

### Changed
- refactor(importer): packages without metadata keep the legacy import rules (an archive with several `mod.txt` folders still installs one mod per folder) and record the `meta_missing` warning
- chore(l10n): 231 keys in all 28 languages (round 7: import error codes, warning codes)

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
