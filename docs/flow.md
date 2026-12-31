# Flow

[中文](zh-CN/flow.md) | **English**

## 1. Repository layout

```mermaid
flowchart LR
    subgraph REPO["Repository (tracked)"]
        direction TB
        ROOT["README.md / README.zh-CN.md<br/>CHANGELOG.md / LICENSE / .gitignore"]
        subgraph SRC["core/src/com/windowsgames/firefight/"]
            S1["ModGateActivity.java / Takeover.java / Sandbox.java / Perms.java<br/>launch gate, takeover and platform helpers"]
            S2["ModManagerActivity.java / ModImportActivity.java<br/>main screen and VIEW/SEND receiver"]
            S3["ModImporter.java / ModPack.java / ArchiveSource.java / BundleReader.java<br/>mod library and package format 0.2.0 reader"]
            S4["Toml.java / ModDeps.java / MapImporter.java<br/>metadata, prerequisites and custom maps"]
            S5["Ui.java / Theme.java / MdIcons.java / L10n.java / LogStore.java<br/>UI, palette, icons, localisation and logs"]
        end
        subgraph ASSETS["core/assets/Mod/"]
            A1["example-mod.zip / sample-dir/"]
        end
        subgraph TOOLS["core/tools/"]
            T1["prepare_work.ps1 / patch_worktree.py"]
            T2["build.ps1 / common.ps1"]
            T3["gen_l10n.py + l10n_data.py, l10n_extra.py, l10n_round3..10.py"]
            T4["inject_dex.py / verify_apk.ps1 / verify_apk.py / smoke_test.ps1"]
            T5["core/tools/test/<br/>PureTest.java, ModPackTest.java, TakeoverTest.java, run.ps1"]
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
        APK0["Firefight game APK 13.4.1"]
        FW["core/framework/1.apk<br/>apktool framework file"]
    end
    subgraph SRC2["Sources (tracked)"]
        PY["core/src"]
        TBL["l10n tables"]
    end
    subgraph STEP["core/tools/build.ps1"]
        B1["gen_l10n.py"] --> B2["javac"]
        B2 --> B3["d8"]
        B3 --> B4["apktool b"]
        B4 --> B5["inject_dex.py"]
        B5 --> B6["zipalign + apksigner"]
    end
    APK0 -->|"prepare_work.ps1"| WT[("core/work/v1341/<br/>decoded worktree, patched")]
    FW --> WT
    PY --> B2
    TBL --> B1
    WT --> B4
    B1 --> RES1[("core/work/v1341/res/values*/ffm_strings.xml")]
    B2 --> RES2[("core/build/classes, mgr.jar")]
    B3 --> RES3[("core/build/dex/classes.dex")]
    RES2 --> B3
    RES3 --> B5
    B4 --> RES4[("core/build/unsigned.apk")]
    RES4 --> B5
    B5 --> RES5[("core/build/aligned.apk")]
    RES5 --> B6
    B6 --> OUT[("out/Firefight-Mod-Manager-13.4.1-mgr0.2.0.apk<br/>signed, not tracked")]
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
        T1["l10n_round6.py .. l10n_round10.py<br/>translations are machine generated, not proof-read"]
        T2["ModImporter.readMeta<br/>the file count includes .ffm-meta"]
        T3["ModPack.listDocs<br/>docs are not resolved by the 7.2 language order"]
        T4["core/assets/Mod/<br/>samples are the original game's mod.json samples, not spec packages"]
    end
```

| Item | Where | Effect |
| --- | --- | --- |
| Machine-generated translations | `core/tools/l10n_round6.py` .. `l10n_round10.py` | wording of the about pages, licence, exit dialog, import errors and warnings may be off in some languages; keys added after the ten main languages' last full pass fall back to English |
| File count includes the metadata file | `ModImporter.readMeta` | the `files` field on the details page counts `.ffm-meta` itself |
| Localised docs | `ModPack.listDocs` | docs pages are listed by the index plus the `DOCS/` folder, not resolved by section 7.2 (the game-version notice only uses declared `min` / `max`; bundles are read by `BundleReader`) |
| Bundled samples are not spec packages | `core/assets/Mod/example-mod.zip`, `sample-dir/` | original game samples (`mod.json`, no `mod.txt`); importing the zip fails with `nomodtxt` |
