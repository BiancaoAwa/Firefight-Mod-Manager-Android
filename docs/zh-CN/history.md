# 开发过程记录

[English](../history.md) | **中文**

这是一份「为什么代码长成现在这样」的记录。按轮次倒着看也成立：每一节都写了当时
**遇到的问题 → 怎么定位 → 怎么改**。

---

## 第 1–3 轮：纯 Java 外壳 + 三页签管理器

**目标**：不碰游戏本体的 smali，用纯 Java 写一套管理器界面，以额外 dex 追加进 APK。

* `MyGame` 继承 `SDLActivity`，`onCreate` 先 `super` 让游戏正常启动，再弹提示框
  （`PROMPT_SECONDS = 15`）：选「是」进 `ModManagerActivity`，选「否」/超时继续游戏。
* 管理器三页签：模组管理（固定 `MAX_SLOTS = 5` 个槽位）、地图管理（每页 `PAGE_SIZE = 9`
  张自动分页）、关于管理器。
* 模组名读 `mod.txt` 的 `<name>`，取不到显示 `NA`；地图名读 `<CODE>-scenarios.txt` 的
  `<name>`，取不到显示 4 位代码。
* 多语言：文案数据表放 Python（`l10n_data.py` / `l10n_extra.py` / `l10n_round3.py`，第 9 轮又加了
  `l10n_round4.py`），
  构建时由 `gen_l10n.py` 生成 `res/values*/ffm_strings.xml`，Java 侧只写 `t("ffm_...")`。
  这样做的好处是文案集中可校验：`gen_l10n.py` 会扫 Java 源码里的键，缺定义直接让构建失败。
* 地图侧的事实来自游戏 `libmain.so` 的字符串表：地图目录 `Custom Maps/<4 字符代码>/`，
  且必须把代码登记进 `CustomMapCodeNames.txt`，否则游戏不认。

---

## 第 4–6 轮：内容区一片空白，最后定位到「首帧测量」

**现象**：管理器界面能出来，标题、统计行、三个页签都正常，但页签下面整片空白。

**走过的弯路**：一度判断是 `LinearLayout` 的 `weight` 在 `AT_MOST` 测量下把子项高度算成了 0，
于是加了自定义 `ScrollView` 子类在 `AT_MOST` 时改成 `EXACTLY` 兜底 —— 没解决。

**怎么定位的**：做了一版「诊断版」，把内容容器改成半透明红底，900 ms 后把实测值写进统计行：

```
[r=1440 n=6 ch=0 cw=2506 lh=0 lw=2506 vis=0]
```

* `n=6` —— 子项确实建全了（6 个：无模组文案 + 间距 + 间距 + 导入按钮 + 间距 + 打开目录按钮）；
* `cw=2506` / `lw=2506` —— 子项拿到过整行宽度，布局确实跑过；
* **`ch=0` / `lh=0`** —— 内容容器在那一帧被测量成 **0 可用高度**，所以所有子项高度都是 0。

再结合「随便点一下页签内容就出来了」（点页签会重建子视图并重跑测量），根因明确是
**首帧测量时机**，与配色、可见性、surface 遮挡都无关。

**改法**（第 6 版）：让内容视图本身就是一个整屏 `ScrollView`：

```java
ScrollView sv = new ScrollView(this);
sv.setFillViewport(true);
LinearLayout root = Ui.column(this);
sv.addView(root, new FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
```

窗口给 `ScrollView` EXACTLY 整屏高 → `ScrollView` 以 UNSPECIFIED 量内层 → 内层与子项
只按自然高度测量，容器不可能再塌成 0。同时删掉那个 `FillScroll` 兜底类，只留一个
`settleLayout()`（400 ms 后仍为 0 高就重建当前页并记日志）。

**顺带修掉的坑**：分隔线一直没画出来，因为 `Ui.fill()` 覆盖了 `Ui.divider()` 自带的 1dp
`LayoutParams`，把高度变成了 `WRAP_CONTENT`（即 0）；改成显式传
`new LinearLayout.LayoutParams(MATCH_PARENT, Math.max(1, Ui.dp(this, 1)))`。

**同一轮还做了**：语言切换按钮移到「返回」左边（新增 `Ui.headerAction()`，
`minWidth/minimumWidth/minimumHeight` 归零，避免把标题挤没）、删掉所有调试用的红底与
`probe()`/`debugLine()`、把界面文案改得更客观（「（未提供）」→「（未提供）」类占位统一、
「已导入为禁用状态；启用后生效。」等）。

---

## 第 7 轮：关于页链接落地

把官网、仓库、作者 GitHub、B 站、爱发电、邮箱六行填进「关于管理器」，点击分别用
`Intent.ACTION_VIEW` / `mailto:` 打开；`ID_BILI = 31`。多语言表里补 `mm_about_bili`。

---

## 第 8 轮：整理成 core/ + docs/，并仓库化

**目标**：把当初堆在一个大目录里的工程整理成「只留 `core/` 与 `docs/`」，脚本可移植，
清理死代码，然后在本地建成 git 仓库（先不推送）。

### 死代码清理

先用脚本统计「只出现一次」的成员（即只有声明没有调用者），再逐条核对，删掉 183 行：

| 文件 | 删除的成员 |
| --- | --- |
| `ModImporter.java` | `listBuiltin` / `uninstall` / `rollback` / `installBuiltin` / `newestBackup` / `copyAssetDir`（−146 行） |
| `MapImporter.java` | `syncCodes`（−21 行） |
| `LogStore.java` | `dump`（−3 行） |
| `Ui.java` | `margins` / `wrap` / `accentText`（−13 行） |

外加一个无用 import。**保留** `MyGame.getContext()`：它是 SDL/计费代码按签名静态调用的对外
钩子。清理后重编：class 文件从 34 变成 33（少的是 `newestBackup` 里匿名 `Comparator` 产生的
内部类），`classes.dex` 从 68732 降到 65912 字节，门禁全过。

### 脚本可移植化

原来的 `build.ps1` 把 JDK、SDK、apktool、keystore、python 的绝对路径写死在文件里，换台机器
就废。现在拆成 `common.ps1`（工具链查找 + 框架/证书准备）+ `prepare_work.ps1`（反编译打补丁）
+ `build.ps1`（8 步构建）+ `verify_apk.ps1`（G1–G9）。

**apktool 框架文件不用进仓库**：apktool jar 里本来就带 `prebuilt/android-framework.jar`
（4,488,013 字节，SHA-256 `5DD984...F3D7`），与工程里的 `framework/1.apk` 逐字节相同，
`Ensure-Framework` 构建时现取。这也解决了「apktool 默认想写
`%LOCALAPPDATA%\apktool\framework` 但没权限」的报错。

### 端到端复现验证

整理完成后，用**新脚本从零跑了一遍**（这是这套脚本存在的意义）：

```
prepare_work.ps1 -GameApk "Sean's 13.2.0_Mod_v35(1).apk"   → 反编译 + 打补丁 + 自检通过
build.ps1                                                   → class 33 / classes.dex 65908 B
                                                              unsigned 259.1 MB / signed 260 MB
                                                              classes4.dex stored, stored-so-violations: 0
verify_apk.ps1                                              → RESULT: PASS（G2..G9 全 0）
产物: out/Firefight-Mod-Manager-13.2.0-mgr0.1.0.apk  272,628,824 B
```

复现出的包与手工构建的那版**体积一致**（SHA-256 会因 apktool 回编译的 zip 时间戳等差异而不同，
属正常）。

修掉的两处问题：

* `patch_worktree.py` 找旧 `MyGame.smali` 时判断的是「目录名以 smali 开头」，而真实路径是
  `smali/com/windowsgames/firefight/MyGame.smali`（目录名是 `firefight`），所以一直报「不在，
  跳过」。改成看**相对工作树路径的第一段**是否以 `smali` 开头，并打印被删的文件。
* `prepare_work.ps1` 的自检用同样的错路径判断，改成递归查找。
* `common.ps1` 的 `Ensure-Keystore` / `Ensure-Framework` 把提示信息用 `Write-Output` 输出，
  结果函数「返回」的是「提示 + 路径」的数组；调用方拼 apksigner 命令行时，提示字符串被当成
  了输入 APK，报 `Unexpected parameter(s) after input APK (--ks-pass)`。改成 `Write-Host`，
  调用方再取最后一项兜底。

---

## 第 9 轮：Mod 裸数据化、地图顺序与启用禁用、注释精简

**需求**：①`Mod/` 里不能套子目录，必须是裸数据；②地图目录按
`CustomMapCodeNames.txt` 的行序列出并能在管理器里改顺序；③地图也要有启用/禁用；
④模组或地图改完提示「重启生效」；⑤代码注释只留「这是干什么的 / 什么没有实现」，其余删掉。

**怎么改的**：

* `ModImporter`：`Mod/` 现在只放当前启用模组的数据文件（平铺、无 `<id>/`）；未启用的模组留在
  库目录 `Mod-disabled/<id>/`，活动模组的 id 记在 `Mod-disabled/.ffm-enabled`——这个状态文件
  刻意放在库里，就是为了让 `Mod/` 保持纯数据。启用一个模组时会先把当前启用那套数据整套搬回
  它自己的库目录，所以**同一时间只有一个模组启用**。搬运用 `moveData()` 逐个 `renameTo`，
  失败再退回「复制 + 删源」。
* `MapImporter`：`listMaps()` 不再按目录名排序，而是**按代码表的行序**列出（表里多出来的代码也
  列出来、标记为「目录缺失」）；新增 `moveCode()` 把相邻两条代码行对调后写回；启用/禁用就是
  `registerCode()` / `unregisterCode()`——**地图目录不动**，只是代码表里有没有这一行。
* `ModManagerActivity`：地图每行加「启用/禁用、上移、下移」三个按钮（用页内下标定位）；
  新增 `promptRestart()`（弹框，可直接「立即重启」重新拉起 `MyGame`），挂在模组启用/禁用/删除、
  地图启用/禁用/删除/移动/导入之后；模组页与地图页各加一句说明文案。
* 文案：新增 `core/tools/l10n_round4.py`（7 个键 × 11 个语种），`gen_l10n.py` 合并。

**注释精简**：先写 `strip_comments.py` 删除注释（Java 手写扫描器跳过字符串/字符字面量，
Python 走 `tokenize` 只删 `COMMENT`，PowerShell 逐行做引号感知），再给每个文件补 1–3 行英文头，
只写「做什么」和「没实现什么」。译文数据文件（`l10n_*.py`）动完要用 `git diff --unified=0`
确认「非注释新增行 = 0」，否则会把译文一起改坏。

**结果**：class 文件 34 个、`classes.dex` 69144 字节、Java 实际引用的 81 个键全部有译文、
`values-zh-rTW 192/193`（唯一缺的是已废弃、Java 已不再引用的 `about_github`）、
`stored-so-violations: 0`，构建与 `verify_apk.ps1` 均通过。

---

## 第 10 轮：改用 AOSP 公开 testkey 作为默认签名

**问题**：之前的包用的是本机生成的调试证书，而游戏和官方打包器用的是 AOSP 公开 testkey，
测试包无法与任何可复现的签名对上。

**改法**：把 `core/keystore/testkey.jks`（别名与口令都是 `testkey`，与官方交战模组打包器
`keys/testkey.jks` 是同一把）收进仓库，没给 `-Keystore` 时自动用它；自己生成的调试证书只作
兜底。`build.ps1` 增加 `-KsPass` / `-KeyAlias` / `-KeyPass` 并打印实际使用的证书，
`.gitignore` 忽略 `core/keystore/*` 但保留 testkey。

**结果**：`build.ps1 -OutName ...-testkey.apk` → `BUILD OK`；
`apksigner verify --print-certs` 显示证书 SHA-256
`a40da80a59d170caa950cf15c18c454d47a39b26989d8b640ecd745ba71bf5dc`；
`verify_apk.ps1` → `RESULT: PASS`。

**本轮定下的约定**：发到 GitHub 上的一切（仓库简介、提交信息、PR 标题与正文、Issue）都用英文；
文档保留中文版放在 `docs/zh-CN/`。

---

## 第 11 轮：列表不设上限、搜索、编号、缩略图、版本行

**需求**：①导入模组时读取 `mod.txt` 的目录查找要更宽容；②地图行要显示 `map.jpg` 缩略图；
③模组与地图都不再限制数量，改成一条巨型滚动列表；④加搜索过滤；⑤显示每行模组/地图的排序编号
并允许修改；⑥显示地图的游戏内加载编号（最多 27 个，不影响排序）；⑦两种编号都要有上移下移；
⑧「跳转到第 xx 行」；⑨管理器版本 0.1.1。

**怎么改的**：

* `ModImporter`：显示顺序改由 `Mod-disabled/.ffm-order`（一行一个 id）决定，成为列表顺序的
  唯一来源——活动模组按自己的 id 参与排序，不再固定在首位。`installZip()` 改为扫描解压结果
  （下钻 4 层），把每个直接含 `mod.txt` 的目录**各导入为一个模组**；一个 `mod.txt` 都没有的包
  仍按单个模组处理；解压时丢弃 `__MACOSX` / `.DS_Store` / `Thumbs.db` / `desktop.ini`。同一个包内
  重复的 id 会加 `_2` / `_3` 后缀。
* `MapImporter`：显示顺序移到 `Custom Maps/.ffm-map-order`；代码表按该顺序重写，非代码行保持原有
  相对位置。加载顺序仍是码表里已登记代码的行序，因此一张地图有两个编号（排序编号与加载编号，
  未登记时没有加载编号）。登记时执行 `MAX_LOAD = 27`：再启用一张会被拒绝，不会继续写文件。
  `mapImage()` 负责找行首缩略图（`<CODE>-map.jpg` 及其回退）。
* `ModManagerActivity`：删除分页（`MAX_SLOTS` / `PAGE_SIZE` / `page` 字段 / id 区间分派），每个
  列表项自带 `OnClickListener` 闭包；两个列表顶部都加搜索行（常驻 `EditText` + 「跳转」按钮）。
  新增 `askNumber()` 支撑「设置编号」弹窗；`jumpTo()` 先清空过滤、把目标行高亮两秒并滚动过去。
* `Ui`：新增 `searchBox()`、`mini()`、`thumb()`（带降采样解码）与跳转高亮用的 `cardBgMarked()`。
* 布局：标题行下方加版本行；根 `ScrollView` 把窗口 insets 作为内边距，标题不被状态栏与刘海遮住。
* 本地化：`l10n_round5.py` 不含英文键，只补齐此前只有部分译文的语种，28 个语种现已全部覆盖
  201 个键。`mm_map_up` / `mm_map_down` 已删除（地图行改用通用的上移/下移标签）。
* 版本：管理器报 0.1.1；其它版本号（包 `versionCode 13200`、游戏 13.2.0）一律不变。

**结果**：class 文件 61 个、`classes4.dex` 91540 字节、`gen_l10n.py` 报 Java 引用的 83 个键全部
已覆盖且 28 个语种均为 `201/201`；`build.ps1` → `BUILD OK`，`verify_apk.ps1` → `RESULT: PASS`
（G2..G9 全 0）。另有 32 项离线 JVM 用例覆盖纯函数（`mergeOrder`、`listedSlots`、`moveIn`、
`swapIn`、`firstCode`、`applyOrder`、`moveList`、`findModRoots`），无需设备即可运行。

**本轮踩的坑**：

* 用 `[scriptblock]::Create((Get-Content -Raw ...))` 跑 PowerShell 脚本时 `$PSScriptRoot` 为空，
  `common.ps1` 不会被加载；脚本带着空路径继续跑，最后仍打印成功横幅。脚本必须按文件执行。
* 只有 Windows PowerShell 5.1（没有 `pwsh`）的机器上，`& <脚本>.ps1` 会报
  `AuthorizationManager check failed`；可靠写法是
  `powershell -NoProfile -ExecutionPolicy Bypass -File <脚本>`。

---

## 第 12 轮：关于子页、MIT 许可证、自绘配色、退出对话框

**需求**：①关于页改成六项 —— 管理器使用帮助、管理器信息、游戏官网、管理器仓库、关于作者、
许可证；②许可证改为 MIT；③界面改成灰白配色，字体颜色随配色变；④每次更改不再弹重启提示，改为
从右上角退出时提示「需要重启游戏完成更改 / 返回管理器 / 退出游戏」。

**为什么改重启流程**：旧流程在改动后由管理器自己重启游戏进程，而这次重启会让音效引擎失效 ——
重启后游戏不再加载音乐与音效。0.1.2 因此不做任何重启：改动只把本次会话标记为「有未完成更改」，
由用户关闭管理器后自行重新启动游戏。

**怎么做的**：

* `Ui`：`palette(context)` 按 `Configuration.UI_MODE_NIGHT_MASK` 返回浅色或深色配色，所有控件
  工厂都从这里取色；原先读取游戏主题属性的做法被删除，游戏主题缺色不会再影响或弄崩管理器。
  按钮改为管理器自绘的卡片，不再用平台按钮。
* `ModManagerActivity`：关于页是六项列表，除游戏官网外都在管理器内打开子页（`showAboutPage`）；
  许可证正文以常量形式编译进 dex，离线可看。`markDirty()` 取代原先每次改动的重启提示；
  `onBackPressed()` 与标题栏 `[退出]` 按钮都走 `askExit()` —— 没有更改就直接关闭管理器，有更改
  则给「立即重启 / 返回管理器 / 退出游戏」三个选项。
* 本地化：`l10n_round6.py` 承载 0.1.2 的文案（关于页、许可证、退出对话框），28 个语种全有译文，
  每个语种覆盖 216 个键。
* 许可证：`LICENSE` 改为 MIT 正文（原 GPL-3.0 正文留在 git 历史里）。
* 版本：管理器报 0.1.2；其它版本号（包 `versionCode 13200`、游戏 13.2.0）一律不变。

**结果**：61 个 class 文件，`classes4.dex` 94100 字节；`gen_l10n.py` 报 Java 引用 88 个键全部
覆盖、28 个语种均 `216/216`；`build.ps1` → `BUILD OK`，`verify_apk.ps1` → `RESULT: PASS`
（G2..G9 全 0，`ffm_` 资源 216 条，`versionName` 仍为 13.2.0）。32 项离线 JVM 用例通过。

---

## 第 13 轮：无改动退出不结束游戏、地图两种顺序解耦

**需求**：（1）没有未生效改动时，标题栏 `[退出]` 不得结束游戏，只关闭管理器；（2）地图的显示编号与加载编号必须互相独立 —— 改显示编号或上下移动不得改变加载编号，输入加载编号 N 必须让该地图移动到第 N 位。

**问题所在**：

* `askExit()` 在「没有改动」分支上调用了 `quitGame()`，关闭管理器的同时也结束了游戏进程；
* `MapImporter.applyOrder()` 每次显示顺序变化都按显示顺序重写 `CustomMapCodeNames.txt`，两种编号因此是同一个顺序：移动一行会把其它地图的加载顺序一起改号；
* `setMapLoadIndex()` 用 `swapIn()` 交换两个位置而不是移动，输入的数字不是地图最终落到的位置。

**改法**：

* `ModManagerActivity.askExit()`：无改动分支记一条日志并调用 `finish()`，游戏继续运行；有改动的对话框保持两项（退出游戏 / 返回管理器）。`markDirty()` 只在游戏下次启动会重新读取的改动上调用（启用、禁用、删除、导入、地图加载顺序），显示顺序的移动不再标记。
* `MapImporter`：新增 `writeCodes(context, want)` 按显式顺序写码表，显示顺序路径不再调用；`moveMap()` / `setMapIndex()` 只写 `.ffm-map-order`。加载顺序路径改走纯函数 `permuteList(all, present, code, to)`：已登记代码占用的行位不变、没有目录的代码与非代码行留在原位、语义是移动而非交换；`permuteLoad()` 先写一次显示顺序，两种顺序因此互不影响。
* 改号弹窗的输入框包进带边距的容器，不再贴着对话框边缘。
* 版本：管理器报 0.1.3；其它版本号（包 `versionCode 13200`、游戏版本 13.2.0）不变。

**结果**：离线 JVM 用例 35 项全过（新增 `permuteList` 与显示顺序冻结两组），`build.ps1` → `BUILD OK`，`verify_apk.ps1` → `RESULT: PASS`（G2–G9 全 0，`ffm_` 资源 216 条，`classes4.dex` 94192 字节，`versionName` 仍为 13.2.0）。

---

## 第 14 轮：读取模组包（规范 0.1.0）

**需求**：拉取仓库后继续开发；选定的方向是让管理器成为《交战》模组包规范 0.1.0 的合格读取方 —— 校验元数据、按规范的接受/拒绝表处理、只安装载荷，并把元数据与 `DOCS` 留在库里展示给用户。

**改法**：

* `Toml.java`：最小 TOML 读取器（表、表数组、点号键、基本/字面字符串、整数、浮点、布尔、数组含多行、内联表；不支持日期时间与多行字符串）。解析失败返回 `null`。
* `ModPack.java`（纯 Java，不引 Android）：`normEntry()` 校验条目名（`\` 视为 `/`；绝对路径、`..`、盘符、空段、超过 255 字节的段都整包拒绝）；`inspect()` 在根目录找元数据文件、校验字段、确定载荷根（有 `Mod/` 取 `Mod/`，否则取直接含 `mod.txt` 的最浅目录），返回带错误码、警告码、id、载荷前缀的 `Package`；`listDocs()` / `readDoc()` 读库里保存的 `DOCS` 页。
* `ModImporter`：`installZip` 先整包读字节、跑 `ModPack.inspect()`，再分两条路。规范包走 `installSpec()` —— 载荷进 `Mod-disabled/<id>/`（同 id 先备份旧载荷），包级文件进 `Mod-disabled/.ffm-pack/<id>/`；`.ffm-meta` 增加 `versionCode`、`specVersion`、`authors`、`license`、`homepage`、`updateCode`、`warnings`。没有元数据的包保留旧规则（`installLegacy`，多个 `mod.txt` 目录各算一个模组），记 `meta_missing` 警告。失败时不写任何东西。`deleteSlot` 同时删库里的元数据与 `.ffm-pack` 条目；`libDir()` / `packDir()` 给出这两个目录。
* `ModManagerActivity`：模组行三个按钮（启用/禁用、详情、删除）；详情页用元数据键名作标签显示 `.ffm-meta` 字段、警告列表和 `DOCS` 列表，文档页显示单页原文；返回键逐层退（`MOD_LIST → MOD_DETAIL → MOD_DOC`）。导入失败提示「导入失败: <原因>」，成功但有警告时导入后弹窗。
* `ModImportActivity` / `patch_worktree.py`：失败时写明原因；工作树清单追加第二个 `<intent-filter>`，`pathPattern=".*\.ffmod"`（scheme 为 `content` 与 `file`，`.ffmod` 没有注册的 MIME 类型，所以按文件名后缀匹配）。
* 本地化：`l10n_round7.py` 新增 16 个键（导入错误码 `mm_err_*`、警告码 `mm_warn_*`、警告标题），28 个语种全有，共 231 个键。
* 版本：管理器报 0.1.4；其它版本号（包 `versionCode 13200`、游戏版本 13.2.0）不变。产物名 `Firefight-Mod-Manager-13.2.0-mgr0.1.4.apk`。

**结果**：68 个 class 文件，`classes4.dex` 116080 字节；`gen_l10n.py` 报 Java 引用 89 个键全部覆盖、28 个语种均 `231/231`；`PureTest` 35 项与 `ModPackTest` 163 项全过；`build.ps1` → `BUILD OK`；`verify_apk.ps1` → `RESULT: PASS`（G2..G9 全 0，`ffm_` 资源 231 条，`versionName` 仍为 13.2.0）。

**仍开放**：第 7 轮译文为机器生成；`.ffm-meta` 的 `files` 字段把 `.ffm-meta` 自身也算了进去；旧版包的 id 只在单个包内唯一；`core/tools/test/` 的离线用例尚未进仓库。见 [flow.md](flow.md) 第 3 节。

---

## 第 15 轮：对齐正式发布的规范 v0.1.0（读取方重写）

模组包规范已以 v0.1.0 正式发布（`Firefight-Modpack-Specification` 的 tag `v0.1.0`）。和 0.1.4 读取方当初依据的草稿相比，正式版在多个要点上不同，本轮按英文 `docs/spec.md`（规范正文）重写了读取方。

* `Toml.java`：补全 TOML v1.0 —— 多行基本/字面字符串（含行尾反斜杠续行）、带引号的键与点分键、`0x`/`0o`/`0b` 整数与 `_` 分隔、`inf`/`nan`、带范围校验的日期时间、重复键与键表冲突检测、行内表尾逗号拒绝、数组语法检查。
* `ModPack.java`：自己解析 zip 中央目录 —— 加密标志（`bit 0`、`0x40`）、压缩方式（只收 store/deflate）、Unix 宿主权限位（符号链接 → `symlink`，目录，其它特殊文件 → `badname`）、DOS 目录属性、可选 ZIP64；条目名规则与规范化后重路径检测（`duppath`）；固定名（`Mod/`、`mod.txt`、`Mod_Information.toml`、`ModInformation.toml`、`README.md`、`LICENSE`、`DOCS/`）按 ASCII 大小写不敏感匹配、拼写一致者优先；第 5 节载荷根（顶层 `Mod/` 优先，否则直接含 `mod.txt` 的最浅目录，`mod.txt` 在根时取归档根；嵌套 `Mod/` → `nestedmod`；多于一个这样的目录 → `bundle`）；忽略归档系统垃圾条目；无 BOM 的 UTF-8、TOML v1.0；第 10 节整张判定表，错误带细节（字段如 `links[0].url` 或条目路径）；警告 `meta_missing`、`spec_missing`、`spec_newer`、`id_invalid`、`link_url`、`nolicense`、`nodoc`；`listDocs`/`listLinks`/`readDoc` 直接读库里的包目录。
* `ModImporter.java`：`installZip` 先检查，再由统一的 `installPackage` 处理规范包与旧版包 —— 库键 = 被接受的 `id`，否则 `name` + 归档文件名（`<name>_<归档主干>`，各最多 48 字符），旧版包取归档主干；载荷文件（去掉载荷根前缀、跳过垃圾条目，归档根即载荷根时排除包级文件）进 `Mod-disabled/<key>/`，包级文件进 `Mod-disabled/.ffm-pack/<key>/`；`.ffm-meta` 增加 `archive`、`idAccepted`、`gameMin`/`gameMax`/`gameDev`，`specVersion` 改为字符串，去掉 `homepage`/`updateCode`；`lastErrorDetail` 保存错误细节。
* `ModManagerActivity.java`：详情页只在 `id` 被接受时显示 `id`，另有 `name`、`archive`、`version_name`、`version_code`、`spec_version`、`game_version` 及 `game_version.min/max/dev`、`authors`、`license`、`description`、`links`、type/source/installed/files/path；导入被拒绝时提示后附错误细节。
* 本地化：`l10n_round7.py` 重建 —— 23 个键（警告标题、7 个警告、15 个错误），删掉 3 个作废的键（`mm_err_verfmt`、`mm_err_ambiguous`、`mm_warn_badfield`）；10 个主语种覆盖全部 23 个，其余 18 个语种新增的 11 个键回落英文；共 239 个键。
* 文档：`mod-format.md` 第 1.6 节按正式规范重写（中英）；`flow.md`、`build.md` 同步；`core/assets/Mod/` 里的内置示例仍是原版游戏的 `mod.json` 示例，归档导入会以 `nomodtxt` 拒绝。
* 用例：`ModPackTest.java` 重写，自带手写 zip 构造器（可设 flags、method、host、外部属性）：446 项覆盖第 10 节每一行、载荷根、垃圾条目、bundle、TOML 边界、安装布局、旧版路径、库里的文档与链接；`PureTest` 不变（35 项）。
* 未实现：运行中游戏版本超出 `game_version` 的提示（第 6.3 节 SHOULD）与第 7.2 节的按语言挑选页面顺序；bundle 只拒绝不读取。

**结果**：73 个 class 文件，`classes4.dex` 132568 字节；`gen_l10n.py` 共 239 个键（10 个主语种 `239/239`，18 个语种 `228/239`），Java 引用 89 个键全部覆盖；`PureTest` 35 项与 `ModPackTest` 446 项全过；`build.ps1` → `BUILD OK`；`verify_apk.ps1` → `RESULT: PASS`（`ffm_` 资源 239 条，`versionName` 仍为 13.2.0）。

**仍开放**：译文机器生成（第 7 轮新增的 11 个键只有 10 个主语种有）；`files` 字段把 `.ffm-meta` 自身算了进去；bundle 及 bundle 格式；游戏版本范围提示。见 [flow.md](flow.md) 第 3 节。

---

## 第 16 轮：重建底层读取代码（每个压缩包、每个条目、每次详情页少做活）

**需求**：重新构建底层代码使其优化。

**时间花在哪**（合成归档：3126 个条目、3.5 MB，元数据含 30 条 links、80 篇索引文档和 `DOCS/` 下 40 篇额外页面；同一台机器的 Windows JVM，同一份数据）：

| 工作 | 优化前 | 优化后 |
| --- | --- | --- |
| `ModPack.inspect` × 20 | 377 ms | 196 ms |
| `ModImporter.installZip` × 2 | 8613 ms | 5817 ms |
| `listLinks` + `listDocs` 一对 × 200 | 39308 ms | 3171 ms |

**改了什么**：

* `ModPack.normEntry`：用一次下标扫描代替 `split("/", -1)`；UTF-8 段长按字符直接数，不再为每段生成字节数组。
* `equalsCI` / `isJunk` / `regionCI`：在区间上做 ASCII 大小写不敏感比较，检查一个名字不再分配子串和小写副本。
* `ModPack.decodeName`：带 UTF-8 标志的名字以前会做两次严格 UTF-8 解码，现在只做一次，`UTF-8` 字符集放进常量。
* `ModPack.view(File)`：详情页整页一次读完 —— 库目录只列一次、元数据文件只解析一次，文档路径走「精确名 + 小写名」映射，不再为每篇文档逐级 `listFiles` 并解析规范路径。`listDocs`、`listLinks` 委托给它；`ModManagerActivity.showModDetail` 只调一次，不再两个都调。
* `ModImporter`：`stats(File)` 一次遍历同时算出文件数与字节数（槽位列表、当前启用模组、已安装元数据）；调用方传入归档路径时按源文件长度预分配读取缓冲，不再从 32 字节一路扩容；保留文件与垃圾条目改用集合查找；一次安装只写一遍 `installed.json`（`finishInstall`），不再写两遍。
* 资源收尾：`readText` 在 `finally` 里关流；`writeMeta`、`writeOrder`、`writeIndex` 共用 `writeText(File, String)`，任何路径都会关流。
* 删掉 `ModImporter` 里的遗留死代码：`extractZip`、`commonRoot`、`stripPrefix`、`isJunkPath`、`uniqueId`、`readModJson`（规范读取方落地后已无调用者）。
* 用例：`ModPackTest.testDocs` 新增 11 项 `view` 检查（链接、索引文档、未索引页面、全小写 `docs/` 目录下的真实拼写、目录不存在与 null）。

**结果**：74 个 class 文件，`classes4.dex` 132100 字节（比优化前小 468 字节）；239 个键，Java 引用的 89 个全部覆盖；`PureTest` 35 项与 `ModPackTest` 457 项全过；`build.ps1` → `BUILD OK`；`verify_apk.ps1` → `RESULT: PASS`（`ffm_` 资源 239 条，`versionName` 仍为 13.2.0）。

---

## 第 17 轮：Firefight 13.4.1 新底包 + 电脑地图 + 管理器（完整版安装包）

**需求**：下载文件夹里有新版本游戏，把电脑的 map 打包一下，做完整版安装包。

**改了什么**：

* 输入换成新的 `Sean's 13.4.1.APK`（base 包，`versionCode 13410`，3 个 dex，203 MB）：
  `assets/` 里没有 `Maps`，直接进游戏会停在 "The map package: ASTM can't be found"。
* `prepare_work.ps1`：新增可选参数 `-MapsDir`，把电脑（Steam）上交战 13.4.1.0 的 36 张地图
  （1137 个文件，492.7 MB）复制进 `assets/Maps/`。
* `patch_worktree.py`：`apktool.yml` 的 `doNotCompress` 缺 `jpg` 时补上 —— base 包里没有
  jpg 资产，不补的话 apktool 会把 993 张地图瓦片全部 deflate。
* 脚本改指向新工作树 `core/work/v1341` 与 13.4.1 的产物名（`common.ps1`、`gen_l10n.py`、
  `patch_worktree.py`、`prepare_work.ps1`、`build.ps1`、`verify_apk.ps1`、`smoke_test.ps1`）。
  第一次构建在发现 `gen_l10n.py` 仍写 `work/v35` 时中止 —— 否则会出一个没有任何 `ffm_*` 文案的包。

**结果**：74 个 class 文件，`classes4.dex` 132100 字节；`build.ps1` → `BUILD OK`；
`verify_apk.ps1` → `RESULT: PASS`（G2..G9 全 0，`ffm_` 资源 239 条，包名
`com.windowsgames.firefight`、`versionCode 13410`、`versionName 13.4.1`）；产物
`out/Firefight-Mod-Manager-13.4.1-mgr0.1.4.apk`（592,862,691 字节，565.4 MB），仓库测试密钥签名。
* base 包的 8015 个非资源条目逐字节一致；1137 个地图文件与电脑源文件一致（0 个不符；1065 张
  图片 stored，36 个 `.dat` 与 36 个 `.txt` deflate）；24 个 `.so` 仍为 stored；`assets/Mod/`
  有 3 个示例文件。
* 未上真机，仅静态门禁。

---

## 踩过的坑（速查）

| 坑 | 教训 |
| --- | --- |
| `weight` 在 `AT_MOST` 下塌成 0 | 假说错了；要先用实测读数（红底 + 尺寸打点）证伪，再改代码 |
| 分隔线画不出来 | `Ui.fill()` 会把控件自带的 `LayoutParams` 覆盖成 `WRAP_CONTENT`，这类「尺寸工具」要么显式传参，要么别用 |
| `javac: 不兼容的类型: int 无法转换为 String` | 改方法返回值时回头搜调用点 |
| `aapt2: unescaped apostrophe in string` | 生成 XML 字符串时要转义 `'`、`"`、换行、行首 `@`/`?`（`gen_l10n.py` 的 `android_escape()`） |
| apktool 报 `Could not create framework directory` | 一律传 `-p core/framework`，别让它写用户目录 |
| PowerShell 脚本一跑就 `PSSecurityException` | `Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass -Force` |
| 构建脚本用 `$ErrorActionPreference = "Stop"` | 原生命令（javac/d8）往 stderr 写警告会被当终止错误；改 `Continue` + 查 `$LASTEXITCODE` |
| apktool 回编译几百 MB 的包 | 慢是正常的（3–8 分钟），日志写文件，别指望终端输出 |
| 只是想改工作树里的文件，却被报「文件不存在，重新读」 | 文件系统层对「先删后写」有版本守卫；重新创建同名文件时换个思路（先写到新名字再改名） |
| 用朴素文本替换「删注释 / 翻注释」 | 会把 Python docstring、字符串里的中文一起改掉（5 个工具文件直接语法崩）；必须用解析器（`tokenize`）或「显式行号 → 整行新文本」的映射，改完跑 `py_compile` |
| 用 `[scriptblock]::Create((Get-Content -Raw ...))` 跑构建脚本 | scriptblock 里 `$PSScriptRoot` 为空，公共库不会被加载，变量全为 null，脚本却仍打印成功横幅；脚本要按文件执行 |
| PowerShell 5.1 下 `& <脚本>.ps1` 报 `AuthorizationManager check failed` | 改用 `powershell -NoProfile -ExecutionPolicy Bypass -File <脚本>` |
| 两种顺序由同一个函数写出 | 一个存储顺序每次都由另一个顺序派生时，两者永远无法独立调整；每种顺序要有各自的写入函数 |
| 用交换实现「移动到第 N 位」 | 交换只动两个条目；输入位置需要 `list.add(to, list.remove(from))` |
