# 代码结构

[English](../architecture.md) | **中文**

管理器是纯 Java（无第三方依赖，`--release 8` 编译），编译成 `classes4.dex` 追加进游戏 APK。
所有类都在 `core/src/com/windowsgames/firefight/`：

| 类 | 行数级 | 职责 |
| --- | --- | --- |
| `ModGateActivity` | ~190 | **启动闸门**（`MAIN`/`LAUNCHER`，普通 `Activity`，不碰 SDL）：`onCreate` 只做普通 Activity 初始化与日志，**不加载任何 `.so`**；`Takeover.onBoot()` 判定先进管理器还是直进游戏。全项目唯一的拉起游戏入口 `startGame(Activity, String)`（按类名显式启动游戏原生的 `MyGame`），另装全局未捕获异常钩子 |
| `MyGame`（游戏原版） | ~25 | 游戏自带的 `SDLActivity` 子类。补丁不再替换也不再删除它的 smali（`patch_worktree.py` 缺了就备份还原），只把它在清单里降为 `exported="false"`。只有闸门放行或管理器点「开始游戏」后才启动它，这时 `SDLActivity.onCreate` 才加载 `SDL2*` 与 `libmain.so`，`libmain.so` 读到的 `Mod/` 已是最终内容 |
| `Sandbox` | ~40 | 沙盒根目录唯一入口 `rootOf(Context)`（以前挂在注入的 `MyGame` 上，现独立成类） |
| `Takeover` | ~250 | 启动接管的标记文件与判定表（纯 Java）：`.ffm-takeover`、`.ffm-skip-takeover`（0.2 遗留的一次性标记，仍消费）、`.ffm-manager-fg`、`.ffm-takeover-fails`、`.ffm-crash`，所有方法都不抛异常 |
| `ModManagerActivity` | ~2300 | 0.2.0 的 Material 风格主界面：灰橄榄 `#858177` `Toolbar`（返回箭头、标题、语言、溢出菜单：开始游戏 / 关于）+ `TabBar`（Mods / Maps / About）+ `ScrollView` 内容 + 右下 `FAB`（按当前页签选模组包或地图包）+ 底部 Snackbar host。页面状态 `page`：模组列表 / 地图列表 / 关于 / 模组详情 / 文档 / 管理器信息 / 帮助 / 作者 / 许可证。模组行：拖拽手柄、`#n`、40dp 圆徽、名字、状态·版本·大小·key、前置 chips、开关、`⋮` 菜单（详情 / 上移 / 下移 / 删除）；地图行：拖拽手柄、`#n`、缩略图、名字、代码·大小·状态·加载编号、开关、`⋮` 菜单。启用 / 禁用 / 重排 / 删除带「撤销」Snackbar，依赖冲突走对话框 |
| `ModImportActivity` | ~530 | 对话框式 Activity，接收 `VIEW`/`SEND` 的 `application/zip`、`.ffmod` 与 `.ffmods`（content/file）。收集 `getData`、`ClipData`、`EXTRA_STREAM`（去重，最多 32 个），用 `ModImporter.importArchive` 导入后弹出本地化结果对话框（升级提示、警告、bundle 逐成员报告、错误码 + 细节）；文件名优先查 `OpenableColumns.DISPLAY_NAME` |
| `ModImporter` | ~2050 | 模组库与导入的全部逻辑。**列表模型**：`Mod-disabled/<key>/` 存每个已安装模组的完整载荷 + `.ffm-meta`；`Mod/` 是按列表顺序重建的**派生叠加层**（靠后的模组覆盖靠前的同名文件，先写 `Mod.tmp_<ts>` 再换名）；`.ffm-order` 列表顺序、`.ffm-enabled` 启用键。导入：`importArchive/importFile` → `installArchive(ArchiveSource, libRoot, name)` 返回 `ImportOutcome`（single / bundle / fail，bundle 带逐成员 `MemberReport`），单包 `installPackage()` 按规范取库键、`extractSpec()` 分流载荷与包级文件（`Mod-disabled/.ffm-pack/<key>/`），bundle 级 `README.md`/`LICENSE` 另存 `.ffm-pack/.bundle/<base>_<hash8>/`。另有 `listSlots/enabledIds/orderIds/moveSlotTo/enable/disable/disableWithDependents/restoreState/deleteSlot/deleteSlots/libDir/packDir`、0.1.4 单启用库的迁移、备份与 `.ffm-meta` 读写 |
| `ModPack` | ~1300 | 模组包规范 0.2.0 的读取方（纯 Java）：`normEntry()`、`classify()`（顶层布局：单包 / 旧版包 / bundle / 拒绝，见规范第 10.2 节）、`inspect()` 与 `inspectPackage()`（元数据、`requires`、links、docs、警告）、`collectKeep()`、`listLinks/listDocs/readDoc` |
| `ArchiveSource` | ~560 | 压缩包读取后端：`of(byte[])` / `of(File)`，自解析中央目录（含 Zip64），`listing()` 做条目名 / 加密 / 压缩方法 / 符号链接 / 重复路径 / 限额校验，`open(Entry)` 流式读取，`read(Entry, cap)`，`sha256Hex()`；常量 `MAX_ENTRIES=4096`、`MAX_MEMBERS=32`、`MAX_ENTRY_BYTES=256 MiB`、`MAX_TOTAL_BYTES=512 MiB`、`MAX_TOTAL_RATIO=100`、`MAX_META_BYTES=512 KiB` |
| `BundleReader` | ~120 | 把一个多成员压缩包逐个成员交给 `ModPack.inspectPackage()`，成员间重复 `id` 给后出现的成员追加 `dup_id`，>32 成员报 `toomany` |
| `ModDeps` | ~260 | 前置依赖纯函数：`resolve`（先精确键再按被接受 id）、`resolveEnable`（DFS 闭包，给出前置启用顺序与环）、`normalize`（把已启用模组的前置挪到紧上方）、`dependentsOf` |
| `Toml` | ~400 | 读元数据用的最小 TOML 解析器（表、表数组 `[[docs]]`、点号键、基本/字面字符串、整数、浮点、布尔、数组、内联表），解析失败返回 `null` |
| `MapImporter` | ~700 | 自定义地图：解压到 `Custom Maps/<CODE>/`、`CustomMapCodeNames.txt` 登记开关（最多 `MAX_LOAD = 27`）、`-scenarios` 里的 `<name>`、`mapImage()` 缩略图。**0.2.0 只有一份顺序**：`Custom Maps/.ffm-map-order` 是列表顺序，每次改动把已启用地图按列表顺序投影进码表（`writeProjection`），`setEnabled/moveMapTo/remove/importZip` 同步维护 |
| `Theme` | ~150 | 0.2.0 配色 token（浅 / 深两套，按 `uiMode` 夜间选择）：`toolbar/primary/primaryDark/accent/background/card/textPrimary/textSecondary/divider/snackbar/snackbarAction/ripple/iconBg/iconFg/fab/chips…`；主色为 `#858177` 灰橄榄（`primaryDark/accent #625E54`，暗色 toolbar `#514E46`、accent `#B5B1A4`） |
| `MdIcons` | ~350 | 28 个代码自绘的 Material 图标（`IconDrawable`，24×24 viewport，描边 2）：菜单/返回/加/搜索/关闭/更多/上/下/删除/对勾/警告/错误/信息/箭头/地球/扩展/地图/文档/文件夹/帮助/人/代码/复制/链接/拖拽/语言 |
| `Ui` | ~600 | Material 控件工厂与尺寸工具：`dp/theme/rounded/oval/ripple/card/panel/text/title/strong/body/subtitle/small/sectionHeader/flatButton/toolbar/iconButton/barIcon/fab/badge/chip/switchFor/divider/spacer/SearchBar/thumb/cardLp/fill/weight/pad` 等；配色一律取自 `Theme` |
| `L10n` | ~210 | 语言解析：把系统 locale 映射到 28 个语种之一，`t()` 从生成的 `ffm_strings.xml` 取值，取不到回落英文/键名 |
| `LogStore` | ~220 | 诊断日志：写事件到 `<Download>/Firefight-Mod-Manager/<包名>/`，保留最近 `MAX_FILES = 10` 份；「关于 → 管理器信息 → 复制诊断信息」就是复制它的内容 |
| `Perms` | ~55 | 权限辅助：判断/引导 `MANAGE_EXTERNAL_STORAGE` |

不需要编译期桩：管理器源码不再引用 `SDLActivity`，游戏入口 `com.windowsgames.firefight.MyGame`
只在运行时按类名解析（`Intent.setClassName`）并由游戏 dex 提供。

仓库结构、构建产物与待完成功能的流程图见 [flow.md](flow.md)。

---

## 1. 界面是怎么搭的

`ModManagerActivity.buildRoot()` 返回一个 `FrameLayout`：

```
FrameLayout
├── 竖向 LinearLayout
│   ├── Toolbar（56dp）：返回箭头（仅子页）· 标题（weight=1）· 语言按钮 · 溢出菜单 ⋮
│   ├── TabBar（48dp）：Mods / Maps / About，选中项 `primaryDark` 文字 + 底部 2dp `primaryDark` 指示条
│   └── ScrollView（weight=1，底部 padding 88dp 给 FAB 让位）
│       └── listBox（竖直 LinearLayout，按 page 重建）
├── FAB（56dp，右 16dp 下 16dp，青色 009688）：Mods 页 → 选模组包，Maps 页 → 选地图包
└── snackHost（底边距 88dp，左右 16dp）：Snackbar（深色圆角，可带「UNDO」）
```

子页（详情 / 文档 / 信息 / 帮助 / 作者 / 许可证）隐藏 TabBar 与 FAB、显示返回箭头；
系统返回键与工具栏返回箭头都走 `goBack()`。`onCreate` 重建界面的任何异常都只记日志并 `finish()`。

**模组行**：`[拖拽手柄] [#n] [40dp 圆徽 + 扩展图标] [标题 / 副标题 / 前置 chips] [开关] [⋮]`。
副标题为 `状态 · 版本 · 大小 · key`；前置 chips 按 token 解析状态着色（已启用 / 已安装 / 缺失）。
拖拽手柄长按后上下拖动（`translationY` + 行高 + 6dp 步进）改变列表顺序，松手落位；搜索框有内容时
禁用拖拽。`⋮` 菜单：详情 / 上移 / 下移 / 删除。

**地图行**：`[拖拽手柄] [#n] [56dp 缩略图] [标题 / 副标题 / 加载编号] [开关] [⋮]`，
副标题 `代码 · 大小 · 状态 · load no`；`⋮` 菜单：详情 / 复制路径 / 上移 / 下移 / 删除。

**操作语义（0.2.0）**

* 列表顺序 = 最终加载顺序。改顺序（拖拽 / 上移 / 下移）调用 `ModImporter.moveSlotTo()` 或
  `MapImporter.moveMapTo()`；模组重排会先 `ModDeps.normalize()`（把已启用模组的前置挪到其紧上方，
  有调整时 Snackbar 说明并给「撤销」），然后重建 `Mod/` 叠加层。
* 打开模组开关走 `ModImporter.enable(key)`，返回 `ModDeps.Enable`：
  * `OK` 且有连带启用 → Snackbar「Enabled X and prerequisites: …」+ Undo（`restoreState`）；
  * `OK` 无连带 → Snackbar「X enabled」；
  * `MISSING` → 对话框列出缺少的 token；
  * `CYCLE` → 对话框列出循环链。
* 关闭开关先查 `ModImporter.dependents(key)`：没有依赖者直接 `disable()`；有则对话框问是否
  连带禁用（`disableWithDependents`），Snackbar 报告禁用了几个。
* 删除模组若仍启用且有依赖者 → 对话框问是否连同依赖它的模组一起删（`deleteSlots`）；
  否则确认后 `deleteSlot`。
* 地图开关：`MapImporter.setEnabled(code, on)`（启用超 27 张返回 false → 提示上限）；
  已启用地图改顺序时 `moveMapTo` 重新投影码表。
* 导入：`onActivityResult` 在工作线程里调 `ModImporter.importArchive()` / `MapImporter.importZip()`。
  单包成功有警告时弹警告列表，否则 Snackbar；失败弹错误对话框（`mm_err_<code>` + 细节）。
  bundle 逐成员报告（`mm_report_title`，每个成员一行 + 警告/拒绝明细）。导入后 `markDirty()`。

**模组详情页**：头部卡（名字、状态、大小）、前置 chips、`.ffm-meta` 字段（`ModPack.view(pack)`
取 links/docs）、警告列表、`DOCS` 行（点进文档页 `ModPack.readDoc(pack, rel)`）。
库目录由 `ModImporter.libDir(c, slot)` 给出（`Mod-disabled/<key>/`），包级文件在
`Mod-disabled/.ffm-pack/<key>/`。

**关于页**：Help / 管理器信息（kv + 复制诊断 + 权限按钮 + 诊断文本）/ Site / Repo / Author /
License 六行；除站点与仓库跳浏览器外均在管理器内开子页。许可证正文编译进 dex。

**Snackbar**：`snack(msg, actionLabel, action, ms)` 深色圆角条 + 右上「UNDO」文字按钮，
`alpha + translationY` 进场，`snackSeq` 令牌防串，`snackHost` 位于 FAB 上方（底边距 88dp），
所以撤销按钮不会被 FAB 遮住。

**启动闸门（`.so` 之前）**：桌面图标启动的是 `ModGateActivity`（普通 Activity）。
`Takeover.onBoot()` 判定后：正常 `startActivity(ModManagerActivity)` 并结束自己，此时进程里
**没有任何 SDL 库被加载**；管理器建完界面立即 `Takeover.managerReady()`，并在
`onResume`/`onPause` 写/清前台标记。上次接管未就绪就中断、或上次会话死在管理器里 → 本次
`startGame()` 直进游戏（安全启动）并累加失败计数；拉起失败只记日志并继续游戏。

**开始游戏**：改动只 `markDirty()`。溢出菜单「开始游戏」（或列表页按返回键）不再有确认框：
直接 `ModGateActivity.startGame()` 启动游戏原生的 `MyGame`，`SDLActivity.onCreate` 这时才
加载 `SDL2*` 与 `libmain.so` —— 进程里第一次也是唯一一次 SDL 初始化，`libmain.so` 读到的
`Mod/` 已是改完后的最终叠加层。不杀进程、不写重启标记、不重建 `SDLActivity`。
进程里已经跑过一次游戏时再出现新的闸门实例，会跳过接管、直进游戏（管理器不可达，避免同一
进程二次初始化 SDL2）。

## 2. 界面上的几个固定规格

| 常量 | 值 | 含义 |
| --- | --- | --- |
| `MAX_LOAD`（`MapImporter`） | 27 | `CustomMapCodeNames.txt` 最多列出 27 张地图 |
| `MAX_ENTRIES / MAX_MEMBERS`（`ArchiveSource`） | 4096 / 32 | 压缩包条目数 / bundle 成员数上限 |
| `MAX_ENTRY_BYTES / MAX_TOTAL_BYTES / MAX_TOTAL_RATIO` | 256 MiB / 512 MiB / 100 | 归档解压限额 |
| `SUPPORTED_SPEC`（`ModPack`） | `0.2.0` | 读取方支持的规范版本 |
| `TAB_MODS / TAB_MAPS / TAB_ABOUT` | 0 / 1 / 2 | 三个页签 |
| `PAGE_MODS … PAGE_LICENSE` | 0..8 | 当前页面状态（列表 / 子页） |
| `REQ_PICK_MOD / REQ_PICK_MAP` | 0x61 / 0x62 | 文件选择器请求码 |

两个列表都不分页、不设上限：每个已安装模组、每个地图目录都是一行，同属一条滚动列表。
搜索框按名称 / 代码 / 编号 / key 过滤（忽略大小写）。

## 3. 多语言

* 文案键统一前缀 `ffm_`，管理器界面用 `ffm_mm_*`。
* `core/tools/l10n_data.py` / `l10n_extra.py` / `l10n_round3.py` … `l10n_round10.py` 十份数据表是
  **唯一**文案源；`core/tools/gen_l10n.py` 构建时合并并写出
  `core/work/v1341/res/values*/ffm_strings.xml`（默认英文 + 28 个语种）。当前共 304 个键。
  `l10n_round9.py` 是 0.2.0 的 43 个键（顺序 / 叠加 / 前置帮助、`mm_err_toomany/toobig/conflict`、
  `mm_warn_dup_id/badreq`、导入报告、依赖对话框、撤销等），16 个语种译文完整；`l10n_round10.py` 是 0.2.0 的 21 个键（升级提示、批量报告、叠加层报告、游戏版本提示、导入对话框，以及地图详情的 6 个标签 `map_code/map_dir/map_files/map_state/map_codesfile/map_state_missing`），zh-rCN / zh-rTW / ja / ko / ru 完整，其余回退英文。
* `gen_l10n.py` 会扫 `core/src/**/*.java` 里所有 `t("key")` / `t(c, "key")` / `tf("key", …)`，校验每个键都有定义、
  每个语种没有多余键；逐语种对比 `%` 占位符（位置与转换符、禁止位置索引与自动混用、位置 1..n 连续、无孤立 `%`）；
  要求 `ModPack` 的每个 `ERR_*` / `WARN_*` 都有对应的 `mm_err_*` / `mm_warn_*` 键；拒绝文案表里的控制字符与双向控制字符；
  带占位符却没有走 `tf()` 的键直接让构建失败。
* aapt2 会裁掉未加引号 `<string>` 的首尾空格并把连续空格压成一个，所以 `android_escape()` 把首尾空格与
  长度大于 1 的空格串逐位写成 `\u0020`（tab、CR、控制字符也转义）。`id` / `he` 文案同时写两份：
  `values-id`/`values-in` 与 `values-he`/`values-iw`，因为 Java 的 `Locale` 会把它们映射成旧代码 `in` 和 `iw`。
* 界面语言由 `L10n` 决定，与系统语言解耦；切换语言后 `rebuildUi()` 重建根视图并停在原页签。

## 4. 日志与诊断

`LogStore.event(context, "...")` 追加一行到
`<Download>/Firefight-Mod-Manager/<包名>/`（保留最近 10 份）。管理器里能直接看/复制：

* 模组页底部「打开模组文件夹」、地图页底部「打开地图文件夹」；
* 「关于 → 管理器信息」显示版本 / 构建 / 包名 / 目录 / 语言，并提供「复制诊断信息」「权限」按钮。

启动接管全流程都写 `LogStore` 与 logcat（标签 `FFM`）：`ModGateActivity.onCreate` 的
判定（`boot decision`）、拉起管理器的耗时/失败（此时还没有加载 `.so`）、管理器就绪耗时、
`onResume`/`onPause`、`game launch sent (…)`、重建界面失败（失败时直接拉起游戏）等。
`ModGateActivity` 还装了 `Thread.setDefaultUncaughtExceptionHandler`：
未捕获异常先写摘要与栈顶进当前日志、留一份 `.ffm-crash`，再交还系统处理器。

出问题时先看这里，再看 `adb logcat`。
