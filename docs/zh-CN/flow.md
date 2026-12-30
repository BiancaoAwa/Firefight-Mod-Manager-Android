# 流程图

[English](../flow.md) | **中文**

## 1. 仓库结构

```mermaid
flowchart LR
    subgraph REPO["仓库（进版本库）"]
        direction TB
        ROOT["README.md / README.zh-CN.md<br/>CHANGELOG.md / LICENSE / .gitignore"]
        subgraph SRC["core/src/com/windowsgames/firefight/"]
            S1["MyGame.java<br/>启动 Activity"]
            S2["ModManagerActivity.java<br/>主界面、页签、详情页与文档页"]
            S3["ModImportActivity.java<br/>接收 VIEW/SEND"]
            S4["ModImporter.java<br/>模组文件、元数据、.ffm-pack"]
            S5["ModPack.java<br/>模组包规范 0.1.0 读取"]
            S6["Toml.java<br/>元数据解析"]
            S7["MapImporter.java<br/>自定义地图、两种顺序"]
            S8["Ui.java / L10n.java / LogStore.java / Perms.java"]
        end
        subgraph STUB["core/stub/"]
            ST["org/libsdl/app/SDLActivity.java<br/>只用于编译的桩"]
        end
        subgraph ASSETS["core/assets/Mod/"]
            A1["example-mod.zip / sample-dir/"]
        end
        subgraph TOOLS["core/tools/"]
            T1["prepare_work.ps1 / patch_worktree.py"]
            T2["build.ps1 / common.ps1"]
            T3["gen_l10n.py + l10n_data.py、l10n_extra.py、l10n_round3..7.py"]
            T4["inject_dex.py / verify_apk.ps1 / verify_apk.py / smoke_test.ps1"]
            T5["core/tools/test/<br/>PureTest.java、ModPackTest.java、run.ps1"]
        end
        subgraph DOCS["docs/"]
            D1["architecture.md / mod-format.md / build.md / deploy.md<br/>deploy-mt-mcp.md / project-layout.md / history.md / flow.md"]
            D2["zh-CN/<br/>中文版"]
        end
        KS["core/keystore/testkey.jks<br/>AOSP 测试证书"]
    end
```

## 2. 构建产物

```mermaid
flowchart LR
    subgraph IN["输入（不进版本库）"]
        APK0["交战游戏 APK 13.2.0"]
        FW["core/framework/1.apk<br/>apktool 框架文件"]
    end
    subgraph SRC2["源码（进版本库）"]
        PY["core/src + core/stub"]
        TBL["文案表"]
    end
    subgraph STEP["core/tools/build.ps1"]
        B1["gen_l10n.py"] --> B2["javac"]
        B2 --> B3["d8"]
        B3 --> B4["apktool b"]
        B4 --> B5["inject_dex.py"]
        B5 --> B6["zipalign + apksigner"]
    end
    APK0 -->|"prepare_work.ps1"| WT[("core/work/v35/<br/>反编译工作树，已打补丁")]
    FW --> WT
    PY --> B2
    TBL --> B1
    WT --> B4
    B1 --> RES1[("core/work/v35/res/values*/ffm_strings.xml")]
    B2 --> RES2[("core/build/classes、mgr.jar")]
    B3 --> RES3[("core/build/dex/classes.dex")]
    RES2 --> B3
    RES3 --> B5
    B4 --> RES4[("core/build/unsigned.apk")]
    RES4 --> B5
    B5 --> RES5[("core/build/aligned.apk")]
    RES5 --> B6
    B6 --> OUT[("out/Firefight-Mod-Manager-13.2.0-mgr0.1.4.apk<br/>已签名，不进版本库")]
    WT -.-> LOGS[("core/logs/、core/backup/")]
    KS --> B6
```

生成出来的目录（`core/work/`、`core/build/`、`core/framework/`、`core/backup/`、`core/logs/`、
`out/`）都被 git 忽略，可随时删除；下一次 `prepare_work.ps1` / `build.ps1` 会重新生成。
离开设备也能跑的离线 JVM 用例：

```powershell
pwsh -NoProfile -File core/tools/test/run.ps1
```

## 3. 待完成功能

```mermaid
flowchart TB
    subgraph TODO["TODO"]
        T1["l10n_round6.py / l10n_round7.py<br/>译文由自动流程生成，未经母语者校对"]
        T2["ModImporter.readMeta<br/>文件计数把 .ffm-meta 也算了进去"]
        T3["ModImporter 旧版多模组包<br/>id 唯一性只在单个包内检查"]
        T4["Toml.java<br/>不支持日期时间与多行字符串"]
        T5["core/tools/test/<br/>尚未进仓库"]
    end
```

| 项 | 位置 | 影响范围 |
| --- | --- | --- |
| 自动生成的译文 | `core/tools/l10n_round6.py`、`l10n_round7.py` | 关于页、许可证、退出对话框、导入错误与警告的措辞在部分语种可能不地道 |
| 文件计数含元数据文件 | `ModImporter.readMeta` | 详情页的 `files` 字段把 `.ffm-meta` 也算了进去 |
| 旧版包 id 只在包内唯一 | `ModImporter.installLegacy` | 两个旧版包可能落到同一个库 id，后装的会替换先装的 |
| 不支持日期时间 / 多行字符串 | `Toml.java` | 用了 TOML 日期或多行字符串的元数据会被判为 `badmeta` |
| 离线用例未进仓库 | `core/tools/test/` | 克隆仓库的人不会跑到这 35 + 163 项检查 |
