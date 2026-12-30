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

自第 11 轮起，一个压缩包也可以**同时装多个模组**：每个直接含 `mod.txt` 的目录（下钻不超过
4 层）各算一个模组，解压时丢弃 `__MACOSX/`、`.DS_Store`、`Thumbs.db`、`desktop.ini`。同一个
包里出现重复 id 时，后一个加后缀（`id_2`、`id_3`），不会覆盖前一个。没有任何 `mod.txt` 的包
按单个模组处理（与旧版一致），此时会剥掉唯一的顶层 `Mod/` 或 `mod/` 目录。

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

不需要示例就在跑 `prepare_work.ps1` 之前删掉 `core/assets/Mod/`（脚本会跳过这一步）。

### 1.6 规范模组包（格式 0.1.0）

归档根有 `Mod_Information.toml` 或 `ModInformation.toml` 的压缩包按 Firefight 模组包规范
0.1.0 读取（规范的字段定义、作者规则以其 `docs/spec.zh.md` 为准，这里只列管理器的行为）。
扩展名 `.ffmod` 与 `.zip` 一视同仁；`.ffmod` 没有注册 MIME 类型，所以「打开方式」按文件名后缀匹配。

**读取顺序**

1. 扫条目名：`\` 当 `/`；绝对路径、含 `..` 的段、盘符（形如 `C:` 的段）、单段超过 255 字节的
   条目 → 整包拒绝（`badname`）。
2. 找根目录的元数据文件：`Mod_Information.toml` 优先，其次 `ModInformation.toml`；
   都没有 → 按**旧版包**导入（见 1.4，保留多模组行为），并记 `meta_missing` 警告。
3. 校验元数据：必需 `name`（1–64 字符）、`version_name`（`X.Y.Z`，无前导零）、`version_code`
   （非负整数）、`game_version`、`authors`（至少一个字符串），可选 `spec_version`、`id`、
   `update_code`、`license`、`description`、`homepage`、`docs`；不认识的字段忽略。
4. 定载荷根：有 `Mod/` 条目取 `Mod/`（缺 `Mod/mod.txt` → `nomodtxt`）；没有 `Mod/` 时取直接
   含 `mod.txt` 的最浅目录，同深度多于一个 → `ambiguous`，找不到 → `nomodtxt`。
   任何位置出现 `Mod/Mod/` → `nestedmod`。
5. 只把载荷（去掉载荷根前缀）装进 `Mod-disabled/<id>/`；包级文件（元数据、`README.md`、
   `LICENSE`、`DOCS/**`）原样存进 `Mod-disabled/.ffm-pack/<id>/`，其它顶层条目丢弃。
   `<id>`：元数据 `id`（`[a-z0-9._-]{1,64}`）→ 归档文件名（去扩展名）→ `name`。存不下返回 `save`。
6. 规范包一个归档只装一个模组；重装同 `<id>` 先备份旧载荷再整体替换，旧文件不会残留。

**校验结论**（错误拒绝整包且库不变；警告照常导入、写入 `.ffm-meta` 的 `warnings`，导入后弹窗列出，
详情页也列出）

| 情形 | 结论 | 码 |
| --- | --- | --- |
| 不是可读的 zip | 错误 | `badzip` |
| 条目名违反规则 | 错误 | `badname` |
| 缺少 `mod.txt`（含 `Mod/mod.txt`） | 错误 | `nomodtxt` |
| 元数据无法解析、必需字段缺失或类型不符 | 错误 | `badmeta` |
| `version_name` 不是 `X.Y.Z` 或 `version_code` 为负 | 错误 | `verfmt` |
| 嵌套 `Mod/Mod/` | 错误 | `nestedmod` |
| 同深度两个目录含 `mod.txt` | 错误 | `ambiguous` |
| 包级文件存不下 | 错误 | `save` |
| 没有元数据文件 | 警告 | `meta_missing` |
| 缺 `spec_version`（按 1 处理） | 警告 | `spec_missing` |
| `spec_version` 高于管理器支持的 1 | 警告 | `spec_newer` |
| 填了 `license` 但归档没有 `LICENSE` | 警告 | `nolicense` |
| `docs` 条目指向不存在的文件（该条忽略） | 警告 | `nodoc` |
| 可选字段值不合法或类型不符（该字段忽略） | 警告 | `badfield` |

**详情页与文档**

模组卡片上的「详情」进入详情页：显示 `.ffm-meta` 里的字段（标签用元数据键名：`id`、`name`、
`version_name`、`version_code`、`spec_version`、`game_version`、`authors`、`update_code`、
`license`、`description`、`homepage`、`type`、`source`、`installed`、`files`、`path`）、警告列表与
`DOCS` 列表。`DOCS` 列表 = 元数据 `docs` 索引里文件存在的那几页（按索引顺序，显示 `title` 与
`lang`）加上 `DOCS/` 下未入索引的 `.md` 页（按路径排序，标题取文件名去扩展名）。点一页直接显示
原文（UTF-8，最多 1 MB，不渲染 Markdown）。

**旧版包的兼容**

没有元数据文件的归档仍按 1.4 的旧规则安装：每个直接含 `mod.txt` 的目录各一个模组（可多个），
或整包一个模组；条目名校验（规则 1）同样适用；`.ffm-meta` 记 `meta_missing` 警告。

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
