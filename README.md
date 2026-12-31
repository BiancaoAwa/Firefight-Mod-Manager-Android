# Firefight Mod Manager (Android)

**English** | [中文](README.zh-CN.md)

Append a **pure-Java mod manager UI** to your own Firefight Android APK:
game logic is untouched, the package name and signature stay the same, and saves,
the mod directory and permissions are shared with the game.

* On launch the manager **opens before any `.so` is loaded**: the launcher icon starts
  `ModGateActivity`, a plain Activity that never touches SDL (no native library is loaded in the
  process). The title-bar `[Start game]` button then starts the game's own `MyGame`, which loads
  `libmain.so` — by then `Mod/` is already the final overlay, so no process kill and no
  "Restart now" confirmation are needed. If a takeover fails or the last session died inside the
  manager, that launch goes straight into the game once (safe boot) and the next one tries the
  manager again. The whole takeover is logged, including uncaught exceptions.
* 0.2.0 redesigns the interface in the circa-2016 Android Material Design style; the palette is
  grey-olive `#858177` (toolbar, status bar band, tab indicator, switches and FAB share
  the family, with light and dark variants), tab bar, card rows (40dp round icon, drag handle, switch and an overflow menu with
  details / move up / move down / delete), search box, floating action button (import) and a
  bottom snackbar with Undo; light and dark palettes follow the system day/night setting.
* The manager has three tabs: **Mods** (enable / disable / details / delete / import / drag
  to reorder), **Maps** (import, enable / disable, thumbnails, reorder) and **About** (help,
  manager info and diagnostics, game site, repository, author, licence).
* **For mods and maps the list order is the final load order**: drag the handle or use
  move up / move down, and the number is the list position (maps also show their in-game load
  number; at most 27 maps can be enabled). Enabled mods are stacked into the game's `Mod/`
  directory in list order — a later mod overrides files of an earlier one; every mod keeps its
  own full copy in the library.
* **Prerequisites are handled automatically**: `requires = ["other.mod.id", ...]` in
  `Mod_Information.toml`. Enabling a mod enables its prerequisites in dependency order and
  moves them directly above it (undoable); disabling or deleting a mod that others depend on
  first asks whether to take them along; a missing prerequisite names the missing token and a
  cycle lists the loop.
* Mod package format 0.2.0: an archive may carry several mods (a bundle, every member is
  validated and reported), the new `requires` field, new error / warning codes (`conflict`,
  `toomany`, `toobig`, `dup_id`, `badreq`) and limits of 4096 entries, 256 MiB per file,
  512 MiB total, an expansion ratio of 100 and 32 bundle members. Only the payload goes into the
  game's mod directory; the metadata, `README.md`, `LICENSE` and `DOCS/` stay in the library
  (`Mod-disabled/.ffm-pack/<id>/`) and the docs are readable from the details page. Field list:
  [docs/mod-format.md](docs/mod-format.md).
* Nothing asks for a restart while a change is made: `Start game` in the title-bar menu (or Back
  on the list page) starts the game directly — the `.so` is loaded for the first time at that
  point and `libmain.so` reads the updated `Mod/`.
* 0.2.0 also polishes that UI and the import path: the status bar is painted in the toolbar colour
  with visible icons (Android 15/16 included), sizes format adaptively (`B / KB / MB / GB` instead
  of a screen of `0.0 MB`), the extension icon is a solid puzzle piece, mod rows and the details
  page report per-file overrides between stacked mods (which file of an earlier mod is replaced,
  or by which later mod), the details page warns when the running game version is outside the
  `min` / `max` bounds declared in `game_version` (no `target` fallback, so no warning when no
  range is declared), a re-import of an existing mod is reported as an update (old → new
  version), several archives can be picked at once and produce one batch report, `.ffmods`
  bundles open from file managers and shares (`ModImportActivity` is localized and shares the
  manager's import report), search is debounced, `files`/`bytes` are cached in `.ffm-meta` so the
  list no longer walks every mod directory, and Back on a details page returns to the list on
  Android 16 (`enableOnBackInvokedCallback="false"`).
* 28 UI languages (43 + 15 new strings in 0.2.0), switchable from the title bar at any time, without
  affecting the game.
* The manager is appended as an extra `classes4.dex`, so the existing dex files and the
  huge `.so` entries are never rewritten.

## Quick start

```powershell
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass -Force
pwsh -File core/tools/prepare_work.ps1 -GameApk "D:\APK\your-firefight.apk"  # decode + patch
pwsh -File core/tools/build.ps1                                             # compile + inject + sign
pwsh -File core/tools/verify_apk.ps1                                        # static verification
adb install -r out\Firefight-Mod-Manager-13.4.1-mgr0.2.0.apk
```

For Firefight 13.4.1 also pass `-MapsDir <PC Firefight Maps dir>` to `prepare_work.ps1`: that base APK ships without `assets/Maps`, so the 36 PC maps have to be packed in.

`pwsh` in the examples is PowerShell 7; under Windows PowerShell 5.1 use `powershell -File` instead (both work).

Which tools you need, what each step does and what to do when the install fails:
**[docs/deploy.md](docs/deploy.md)**.

## Layout

```
core/                 # everything "core": sources, resources, build scripts
  src/                #   manager Java sources (com.windowsgames.firefight)
  assets/Mod/         #   sample mods shipped with the package
  tools/              #   build and verification scripts (PowerShell + Python)
  work/               #   [generated] decoded game worktree
  build/ out/ logs/   #   [generated] intermediates / artifacts / logs
docs/                 # documentation
```

The worktree, build artifacts, logs and framework file are never committed, see
`.gitignore`; the repository holds only sources, scripts and docs (< 1 MB).

## Documentation

| Document | Contents |
| --- | --- |
| [docs/deploy.md](docs/deploy.md) | **Deployment guide**: required tools, what the two commands do, what is added to the package, troubleshooting, rollback |
| [docs/deploy-mt-mcp.md](docs/deploy-mt-mcp.md) | **On-device deployment**: inject the compiled dex with MT Manager's MCP, patch the manifest and sign, without a PC toolchain |
| [docs/build.md](docs/build.md) | Build script arguments, toolchain resolution order, how the scripts verify themselves |
| [docs/architecture.md](docs/architecture.md) | Manager code structure: what each class does, how the UI is built, where data lives |
| [docs/flow.md](docs/flow.md) | Flow chart: repository layout, what the build produces and where it goes, open work |
| [docs/mod-format.md](docs/mod-format.md) | File formats of mod packages and custom maps (read this when building mods/maps) |
| [docs/project-layout.md](docs/project-layout.md) | Directory conventions and "what must not be committed" |
| [docs/history.md](docs/history.md) | Development log: what changed in each round and which traps were hit |

Chinese versions of every document live in [docs/zh-CN/](docs/zh-CN/).

## Repository conventions

Everything published on GitHub is written in **English**: the repository description,
commit messages, Pull Request titles and bodies, and issue text. Source comments and
script output are English too. Only the documents have a Chinese version, in
`docs/zh-CN/`, and `README.zh-CN.md`.

The only Chinese and Japanese left in the English tree is translation **data**, which has to
stay verbatim: the translation tables in `core/tools/l10n_*.py`, the `自定义地图` /
`カスタムマップ` patterns in `verify_apk.ps1` (they match strings inside the built package),
the `name_zh` field of the sample mod, and the Chinese versions of the documents.

## Links

| Item | Address |
| --- | --- |
| Website (game) | <http://www.windowsgames.co.uk/ff.html> |
| Repository | <https://github.com/BiancaoAwa/Firefight-Mod-Manager-Android> |
| Author | <https://github.com/BiancaoAwa> |
| Bilibili | <https://space.bilibili.com/1499437543> |
| Afdian | <https://afdian.com/a/bc_awa> |
| E-mail | BC_awa@163.com |

## License

MIT, see [LICENSE](LICENSE).

The manager code was written by this project's author; the Firefight game itself, the
official packager and the official framework are copyright Windows Games Ltd. Before
publishing a full package with the manager inside, make sure you are allowed to
redistribute the game content it contains.
