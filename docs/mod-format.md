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
| `<base>/Mod-disabled/<id>/.ffm-meta` | Install metadata (import time, source, file count; a spec package also stores version_name, version_code, spec_version, game_version and its min/max/dev, authors, licence, archive file name, whether the metadata `id` was accepted, warning codes) |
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

Every external archive is read with the package rules of 1.6 (the payload root is the top-level
`Mod/` folder, the shallowest folder that directly holds `mod.txt`, or the archive root when
`mod.txt` sits there). An archive that carries several mods (more than one folder directly holding
`mod.txt`) is a **bundle** and is rejected with `bundle`; an archive without any `mod.txt` is
rejected with `nomodtxt`. An archive without a metadata file is imported as a legacy package (see
1.6); archives without `mod.txt` used to be installed as one loose mod before 0.1.4 and no longer are.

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

These two are the original game's sample assets in the old `mod.json` form: they are not
specification 0.2.0 packages (no `mod.txt`), and the manager's archive importer rejects them with
`nomodtxt`. To try the manager's import flow, build a package as described in 1.6.

If you do not want the samples, delete `core/assets/Mod/` before running
`prepare_work.ps1` (the script then skips that step).

### 1.6 Mod packages (specification 0.2.0)

The manager reads archives as Firefight mod packages following the **published specification
v0.2.0** (`docs/spec.md` of Firefight-Modpack-Specification is normative; this section lists how
the manager applies it). `.ffmod` and `.zip` are treated alike; `.ffmod` has no registered MIME
type, so "open with" matches the file name suffix.

**Read order (specification section 9)**

1. Read the zip central directory. Not a readable zip -> `badzip`. An entry that is encrypted or
   uses a compression method other than store (0) or deflate (8) -> `badmethod`. A symbolic link
   -> `symlink`; an entry that is neither a regular file nor a directory -> `badname`.
2. Entry names (section 4.2): `\` counts as `/`; an absolute path, a `..` segment, a drive letter,
   an empty segment or a segment over 255 bytes rejects the archive (`badname`); two entries that
   normalise to the same path -> `duppath`.
3. Payload root (section 5):
   - a top-level `Mod/` directory (fixed names match ASCII case-insensitively, the exact spelling
     is preferred) is the payload root and `Mod/mod.txt` must be a regular file, otherwise
     `nomodtxt`;
   - otherwise the shallowest directory that directly contains `mod.txt` is the root; a `mod.txt`
     at the archive root makes the archive root the payload root;
   - no directory directly contains `mod.txt` -> `nomodtxt`; more than one -> `bundle` (rejected:
     a package carries exactly one mod, bundles belong to a separate format);
   - a nested `Mod/` directory inside the payload root -> `nestedmod`;
   - archiving-system metadata does not count when locating the payload and is never copied:
     `__MACOSX/`, files whose name starts with `._`, `.DS_Store`, `Thumbs.db`, `desktop.ini`;
   - top-level entries outside the fixed names are ignored.
4. Metadata file (section 6): root-level `Mod_Information.toml`, else `ModInformation.toml`
   (ASCII case-insensitive, exact spelling preferred). Neither present -> **legacy package**,
   imported with the warning `meta_missing` and `spec_version` `"0.2.0"`.
5. Validate the metadata (section 10): UTF-8 without a byte order mark, TOML v1.0. An error
   rejects the package before anything is written to the library; a warning imports it and is
   stored in the `warnings` field of `.ffm-meta`.

**Metadata fields**

| Field | Requirement | Manager behaviour |
| --- | --- | --- |
| `spec_version` | `X.Y.Z` string | absent -> warning `spec_missing`, treated as `0.2.0`; not a string or not `X.Y.Z` -> `badver`; greater than `0.2.0` -> warning `spec_newer` (import continues) |
| `name` | 1-64 characters | stored |
| `version_name` | `X.Y.Z` string | stored; not `X.Y.Z` -> `badver` |
| `version_code` | integer >= 0 | stored (with `version_name`, recorded for later version comparison) |
| `game_version` | table: `target` required; `min`, `max`, `dev` optional; dotted integers without leading zeros | shown on the details page; missing, malformed or `min` > `max` -> `gamever` |
| `authors` | non-empty array of non-empty strings | stored, joined with ", " |
| `id` | `[a-z0-9][a-z0-9._-]{0,63}` | accepted -> the library key; a string that does not match -> warning `id_invalid`, ignored; not a string -> `badfield` |
| `license` | SPDX string | shown; present but no root `LICENSE` -> warning `nolicense` |
| `description` | one line, at most 200 characters | shown; longer or with a line break -> `badfield` |
| `links` | array of tables: `url` required string, `title` optional string | entry not a table, `url` missing or not a string, `title` not a string -> `linkerr`; a `url` that is not an absolute `https` URL -> warning `link_url`, the entry is ignored |
| `docs` | array of tables: `file` required, `lang`/`title` optional strings | `file` missing, not a string, absolute, with `\` or with a `..` segment -> `docpath`; the named file is absent -> warning `nodoc`, the entry is ignored |

A REQUIRED field that is missing or of the wrong type, and an OPTIONAL field of the wrong type,
are errors (`badfield`); unknown keys are ignored. The SHOULD-notice when the running game lies
outside `game_version` is implemented in 0.2.0 and follows section 6.3 strictly:
only a declared `min` / `max` bounds the range (`target` is never a fallback; a missing side is
unbounded, and with neither declared there is no warning). When the running game (own package
`versionName`) is below the lower bound or above the upper bound, the details page shows a warning
card (as `13.0 ~ 13.3.0` / `13.5.0+` / `<= 13.2.0`); no warning code is written. Still not
implemented: the localised-page resolution order of section 7.2.

**Verdicts** (errors reject the package and leave the library untouched; warnings import it, are
stored in `warnings`, listed in a dialog after the import and on the details page)

| Condition | Verdict | Code |
| --- | --- | --- |
| Not a readable zip | error | `badzip` |
| An entry is encrypted or uses a method other than store/deflate | error | `badmethod` |
| Entry name breaks section 4.2, or an entry is neither a regular file nor a directory | error | `badname` |
| An entry is a symbolic link | error | `symlink` |
| Two entries normalise to the same path | error | `duppath` |
| Top-level `Mod/` exists but `Mod/mod.txt` is absent or not a regular file | error | `nomodtxt` |
| No directory directly contains `mod.txt` | error | `nomodtxt` |
| Nested `Mod/` directory inside the payload root | error | `nestedmod` |
| More than one directory directly contains `mod.txt` (bundle) | error | `bundle` |
| Metadata not UTF-8 without BOM, or not valid TOML v1.0 | error | `badmeta` |
| `spec_version` not `X.Y.Z`, or `version_name` not `X.Y.Z` | error | `badver` |
| REQUIRED field missing or of the wrong type; OPTIONAL field of the wrong type | error | `badfield` |
| `game_version` missing, malformed, or `min` > `max` | error | `gamever` |
| `links` not an array, entry not a table, `url` missing, `title` not a string | error | `linkerr` |
| `docs` not an array, entry not a table, `file` missing/not a string/absolute/`\`/`..` | error | `docpath` |
| Package files cannot be saved | error | `save` |
| Metadata file absent | warning | `meta_missing` |
| `spec_version` absent | warning | `spec_missing` |
| `spec_version` greater than `0.2.0` | warning | `spec_newer` |
| `id` is a string that does not match the id pattern (ignored) | warning | `id_invalid` |
| A link `url` is not an absolute `https` URL (entry ignored) | warning | `link_url` |
| `license` is set but there is no `LICENSE` | warning | `nolicense` |
| A `docs` file is absent (entry ignored) | warning | `nodoc` |

A rejected import shows the localised verdict in the toast, followed by the error detail (the
field name such as `links[0].url`, or the offending entry path).

**Identity and storage**

`<key>` is the library key: the metadata `id` when it was accepted; otherwise the pair of `name`
and the archive file name (`<name>_<archive base>`, each part at most 48 characters); for a legacy
package the archive base name. Payload files (payload root stripped) go to
`Mod-disabled/<key>/`; package files (the metadata file, root `README.md`, `LICENSE`, everything
under `DOCS/`) go verbatim to `Mod-disabled/.ffm-pack/<key>/`. Nothing else from the archive is
copied, and when the archive root is the payload root the package files stay out of the payload.
Installing over an existing key backs up the old payload first and replaces the payload and the
package files as a whole, so stale files never remain.

**Details page and docs**

The details page shows `id` (only when the metadata id was accepted), `name`, `archive`,
`version_name`, `version_code`, `spec_version`, `game_version` (and `game_version.min/max/dev`),
`authors`, `license`, `description`, `links`, `type`, `source`, `installed`, `files`, `path`, then
the recorded warnings and the `DOCS` list. Links come from the stored metadata file (absolute
`https` only). The `DOCS` list holds the indexed pages whose file exists (index order; `title`
defaults to the file stem of section 7.1) followed by the `.md` pages under `DOCS/` that the index
does not mention (sorted by path; title is the stem, language tag from the `_<lang>` suffix).
Tapping a page shows its text (UTF-8, up to 1 MB, Markdown not rendered).

**Legacy packages**

An archive without a metadata file is located by the same payload-root rules; it is imported with
the `meta_missing` warning, key = archive base name, name = `<name>` from `mod.txt` (else the
archive base name), `spec_version` `"0.2.0"`, and no package files. Several `mod.txt` folders ->
`bundle`; none -> `nomodtxt`.

---

### 1.7 What 0.2.0 adds

**Archive layout (section 10.2 of spec 0.2.0).** The top level decides what an archive is:

1. top level holds `Mod/` or a metadata file -> one package (payload root `Mod/`, or the
   unique shallowest folder directly holding `mod.txt`; a second folder with `mod.txt` beside
   `Mod/` is `conflict`);
2. top level holds `mod.txt` -> one legacy package whose payload is the archive root (a
   `Sub/mod.txt` below it stays payload);
3. top level holds one or more folders -> a **bundle**: a folder with `Mod/` or metadata is a
   package member, a folder directly holding `mod.txt` is a legacy member, other folders are
   ignored; members are processed in directory-name code point order;
4. otherwise a single folder anywhere directly holding `mod.txt` is a legacy package;
5. anything else is rejected with `nomodtxt`.

**Bundle members.** One archive may hold at most 32 members (more -> `toomany`). Every member
is validated on its own; one rejected member does not block the others and the import report
lists each member as ok / warn / rejected with its code and detail. A duplicate `id` among
members adds `dup_id` to the later member. Library keys: the accepted `id`; otherwise
`name_archiveBase` for spec packages, the archive base for legacy members; with more than one
member `@<member>` is appended (member dir escaped: UTF-8 bytes outside `[A-Za-z0-9._-]` as
`%XX` uppercase, at most 64 chars, whole key at most 100). A single-member bundle keeps the
plain base key. Bundle-level `README.md` / `LICENSE` at the archive root go to
`Mod-disabled/.ffm-pack/.bundle/<base>_<hash8>/`.

**`requires`.** Optional array of 1-64 char ids (`[a-z0-9][a-z0-9._-]*`). Invalid entries are
skipped with the `badreq` warning, duplicates are dropped; a non-array value warns `badreq`
and is ignored. Stored as `requires=a,b` in `.ffm-meta`. At enable time prerequisites are
resolved by exact key first, then by accepted id (`ModDeps`), enabled in dependency order and
moved directly above the dependent; missing tokens and cycles block the enable with a message.

**Limits and new codes.** At most 4096 entries (`toomany`), 256 MiB per entry, 512 MiB total
uncompressed and an expansion ratio of 100 (`toobig`), metadata 512 KiB. `conflict` rejects a
package with two competing payload roots; `dup_id` and `badreq` are warnings.

**Library layout (0.2.0).** `Mod-disabled/<key>/` holds the full payload plus `.ffm-meta` of
every installed mod; the game's `Mod/` directory is a derived overlay rebuilt in list order
(a later mod overrides files of an earlier one). `.ffm-order` holds the list order and
`.ffm-enabled` the enabled keys; enabling moves prerequisites above the dependent.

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

Since 0.2.0 there is **one order only**: the list order is the final load order
(`<base>/Custom Maps/.ffm-map-order`, one code per line, including maps that are not enabled).
Enable / disable is just a switch and never moves a map:

* the code is listed -> the map is enabled; deleting that line -> the map is disabled (the
  **map directory is left alone**, so it can be enabled again at any time);
* at most **27 codes** may be listed (`MapImporter.MAX_LOAD`); enabling one more is refused
  with a message instead of growing the file;
* after every change (enable, disable, reorder, delete, import) the manager **projects the
  enabled maps in list order** into `CustomMapCodeNames.txt`: the listed code lines are
  rewritten in the new order while comment and blank lines keep their positions; disabled maps
  take no line;
* the `#number` of a row is its list position; an enabled map also shows its load number in
  that projection (starting at 1), a disabled map has none;
* dragging a row's handle or using move up / move down re-projects the enabled maps; moving a
  disabled map changes nothing in the code table.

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

### 2.4 Manager additions (0.2.0)

* **Overlay report** `Mod-disabled/.ffm-overlay`: line 1 is `sig=<enabled key order + payload/meta
  fingerprint of every slot>`; every following line is `O<TAB><loser><TAB><winner><TAB><relPath>`
  for a file in `Mod/` overwritten by a later mod. When the enabled list and fingerprints are
  unchanged and `Mod/` exists the rebuild is skipped; otherwise `Mod/` is rebuilt and the report
  rewritten. The manager reads this report to show "overrides N file(s) of earlier mods" and
  "overridden by later mods: N file(s)".
* **`Mod-disabled/.ffm-meta` now stores `bytes=`** next to `files=` (bytes). When both are present
  the list uses them directly and does not walk every mod directory; when one is missing the
  manager walks the directory once and writes the values back.
* **Re-installing an existing mod**: the old payload is backed up and replaced, and the UI / import
  report show `Updated: <old> -> <new>`; no update line when the versions are equal or missing.
  Multi-archive imports (up to 20 selected `.ffmod` / `.ffmods` at once) produce one batch report
  with a per-archive summary (Installed / warnings / rejected), update lines and failure reasons.
* **System entry point**: both `.ffmod` and `.ffmods` open `ModImportActivity` from a file manager
  or share (VIEW), running the same `ModImporter.importArchive` validation and import path; the
  displayed file name is resolved through `OpenableColumns.DISPLAY_NAME` first instead of the
  DocumentsUI document id (such as `msf:40`).
* **Library key**: in batch imports a member's library key is still the archive name without
  extension, or the member subdirectory name of a legacy bundle; importing the same key again is
  treated as an update.
