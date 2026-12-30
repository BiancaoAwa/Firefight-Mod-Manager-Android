# Format of mod packages and custom maps

**English** | [中文](../zh-CN/mod-format.md)

The manager itself only "moves and registers" files; the game decides the formats. The
facts below come from the manager implementation
(`core/src/com/windowsgames/firefight/ModImporter.java`, `MapImporter.java`) and from the
string table inside the game's `libmain.so`.

## 0. Where the root is

Both the game and the manager take their root from Android's app-specific external
directory:

```
/storage/emulated/0/Android/data/com.windowsgames.firefight.mod/files/     <- <base>
├── Mod/                   data of the one active mod (raw files; the game reads only here)
├── Mod-disabled/          the mod library: inactive mods, state file, backups, index
├── Custom Maps/           custom maps
└── ...                    the game's own saves and so on
```

`<base>` is resolved by `MyGame.rootOfStatic(Context)` (`getExternalFilesDir(null)`).
The package name carries `.mod` because that is what the game manifest in the worktree
says; with a different package the package name inside the path changes too. The manager's
"About -> Manager info" shows the actual current path, use that when troubleshooting.

---

## 1. Mods

### 1.1 The shape the game accepts

The game considers **`<base>/Mod/` itself to be the mod directory**: the data files sit
directly in `Mod/` (`Mod/mod.txt`, `Mod/Data/...`), **without another `<id>/` level**.

* `mod.txt` is HTML-style tag text; the manager reads `<name>` from it as the display name;
* some community packages use `mod.json` instead, which the manager also recognises (the
  sample mod is of that kind);
* name lookup order: `mod.txt` `<name>` -> `mod.json` `name` -> empty (shown as `NA` in the UI).

`Mod/` may contain arbitrary subdirectories and files; the manager does not parse the
contents, it only moves them.

### 1.2 What the manager adds

Metadata and the index live in the library (`Mod-disabled/`), so `Mod/` stays pure data:

| Path | Contents |
| --- | --- |
| `<base>/Mod-disabled/<id>/.ffm-meta` | Install metadata (import time, source, file count; a spec package also stores version name, version code, spec_version, authors, licence, homepage, warning codes) |
| `<base>/Mod-disabled/.ffm-pack/<id>/` | Package-level files of a spec package: `Mod_Information.toml` (or the alternate spelling), `README.md`, `LICENSE`, `DOCS/**`, stored verbatim; never part of the payload and never moved on enable |
| `<base>/Mod-disabled/.ffm-enabled` | Id of the active mod (deliberately kept in the library so `Mod/` stays clean) |
| `<base>/Mod-disabled/.ffm-order` | Display order of the library: one id per line. Unknown ids are ignored, ids that are missing from the file keep their library order at the end |
| `<base>/Mod-disabled/.backup/<id>/<timestamp>/` | Automatic backup taken before an overwriting install |
| `<base>/Mod-disabled/installed.json` | Index snapshot for humans (a derived file; the manager does not rely on it) |

`<id>` is the directory name inside the library and is the mod's identity in the manager.

### 1.3 Enable / disable

The game only reads `Mod/`, so "enable" moves this mod's files from `Mod-disabled/<id>/` into
`Mod/`, and "disable" moves them back. **Only one mod can be active at a time**: enabling a mod
first moves the currently active data back into its own library directory. "Currently enabled"
in the UI simply means "its data is in `Mod/` right now".

### 1.4 The three import sources

| Source | Description |
| --- | --- |
| `assets/Mod/*.zip` | Mod packages bundled in the APK; the zip holds `mod.json` plus contents |
| `assets/Mod/<id>/mod.json` | Directory-form mods bundled in the APK |
| External `.zip` / `.ffmod` | Chosen in the file picker, or sent in from another app via "share / open with" (received by `ModImportActivity`) |

Two zip layouts are supported: a **flat package** (`mod.json` at the zip root) and a
**single-top-directory package** (such as `example-mod/mod.json`, where the manager strips
that directory level).

Since round 11 an archive may also hold **several mods at once**: every directory that holds a
`mod.txt` directly (down to a nesting depth of 4) becomes one mod, and `__MACOSX/`,
`.DS_Store`, `Thumbs.db` and `desktop.ini` are dropped while unpacking. An id that appears
twice inside the same archive is suffixed (`id_2`, `id_3`) instead of overwriting the earlier
one. An archive without any `mod.txt` is treated as one single mod, as before; in that case a
single top-level `Mod/` or `mod/` directory is stripped.

An import always lands in `Mod-disabled/<id>/` first; it only moves to `Mod/` when the user
taps "enable" in the UI, so a freshly imported mod cannot affect the game before you have
looked at it.

### 1.5 Built-in samples

The repository ships two samples (`core/assets/Mod/`) so the import flow can be tried on a
device right after installing:

* `example-mod.zip` (537 B): inside the zip are `mod.json` (268 B) + `README.txt`;
* `sample-dir/mod.json` (268 B) + `sample-dir/README.txt` (35 B): directory form.

Both samples have the same contents:

```json
{
  "id": "example-mod",
  "name": "Example Mod",
  "name_zh": "示例模组",
  "version": "1.0.0",
  "gameVersion": "13.2.0",
  "type": "data",
  "description": "Built-in sample mod shipped in assets/Mod. ..."
}
```

If you do not want the samples, delete `core/assets/Mod/` before running
`prepare_work.ps1` (the script then skips that step).

### 1.6 Mod packages (format 0.1.0)

An archive whose root holds `Mod_Information.toml` or `ModInformation.toml` is read as a
Firefight mod package (spec 0.1.0; the field definitions and author rules live in that
specification's `docs/spec.md`, this section lists what the manager does with them).
`.ffmod` and `.zip` are treated alike; `.ffmod` has no registered MIME type, so "open with"
matches the file name suffix.

**Read order**

1. Scan entry names: `\` counts as `/`; an absolute path, a `..` segment, a drive letter (a
   segment such as `C:`) or a segment longer than 255 bytes rejects the whole archive (`badname`).
2. Look for the metadata file at the root: `Mod_Information.toml` first, then
   `ModInformation.toml`. Neither present -> imported as a **legacy package** (see 1.4, the
   multi-mod behaviour stays) with the `meta_missing` warning.
3. Validate the metadata: required are `name` (1-64 characters), `version_name` (`X.Y.Z`, no
   leading zeros), `version_code` (non-negative integer), `game_version`, `authors` (at least
   one string); optional are `spec_version`, `id`, `update_code`, `license`, `description`,
   `homepage`, `docs`; unknown fields are ignored.
4. Pick the payload root: a `Mod/` entry means `Mod/` (missing `Mod/mod.txt` -> `nomodtxt`);
   without `Mod/` the shallowest directory that directly holds `mod.txt` wins, more than one at
   that depth -> `ambiguous`, none -> `nomodtxt`. `Mod/Mod/` anywhere -> `nestedmod`.
5. Only the payload (with the payload-root prefix stripped) is installed into
   `Mod-disabled/<id>/`; package files (metadata, `README.md`, `LICENSE`, `DOCS/**`) are stored
   verbatim in `Mod-disabled/.ffm-pack/<id>/`; other top-level entries are ignored.
   `<id>`: metadata `id` (`[a-z0-9._-]{1,64}`) -> archive file name without extension -> `name`.
   When the files cannot be saved the install fails with `save`.
6. A spec package installs exactly one mod. Installing over an existing `<id>` backs up the old
   payload first and replaces it as a whole, so stale files never remain.

**Verdicts** (errors reject the package and leave the library untouched; warnings import it,
are stored in the `warnings` field of `.ffm-meta`, listed in a dialog after the import and on
the details page)

| Condition | Verdict | Code |
| --- | --- | --- |
| Not a readable zip | error | `badzip` |
| Entry name breaks the rules | error | `badname` |
| `mod.txt` missing (including `Mod/mod.txt`) | error | `nomodtxt` |
| Metadata unparseable, required field missing or wrong type | error | `badmeta` |
| `version_name` is not `X.Y.Z` or `version_code` is negative | error | `verfmt` |
| Nested `Mod/Mod/` | error | `nestedmod` |
| Two folders at the same depth hold `mod.txt` | error | `ambiguous` |
| Package files cannot be saved | error | `save` |
| No metadata file | warning | `meta_missing` |
| `spec_version` missing (treated as 1) | warning | `spec_missing` |
| `spec_version` higher than the supported 1 | warning | `spec_newer` |
| `license` is set but the archive has no `LICENSE` | warning | `nolicense` |
| A `docs` entry points to a missing file (entry ignored) | warning | `nodoc` |
| An optional field is invalid or of the wrong type (field ignored) | warning | `badfield` |

**Details page and docs**

The "Details" button on a mod card opens the details page: the fields stored in `.ffm-meta`
(labelled with the metadata keys: `id`, `name`, `version_name`, `version_code`, `spec_version`,
`game_version`, `authors`, `update_code`, `license`, `description`, `homepage`, `type`,
`source`, `installed`, `files`, `path`), the warning list and the `DOCS` list. The `DOCS` list
holds the indexed pages whose file exists (in index order, showing `title` and `lang`) followed
by the `.md` pages under `DOCS/` that the index does not mention (sorted by path, title taken
from the file name without extension). Tapping a page shows its text (UTF-8, up to 1 MB,
Markdown not rendered).

**Legacy compatibility**

Archives without a metadata file keep the legacy rules of 1.4: one mod per folder holding
`mod.txt` directly (several allowed), or the whole archive as one mod; the entry-name check
(rule 1) applies to them too, and `.ffm-meta` records the `meta_missing` warning.

---

## 2. Custom maps

### 2.1 The shape the game accepts

* Map directory `<base>/Custom Maps/`, **one folder per map, named after its 4-character code**:

  ```
  Custom Maps/<CODE>/<CODE>-world.dat
  Custom Maps/<CODE>/<CODE>-contours.png
  Custom Maps/<CODE>/<CODE>-tileNN.jpg
  Custom Maps/<CODE>/<CODE>-scenarios.dat      (may also be -scenarios.txt)
  ```

  The code must be 4 letters or digits (`^[A-Za-z0-9]{4}$`).

* **`CustomMapCodeNames.txt` must exist in the same directory and register that 4-character
  code**, otherwise the game ignores the map. The manager appends the registration
  automatically when importing a map.

### 2.2 Enable / disable and order

The code table is the switch, but the order is kept by the manager:

* the code is listed -> the map is enabled; deleting that line -> the map is disabled (the
  **map directory is left alone**, so it can be enabled again at any time);
* at most **27 codes** may be listed (`MapImporter.MAX_LOAD`); enabling one more is refused
  with a message instead of growing the file;
* the **display order** of all maps lives in `<base>/Custom Maps/.ffm-map-order` (one code per
  line), so even maps that are not enabled can be arranged; the display order is the manager's
  own list order and does not reach the game;
* the **line order of the listed codes in `CustomMapCodeNames.txt` is the load order in the
  game**, and the manager shows it as the per-row "load number" with its own up/down buttons.
  Maps that are not listed have no load number;
* the two orders are independent. Moving a map in the display order or changing its display
  number only rewrites `.ffm-map-order`; moving a map in the load order or changing its load
  number only permutes the code lines of `CustomMapCodeNames.txt`, keeping comment and blank
  lines in their relative positions.

### 2.3 Map packages

Map packages downloaded from the internet are usually "an archive named after the
4-character code". The manager unpacks it into `Custom Maps/<CODE>/` and then registers
`<CODE>` in `CustomMapCodeNames.txt`.

The UI name comes from the first `<name>` under `<map>` in `<CODE>-scenarios.txt` (or
`.dat`); if that cannot be read, the 4-character code is shown. The file size is the sum of
all files inside that map directory.

The row thumbnail is `<CODE>-map.jpg`; when that file is missing the manager falls back to any
other `.jpg` / `.jpeg` / `.png` in the map directory whose name contains "map" (preferring one
starting with the code), then to any image, and draws an empty frame when there is none.

After a mod or map change the manager offers to restart the game, because the change only
takes effect on the next start.
