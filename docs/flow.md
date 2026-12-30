# Flow

[中文](zh-CN/flow.md) | **English**

## 1. Repository layout

```mermaid
flowchart LR
    subgraph REPO["Repository (tracked)"]
        direction TB
        ROOT["README.md / README.zh-CN.md<br/>CHANGELOG.md / LICENSE / .gitignore"]
        subgraph SRC["core/src/com/windowsgames/firefight/"]
            S1["MyGame.java<br/>launcher Activity"]
            S2["ModManagerActivity.java<br/>main screen, tabs, details and doc pages"]
            S3["ModImportActivity.java<br/>VIEW/SEND receiver"]
            S4["ModImporter.java<br/>mod files, metadata, .ffm-pack"]
            S5["ModPack.java<br/>package format 0.1.0 reader"]
            S6["Toml.java<br/>metadata parser"]
            S7["MapImporter.java<br/>custom maps, two orders"]
            S8["Ui.java / L10n.java / LogStore.java / Perms.java"]
        end
        subgraph STUB["core/stub/"]
            ST["org/libsdl/app/SDLActivity.java<br/>compile-time stub only"]
        end
        subgraph ASSETS["core/assets/Mod/"]
            A1["example-mod.zip / sample-dir/"]
        end
        subgraph TOOLS["core/tools/"]
            T1["prepare_work.ps1 / patch_worktree.py"]
            T2["build.ps1 / common.ps1"]
            T3["gen_l10n.py + l10n_data.py, l10n_extra.py, l10n_round3..7.py"]
            T4["inject_dex.py / verify_apk.ps1 / verify_apk.py / smoke_test.ps1"]
            T5["core/tools/test/<br/>PureTest.java, ModPackTest.java, run.ps1"]
        end
        subgraph DOCS["docs/"]
            D1["architecture.md / mod-format.md / build.md / deploy.md<br/>deploy-mt-mcp.md / project-layout.md / history.md / flow.md"]
            D2["zh-CN/<br/>Chinese versions"]
        end
        KS["core/keystore/testkey.jks<br/>AOSP testkey"]
    end
```

## 2. Build artifacts

```mermaid
flowchart LR
    subgraph IN["Inputs (not tracked)"]
        APK0["Firefight game APK 13.2.0"]
        FW["core/framework/1.apk<br/>apktool framework file"]
    end
    subgraph SRC2["Sources (tracked)"]
        PY["core/src + core/stub"]
        TBL["l10n tables"]
    end
    subgraph STEP["core/tools/build.ps1"]
        B1["gen_l10n.py"] --> B2["javac"]
        B2 --> B3["d8"]
        B3 --> B4["apktool b"]
        B4 --> B5["inject_dex.py"]
        B5 --> B6["zipalign + apksigner"]
    end
    APK0 -->|"prepare_work.ps1"| WT[("core/work/v35/<br/>decoded worktree, patched")]
    FW --> WT
    PY --> B2
    TBL --> B1
    WT --> B4
    B1 --> RES1[("core/work/v35/res/values*/ffm_strings.xml")]
    B2 --> RES2[("core/build/classes, mgr.jar")]
    B3 --> RES3[("core/build/dex/classes.dex")]
    RES2 --> B3
    RES3 --> B5
    B4 --> RES4[("core/build/unsigned.apk")]
    RES4 --> B5
    B5 --> RES5[("core/build/aligned.apk")]
    RES5 --> B6
    B6 --> OUT[("out/Firefight-Mod-Manager-13.2.0-mgr0.1.4.apk<br/>signed, not tracked")]
    WT -.-> LOGS[("core/logs/, core/backup/")]
    KS --> B6
```

All generated paths (`core/work/`, `core/build/`, `core/framework/`, `core/backup/`,
`core/logs/`, `out/`) are ignored by git and can be deleted at any time; the next
`prepare_work.ps1` / `build.ps1` recreates them. The offline JVM checks run without a device:

```powershell
pwsh -NoProfile -File core/tools/test/run.ps1
```

## 3. Open work

```mermaid
flowchart TB
    subgraph TODO["TODO"]
        T1["l10n_round6.py / l10n_round7.py<br/>translations are machine generated, not proof-read"]
        T2["ModImporter.readMeta<br/>the file count includes .ffm-meta"]
        T3["ModImporter legacy multi-mod archives<br/>id uniqueness is checked inside one archive only"]
        T4["Toml.java<br/>no date-time values and no multi-line strings"]
        T5["core/tools/test/<br/>not committed yet"]
    end
```

| Item | Where | Effect |
| --- | --- | --- |
| Machine-generated translations | `core/tools/l10n_round6.py`, `l10n_round7.py` | wording of the about pages, licence, exit dialog, import errors and warnings may be off in some languages |
| File count includes the metadata file | `ModImporter.readMeta` | the `files` field on the details page counts `.ffm-meta` itself |
| Legacy id uniqueness is per archive | `ModImporter.installLegacy` | two legacy archives may pick the same library id; installing the second replaces the first |
| No date-time / multi-line string support | `Toml.java` | a metadata file using TOML dates or multi-line strings is rejected as `badmeta` |
| Offline checks not in the repository | `core/tools/test/` | the 35 + 163 checks are not run by anyone cloning the repository |
