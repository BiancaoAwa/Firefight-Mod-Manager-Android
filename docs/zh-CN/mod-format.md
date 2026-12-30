# 模组包与自定义地图的格式

[English](../mod-format.md) | **中文**

管理器本身只是「搬运 + 登记」，真正决定格式的是游戏。下面这些事实来自管理器的实现
（`core/src/com/windowsgames/firefight/ModImporter.java`、`MapImporter.java`）以及游戏
`libmain.so` 里的字符串表。

## 0. 根目录在哪

游戏与管理器都从 Android 的「应用专属外部目录」取根：

```
/storage/emulated/0/Android/data/com.windowsgames.firefight.mod/files/     ← <base>
├── Mod/                   当前启用模组的数据（裸文件，游戏只读这里）
├── Mod-disabled/          模组库：未启用的模组、状态文件、备份、索引
├── Custom Maps/           自定义地图
└── ...                    游戏自己的存档等
```

`<base>` 由 `MyGame.rootOfStatic(Context)` 解析（`getExternalFilesDir(null)`）。
包名带 `.mod` 是因为工作树里的游戏清单就是这么写的；换了别的包，路径里的包名跟着变。
管理器的「关于管理器 → 管理器信息」里会显示当前实际路径，排查时以那里为准。

---

## 1. 模组

### 1.1 游戏认的形态

游戏认定 **`<base>/Mod/` 本身就是模组目录**：数据文件直接平铺在 `Mod/` 下
（`Mod/mod.txt`、`Mod/Data/...`），**不再套一层 `<id>/` 目录**。

* `mod.txt` 是 HTML 风格的标签文本，管理器从中读 `<name>` 作为显示名；
* 社区里也有用 `mod.json` 的包，管理器同样识别（示例模组就是这种）；
* 名字取值顺序：`mod.txt` 的 `<name>` → `mod.json` 的 `name` → 空（界面上显示 `NA`）。

`Mod/` 里可以放任意子目录和文件，管理器不解析内容，只做搬运。

### 1.2 管理器加的东西

模组的元信息和索引都放在库里（`Mod-disabled/`），`Mod/` 保持纯数据：

| 路径 | 内容 |
| --- | --- |
| `<base>/Mod-disabled/<id>/.ffm-meta` | 安装元信息（导入时间、来源、文件数；规范包另有版本名、版本号、spec_version、作者、许可、主页、警告码） |
| `<base>/Mod-disabled/.ffm-pack/<id>/` | 规范包的包级文件：`Mod_Information.toml`（或兼容拼写）、`README.md`、`LICENSE`、`DOCS/**`，原样保存；不进载荷、不随启用搬动 |
| `<base>/Mod-disabled/.ffm-enabled` | 当前启用模组的 id（刻意放在库里，不污染 `Mod/`） |
| `<base>/Mod-disabled/.ffm-order` | 库内显示顺序：一行一个 id。文件里没提到的 id 按目录序排在后面，已经不存在的 id 被忽略 |
| `<base>/Mod-disabled/.backup/<id>/<时间戳>/` | 覆盖安装前的自动备份 |
| `<base>/Mod-disabled/installed.json` | 供人查看的索引快照（派生文件，管理器不依赖它解析） |

`<id>` 是模组在库里的目录名，也是管理器里模组的标识。

### 1.3 启用 / 禁用

游戏只读 `Mod/`，所以「启用」= 把这个模组的文件从 `Mod-disabled/<id>/` 搬进 `Mod/`，
「禁用」= 搬回 `Mod-disabled/<id>/`。**同一时间只允许一个模组处于启用状态**：启用新模组时，
当前启用的那套数据会先被整套搬回它自己的库目录。界面上「当前启用」指的就是「数据现在在
`Mod/` 里」。

### 1.4 导入的三种来源

| 来源 | 说明 |
| --- | --- |
| `assets/Mod/*.zip` | 随 APK 内置的模组包，zip 里含 `mod.json` 与内容文件 |
| `assets/Mod/<id>/mod.json` | 随 APK 内置的目录形态模组 |
| 外部 `.zip` / `.ffmod` | 文件选择器选的，或从别的应用「分享 / 打开方式」送进来的（由 `ModImportActivity` 接收） |

zip 支持两种布局：**扁平包**（`mod.json` 在 zip 根）和**单顶层目录包**（如
`example-mod/mod.json`，管理器会把那层目录剥掉）。

每个外部归档都按 1.6 的规范包规则读取（载荷根是顶层 `Mod/` 目录、直接含 `mod.txt` 的最浅目录，
或 `mod.txt` 在归档根时的归档根）。同时装多个模组的归档（多于一个目录直接含 `mod.txt`）是
**bundle**，以 `bundle` 拒绝；没有任何 `mod.txt` 的归档以 `nomodtxt` 拒绝。没有元数据文件的归档
按旧版包导入（见 1.6）；0.1.4 之前那种「没有 mod.txt 就整包当单个模组」的做法已取消。

导入一律先落到 `Mod-disabled/<id>/`，用户在界面点「启用」才进 `Mod/` —— 这样新导入的
模组不会在你没看过之前就影响游戏。

### 1.5 内置示例

仓库里带了两份示例（`core/assets/Mod/`），装完就能在设备上试导入流程：

* `example-mod.zip`（537 B）：zip 内是 `mod.json`（268 B）+ `README.txt`；
* `sample-dir/mod.json`（268 B）+ `sample-dir/README.txt`（35 B）：目录形态。

两份示例的内容一致：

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

这两份是原版游戏自带的旧 `mod.json` 形态示例，不是规范 0.1.0 的模组包（没有 `mod.txt`），
管理器的归档导入会以 `nomodtxt` 拒绝它们。要试管理器的导入流程，请按 1.6 做一个合格的包。

不需要示例就在跑 `prepare_work.ps1` 之前删掉 `core/assets/Mod/`（脚本会跳过这一步）。

### 1.6 规范模组包（规范 0.1.0）

管理器按 Firefight 模组包**正式发布的 v0.1.0 规范**读取归档（以 Firefight-Modpack-Specification
的 `docs/spec.md` 为准，这里只列管理器的做法）。扩展名 `.ffmod` 与 `.zip` 一视同仁；`.ffmod`
没有注册 MIME 类型，所以「打开方式」按文件名后缀匹配。

**读取顺序（规范第 9 节）**

1. 读 zip 中央目录。不是可读的 zip → `badzip`；条目被加密或压缩方式不是 store(0)/deflate(8)
   → `badmethod`；符号链接 → `symlink`；既不是普通文件也不是目录的条目 → `badname`。
2. 条目名（第 4.2 节）：`\` 当 `/`；绝对路径、含 `..` 的段、盘符、空段、单段超过 255 字节 →
   整包拒绝（`badname`）；两个条目规范化后路径相同 → `duppath`。
3. 载荷根（第 5 节）：
   - 顶层有 `Mod/` 目录（固定名按 ASCII 大小写不敏感匹配，拼写完全一致者优先）时它就是载荷根，
     且 `Mod/mod.txt` 必须是普通文件，否则 `nomodtxt`；
   - 否则取直接含 `mod.txt` 的最浅目录；`mod.txt` 直接在归档根时，归档根就是载荷根；
   - 没有任何目录直接含 `mod.txt` → `nomodtxt`；多于一个 → `bundle`（拒绝：一个包只装一个模组，
     多模组归档属于单独的 bundle 格式）；
   - 载荷根里再出现 `Mod/` 目录 → `nestedmod`；
   - 定位载荷根时不计入归档系统元数据，也从不复制：`__MACOSX/`、文件名以 `._` 开头的文件、
     `.DS_Store`、`Thumbs.db`、`desktop.ini`；
   - 固定名以外的顶层条目一律忽略。
4. 元数据文件（第 6 节）：根目录的 `Mod_Information.toml`，没有则找 `ModInformation.toml`
   （ASCII 大小写不敏感，拼写一致者优先）。都没有 → **旧版包**，带 `meta_missing` 警告导入，
   `spec_version` 按 `"0.1.0"`。
5. 校验元数据（第 10 节）：UTF-8 无 BOM、TOML v1.0。错误在写入库之前就拒绝整包；警告照常
   导入并记入 `.ffm-meta` 的 `warnings`。

**元数据字段**

| 字段 | 要求 | 管理器做法 |
| --- | --- | --- |
| `spec_version` | `X.Y.Z` 字符串 | 缺失 → 警告 `spec_missing`，按 `0.1.0`；不是字符串或不是 `X.Y.Z` → `badver`；高于 `0.1.0` → 警告 `spec_newer`（照常导入） |
| `name` | 1–64 个字符 | 保存 |
| `version_name` | `X.Y.Z` 字符串 | 保存；不是 `X.Y.Z` → `badver` |
| `version_code` | 整数 ≥ 0 | 保存（与 `version_name` 一起记录，供以后比较版本） |
| `game_version` | 表：`target` 必需，`min`/`max`/`dev` 可选；点分整数，无前导零 | 详情页显示；缺失、格式不对或 `min` > `max` → `gamever` |
| `authors` | 非空字符串数组 | 保存，用 ", " 连接 |
| `id` | `[a-z0-9][a-z0-9._-]{0,63}` | 接受 → 作为库键；是字符串但不匹配 → 警告 `id_invalid`，忽略；不是字符串 → `badfield` |
| `license` | SPDX 字符串 | 显示；填了但根目录没有 `LICENSE` → 警告 `nolicense` |
| `description` | 单行，最多 200 字符 | 显示；超长或含换行 → `badfield` |
| `links` | 表数组：`url` 必需字符串，`title` 可选字符串 | 条目不是表、缺 `url` 或 `url` 不是字符串、`title` 不是字符串 → `linkerr`；`url` 不是绝对 `https` 地址 → 警告 `link_url`，忽略该条 |
| `docs` | 表数组：`file` 必需，`lang`/`title` 可选字符串 | `file` 缺失、不是字符串、绝对路径、含 `\` 或含 `..` 段 → `docpath`；文件不存在 → 警告 `nodoc`，忽略该条 |

必需字段缺失或类型不符、可选字段类型不符都是错误（`badfield`）；不认识的键忽略。未实现：
运行中的游戏版本超出 `game_version` 范围时的提示（规范 SHOULD，管理器不知道正在运行的游戏版本），
以及第 7.2 节的按语言挑选页面的顺序。

**校验结论**（错误拒绝整包且库不变；警告照常导入，写入 `.ffm-meta` 的 `warnings`，导入后弹窗列出，
详情页也列出）

| 情形 | 结论 | 码 |
| --- | --- | --- |
| 不是可读的 zip | 错误 | `badzip` |
| 条目被加密或压缩方式不是 store/deflate | 错误 | `badmethod` |
| 条目名违反第 4.2 节，或条目既不是普通文件也不是目录 | 错误 | `badname` |
| 条目是符号链接 | 错误 | `symlink` |
| 两个条目规范化后路径相同 | 错误 | `duppath` |
| 顶层有 `Mod/` 但 `Mod/mod.txt` 缺失或不是普通文件 | 错误 | `nomodtxt` |
| 没有任何目录直接含 `mod.txt` | 错误 | `nomodtxt` |
| 载荷根里有嵌套的 `Mod/` 目录 | 错误 | `nestedmod` |
| 多于一个目录直接含 `mod.txt`（bundle） | 错误 | `bundle` |
| 元数据不是无 BOM 的 UTF-8，或不是合法 TOML v1.0 | 错误 | `badmeta` |
| `spec_version` 或 `version_name` 不是 `X.Y.Z` | 错误 | `badver` |
| 必需字段缺失或类型不符；可选字段类型不符 | 错误 | `badfield` |
| `game_version` 缺失、格式不对或 `min` > `max` | 错误 | `gamever` |
| `links` 不是数组、条目不是表、缺 `url`、`title` 不是字符串 | 错误 | `linkerr` |
| `docs` 不是数组、条目不是表、`file` 缺失/不是字符串/绝对路径/含 `\`/含 `..` | 错误 | `docpath` |
| 包级文件存不下 | 错误 | `save` |
| 没有元数据文件 | 警告 | `meta_missing` |
| 缺 `spec_version` | 警告 | `spec_missing` |
| `spec_version` 高于 `0.1.0` | 警告 | `spec_newer` |
| `id` 是字符串但不匹配格式（忽略） | 警告 | `id_invalid` |
| 某条链接 `url` 不是绝对 `https` 地址（该条忽略） | 警告 | `link_url` |
| 填了 `license` 但归档没有 `LICENSE` | 警告 | `nolicense` |
| `docs` 指向的文件不存在（该条忽略） | 警告 | `nodoc` |

导入被拒绝时，提示里给出本地化的结论，后面附上错误细节（字段名如 `links[0].url`，或出错的条目路径）。

**身份与存储**

`<key>` 是库键：元数据 `id` 被接受时就用它；否则用 `name` 与归档文件名这一对
（`<name>_<归档文件名主干>`，每段最多 48 字符）；旧版包用归档文件名主干。载荷文件（去掉载荷根前缀）
放到 `Mod-disabled/<key>/`；包级文件（元数据文件、根目录的 `README.md`、`LICENSE`、`DOCS/` 下的
全部文件）原样放到 `Mod-disabled/.ffm-pack/<key>/`。归档里其它东西一律不复制；归档根就是载荷根时，
包级文件不会混进载荷。重装同一键先备份旧载荷，再整体替换载荷和包级文件，旧文件不会残留。

**详情页与文档**

详情页依次显示：`id`（仅在元数据 id 被接受时）、`name`、`archive`、`version_name`、
`version_code`、`spec_version`、`game_version`（以及 `game_version.min/max/dev`）、`authors`、
`license`、`description`、`links`、`type`、`source`、`installed`、`files`、`path`，然后是警告列表和
`DOCS` 列表。链接从存下来的元数据文件读取（只显示绝对 `https` 地址）。`DOCS` 列表 = 元数据
`docs` 索引里文件存在的那几页（按索引顺序，`title` 缺省取第 7.1 节的文件主干）加上 `DOCS/` 下
未入索引的 `.md` 页（按路径排序，标题取主干，语言标签取 `_<lang>` 后缀）。点一页直接显示原文
（UTF-8，最多 1 MB，不渲染 Markdown）。

**旧版包的兼容**

没有元数据文件的归档按同样的载荷根规则定位；带 `meta_missing` 警告导入，键 = 归档文件名主干，
名称 = `mod.txt` 的 `<name>`（没有则取归档文件名主干），`spec_version` 为 `"0.1.0"`，没有包级文件。
多个目录直接含 `mod.txt` → `bundle`；没有 → `nomodtxt`。

---

## 2. 自定义地图

### 2.1 游戏认的形态

* 地图目录 `<base>/Custom Maps/`，**每张地图一个以 4 字符代码命名的文件夹**：

  ```
  Custom Maps/<CODE>/<CODE>-world.dat
  Custom Maps/<CODE>/<CODE>-contours.png
  Custom Maps/<CODE>/<CODE>-tileNN.jpg
  Custom Maps/<CODE>/<CODE>-scenarios.dat      （也可能是 -scenarios.txt）
  ```

  代码必须是 4 个字符的字母或数字（`^[A-Za-z0-9]{4}$`）。

* **同目录下必须有 `CustomMapCodeNames.txt`，把这 4 字符代码登记进去**，否则游戏不认这张地图。
  管理器导入地图时会自动追加登记。

### 2.2 启用 / 禁用与顺序

代码表是开关，但顺序由管理器维护：

* 表里有这一行 → 地图启用；把这一行删掉 → 地图禁用（**地图目录不动**，随时可以再启用）；
* 码表里最多登记 **27 个**代码（`MapImporter.MAX_LOAD`），再启用一个会被拒绝并提示，
  不会继续往文件里写；
* 所有地图的**显示顺序**放在 `<base>/Custom Maps/.ffm-map-order`（一行一个代码），因此未启用
  的地图也能排序；显示顺序只是管理器自己的列表顺序，不传递给游戏；
* 码表里**已登记代码的行顺序就是游戏内的加载顺序**，界面用每行的「加载编号」表示，并单独配有
  上移 / 下移按钮。未登记（未启用）的地图没有加载编号；
* 两种顺序互不影响：改动显示顺序或显示编号只重写 `.ffm-map-order`；改动加载顺序或加载编号只
  置换 `CustomMapCodeNames.txt` 里的代码行，注释行与空行保持原有的相对位置。

### 2.3 地图包

网上下载的地图包通常就是「以 4 字符代码命名的压缩包」。管理器的做法：解压到
`Custom Maps/<CODE>/`，再把 `<CODE>` 登记进 `CustomMapCodeNames.txt`。

地图在界面上的名字读 `<CODE>-scenarios.txt`（或 `.dat`）里 `<map>` 下的第一个 `<name>`；
读不到就显示那 4 位代码。文件大小 = 该地图目录内所有文件之和。

行首缩略图取 `<CODE>-map.jpg`；没有这个文件时退回到该地图目录里名字含 "map" 的其它
`.jpg` / `.jpeg` / `.png`（优先以代码开头者），再退到任意图片，都没有就画一个空框。

模组或地图改过之后，管理器会提示「需要重启」：改动要重启游戏才会生效。
