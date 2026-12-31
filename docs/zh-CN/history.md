# 开发过程记录

[English](../history.md) | **中文**

这是一份「为什么代码长成现在这样」的记录。按轮次倒着看也成立：每一节都写了当时
**遇到的问题 → 怎么定位 → 怎么改**。

> 注：版本号已退回 `0.2.0`（未正式发行前不升版）。第 21、22 轮标题里的 0.2.1 / 0.2.2 只是当时的
> 内部迭代标记，所有改动都并入 0.2.0，代码、日志与产物统一为 `0.2.0` / `ffm-0.2.0` /
> `Firefight-Mod-Manager-13.4.1-mgr0.2.0.apk`。

---

## 第 29 轮：继续代码审查——地图代码检测、overlay 路径冲突、目录交换、日志落盘与拖拽取消

**问题**：用户说「继续」。这一轮复审 `LogStore`、`L10n`、`Ui`、`Sandbox`、`Perms`、`ModManagerActivity` 与 `ModImporter` 的槽位/overlay/导入代码，挖到这些真问题：

* **`MapImporter.detectCode` 的 `looksLikeMap` 判断是死代码**：末尾写成 `if (fromZip != null && looksLikeMap(dir)) return fromZip; return fromZip;`，结果任意名字是四字母数字的 zip（例如 `ABCD.zip` 里只有 `notes.txt`）都会被当成地图 `ABCD` 导入；而 `looksLikeMap` 遇到任意文件夹就直接返回 `true`，让「内容像地图」的约束形同虚设。
* **地图删除失败仍改写投影**：`MapImporter.remove` 删目录失败时只把 `ok` 置 false，仍然继续从 `.ffm-map-order` 和 `CustomMapCodeNames.txt` 移除代码，磁盘上还留着地图目录却变成未启用状态。
* **两个模组路径类型冲突会让 overlay 构建失败**：`copyPayload` 遇到前一个模组是目录 `a/`、后一个模组是文件 `a`（或反过来）时，`mkdirs` / `FileOutputStream` 直接抛异常，`rebuildOverlayLocked` 放弃整次构建，界面却显示模组已启用。
* **重装同一签名模组时 overlay 可能不重建**：签名只看 key、文件数、字节数和 `.ffm-meta` 的 mtime/长度，同一毫秒内覆盖安装同样大小的包会命中旧签名；另外 `Mod/` 被外部清空后，只要签名行还在也会被当成最新 overlay。
* **状态文件中的库键没有校验，迁移可能覆盖已有载荷**：`enabledIds` / `readOrder` 原样接受任意行；`migrateLocked` 在 `enabled` 为空时用 `"Mod"` 作目标，如果 `Mod-disabled/Mod` 已有数据，`moveData` 会先删掉它；`orderIds` 也未加锁、未迁移。
* **`moveDir` 先删旧目录再放新目录**：更新模组时旧载荷/旧包目录在新内容复制或改名成功前已被 `deleteTree(dst)` 删除，失败会丢旧版本。
* **日志落盘与清理不一致**：`prune` 在 `publicDir` 存在时从不清理 fallback 目录；MediaStore `insert` 成功但 `openOutputStream` 返回 null/写失败会留下空行；fallback 文件写成功后没记成当前 sink，之后每条事件都重写整个 buffer 并重试 MediaStore；日志目录存在但不检查可写。
* **平台细节**：`Sandbox.rootOf` 只检查目录存在/可创建，不可写的硬编码 `/storage/emulated/0/...` 路径会挡住真正的 fallback；`Perms.request` 在缺少 `MANAGE_APP_ALL_FILES_ACCESS_PERMISSION` action 的 OEM 上静默失败；`L10n.applyOverride` 用 Activity 创建并静态保存配置 Context。
* **拖拽取消仍会提交重排**：列表拖拽把 `ACTION_CANCEL` 当成 `ACTION_UP` 调用 `endDrag`；`keyDisplay` 用 overlay 报告里的 key 直接拼路径。

**改法**：

* `MapImporter`：`detectCode` 只在 `fromZip != null && looksLikeMap(dir, 3)` 时采用文件名回退，否则返回 null；`looksLikeMap` 改为递归检查可见子目录并跳过隐藏/`__MACOSX`；`remove` 在目录删除失败时直接记日志返回 `fail`，不改投影文件。
* `ModImporter`：`copyPayload` 在目录/文件类型冲突时先删掉另一类型的旧目标，清理 `owners` 中失效的子路径并记录覆盖关系；`rebuildOverlayLocked(c, force)` 增加 `force` 和 `hasData(mod)` 检查，安装与删除走强制重建；`enabledIds` / `readOrder` 过滤 `isSafeKey`，`migrateLocked` 校验 id 并拒绝覆盖已有载荷，`orderIds` 加锁并调用迁移；`moveDir` 改为先把旧目标改名到隐藏备份，放置失败时 `restoreMoved` 还原。
* `LogStore`：`prune` 拆出 `pruneDir` 并同时清理公开目录与 fallback 目录；MediaStore 写入失败时 `delete(u, null, null)`；fallback 写成功后把 `file` 指向该文件以走增量追加；`publicDir` / `fallbackDir` 用 `usableDir` 检查 `canWrite()`。
* `Sandbox` / `Perms` / `L10n`：`usable` 检查候选目录可写；API 30+ 启动失败时回退到 `Settings.ACTION_APPLICATION_DETAILS_SETTINGS`；`applyOverride` 改用 `getApplicationContext()` 创建配置 Context。
* `ModManagerActivity`：拖拽 `ACTION_CANCEL` 调用新的 `abortDrag()` 并恢复行视图（位移、透明度、elevation）；`cancelDrag` 同样恢复；`keyDisplay` 仅在 `isSafeKey(key)` 时读取元数据。
* 测试：`PureTest` 新增 `testReviewRound3` 10 条（`detectCode` 拒绝纯目录/非地图回退、接受图片/嵌套/world.dat、overlay 文件与目录互相替换）→ 245；`ModPackTest` 562、`TakeoverTest` 53 不变。

**结果**：`test/run.ps1` 全过（`PureTest` 245、`ModPackTest` 562、`TakeoverTest` 53）；`build.ps1` → BUILD OK（`classes4.dex` 217844 字节，APK 593,030,627 字节 / 565.6 MB，SHA-256 `3A62BC6FE582CB8BB61105B009A90435D5083FA52DB6975629FD4E864F35468E`）；`verify_apk.ps1` → RESULT: PASS（G2..G9 全 0，304 条 ffm_ 资源）。版本仍为 `0.2.0`，未提交。

---

## 第 28 轮：继续代码审查——声明大小强制、库键校验、地图事务替换、TOML 深度、混合 CDATA

**问题**：用户再次说「继续代码审查」。这轮继续扫 `ArchiveSource`、`ModImporter`、`MapImporter`、`ModPack`、`Toml` 和 `tagGet`，挖到这些真问题：

* **中央目录声明大小只是个数字，没有参与读取**：`ArchiveSource.open` 直接把 `ZipInputStream` / `ZipFile` / `openRaw` 的流交给调用方，`validate` 只按中央目录的 `usize` 计算上限和压缩比，所以一个把 `usize` 改小的 zip（或解压后远超声明大小的 deflate 包）在 `extractSpec` 里仍会被完整写出，既绕过 512 MB 总量限制又让校验形同虚设。
* **`deleteSlots` / `packDir` / `libDir` 用 key 直接拼路径**：公共 API 传入 `../Mod` 或内部目录名时，`new File(lib, id)` 可以删到库外（例如地图/Mod overlay）；重复 key 还会让第二次删除失败把整体结果判成 `false`；删除模组后 `.backup/<key>` 也一直残留。
* **地图导入替换先删旧的，失败就没了**：`MapImporter.importZip` 对已存在目录先改名到 `.old/`，改名失败就 `deleteTree(dst)`；新内容复制失败时旧地图已经不在原路径，且每次成功替换都留下一个 `.old/` 备份目录；另外目标文件夹只按大写路径判断存在，磁盘上是小写 `abcd` 时会并排生成 `ABCD` 两个目录。
* **TOML 嵌套数组 / 内联表没有深度限制**：`Toml.value/array/inlineTable` 纯递归，构造一个几万层 `[[[[...` 或 `{a={a=...` 的 `Mod_Information.toml` 会抛 `StackOverflowError`（`parse` 只捕 `RuntimeException`），直接让导入崩掉而不是返回 `badmeta`。
* **`tagGet` 只在值以 CDATA 开头时才特判**：`<name><![CDATA[A <b>]]> tail</name>` 会走通用分支，`replaceAll("<[^>]*>"," ")` 把 CDATA 里的 `<b>` 也当标签剥掉、丢掉 `tail`；CDATA 里的 `&amp;` 反而会被 `xmlDecode` 误解码。
* **文本读取和旧 `installZip` 仍然无上限**：`readText` 把整个 `mod.txt` / `mod.json` / `.ffm-meta` 读进内存，旧包塞一个 200 MB 的 `mod.txt` 就能在列表/导入时 OOM；`installZip(InputStream)` 直接 `copy(in,bos)` 到内存，没走第 27 轮给 `importArchive` 加的 1 GiB 限制。
* **写入 `.ffm-meta` 的字段没有清洗**：`installPackage` 的 `name` 兜底 `pk.name`、`authors`、`license`、`description`、`bundleMember` 直接把 TOML 原值写进元数据文件，bidi / 控制字符虽然读取时会清洗，但磁盘上的元数据本身仍带伪造字符；临时目录名用毫秒，同一毫秒内并发/连续安装可能撞名。
* **文档校验把垃圾条目也算成可用文件**：`ModPack.validate` 收集 `files` 时只排除目录、不排除 `junk`（`.DS_Store` 等），`[[docs]]` 指向垃圾文件时校验通过，但 `extractSpec` 跳过垃圾不落盘，最终详情的文档页凭空消失。

**改法**：

* `ArchiveSource`：新增 `CappedEntryInputStream` 包住所有打开路径（内存 `ZipInputStream`、`ZipFile`、`openRaw`），按中央目录 `e.size` 计数；读到声明大小后若底层还有字节就抛 `IOException("entry exceeds declared size")`，`read()` 返回 null，`extractSpec` 复制失败让安装返回 `fail:save` 并清理临时目录。
* `ModImporter`：新增 `isSafeKey`（拒绝空、点开头、`/`、`\`、C0/DEL 控制符）；`deleteSlots` 对非法 key 记日志并令结果失败、跳过重复 key、同时清理 `backupRoot(lib,id)`；`packDir` / `libDir` 加同一校验。`readText` 改为最多读取 `MAX_TEXT_BYTES = 1 MiB`；`installZip(InputStream)` 改用 `copyCapped(..., MAX_ARCHIVE_BYTES)` 并在 `TooBigException` 时返回 `fail:toobig`；`installPackage` 的临时目录名改用 `nanoTime`，写入前对 `name`、`authors`、`license`、`description`、`bundleMember` 做 `cleanDisplay`。
* `MapImporter`：新增 `replaceMapFolder(root, code, content)`——用 `findMapDir` 找大小写不敏感的已有目录，成功时先改名进 `.old/`，放置失败删除半成品并把旧目录改回原路径，成功后才删 `.old/<...>` 并清理空的 `.old`；`importZip` 改走该函数，临时目录名加 `nanoTime` 后缀。
* `Toml`：新增 `MAX_DEPTH = 64`，`value(depth)` / `array(depth)` / `inlineTable(depth)` 超限抛 `IllegalArgumentException`，`parse` 额外捕获 `StackOverflowError` 返回 null。
* `ModImporter.tagGet`：新增 `tagValue(src, from, close)` 扫描元素体——注释丢弃、CDATA 原样追加（不解码实体、不剥标签）、CDATA 外文本做 `xmlDecode`、嵌套标签替换为空格、文本里的普通 `<` 保留；替换原来的 CDATA 早退和正则剥离。
* `ModPack.validate`：文档可用文件集合过滤 `!e.junk`，指向垃圾文件的 `[[docs]]` 记录 `nodoc` 警告并不加入 `p.docs`。
* 测试：`PureTest` 新增 22 条（混合 CDATA/实体/尾部文本、`isSafeKey` 各类拒绝、1.5 MB `mod.txt` 读名、地图替换大小写与 `.old` 清理）→ 235；`ModPackTest` 新增 19 条（TOML 深层数组/内联表拒绝与 20 层通过、垃圾文档 `nodoc`、篡改中央 `usize` 的流读取与安装拒绝、`installPackage` 落盘元数据清洗）→ 562；`TakeoverTest` 保持 53。

**结果**：`test/run.ps1` 全过（`PureTest` 235、`ModPackTest` 562、`TakeoverTest` 53）；`build.ps1` → BUILD OK（`classes4.dex` 216072 字节，APK 593,030,627 字节 / 565.6 MB，SHA-256 `4BA55F0866C49A0A739A41F34248CB855D57F98FE44E81B824C8584ED0F1B7FA`）；`verify_apk.ps1` → RESULT: PASS（G2..G9 全 0，304 条 ffm_ 资源）。版本仍为 `0.2.0`，未提交。

---

## 第 27 轮：通用代码审查——zip 限制与旧编码条目名、元数据伪造、地图删除路径、启动单次闸门

**问题**：用户说「继续代码审查」。这轮不再只看文本显示，而是把 `MapImporter`、`ArchiveSource`、`ModImporter`、`Takeover`、`ModGateActivity`、`ModImportActivity` 和 `ModManagerActivity` 的边界再扫一遍，挖到这些真问题：

* **地图 zip 没有解压上限，过滤规则也不对**：`MapImporter.extractZip` 用 `startsWith("/") || contains("..")` 粗筛，会把无害的 `map..v1` 丢掉、却没按规范检查盘符/空段；更重要的是完全没有条目数和解压体积上限（可做 zip bomb 撑爆存储），且读取中途抛异常时 `ZipInputStream` / `FileOutputStream` 不会在 `finally` 关闭。
* **旧编码 zip 条目名列得出来却打不开**：`ArchiveSource` 校验时对非 UTF-8 名字按 IBM437 回退解码，但真正 `open()` 时用 `ZipFile(File)` / `ZipInputStream` 按 UTF-8 查找，GBK 名字（Windows 压缩的旧中文包）永远返回 null，导致载荷解包失败。
* **地图删除可被路径穿越，且大小写不同的文件夹删不掉**：`MapImporter.remove` 直接 `new File(root, code)`，外部或异常 code 传 `../x` 会越界；手拷进去的小写文件夹 `abcd` 在列表里代码变成 `ABCD`，删除时按大写路径找不到，文件夹留在磁盘上。
* **手改 `.ffm-meta` 可冒充别的库键并原样注入显示字段**：`readMeta` 无条件采用文件里的 `id` 和 `idAccepted`；`version` / `gameVersion` / `gameMin/Max` / `archive` / `warnings` / `source` / `time` / `bundle` / `requires` 都不经 `cleanDisplay`，`metaName` 和 `ModEntry.label()` 也留有原始兜底。
* **UI 层还残留一些未清洗拼接**：mod 列表/详情头/删除框里的 `s.id`、requires 芯片 token、警告文案兜底、`updateLabel`、单包导入 key、`keyDisplay`、`toast`、`ModImportActivity` 的 updateLabel / warnText / 单包 key、地图导入 snack 的代码。
* **崩溃文本截断可能劈开代理对，读取无上限**：`Takeover.recordCrash` / `describe` 用 `substring(0, 4000/3800)`，恰好在 emoji 高位代理处截断会写入孤立代理字符；`takeCrash` 读取被篡改的大 `.ffm-crash` 会整文件读入；`fails + 1` 对伪造的极大计数会溢出。
* **导入流没有上限**：`importArchive` 把输入流无上限复制到临时文件，分享大文件可直接填满磁盘。
* **更新模组时备份时机不对**：`installPackage` 先覆盖包目录再备份旧载荷，且忽略备份失败；包文件已被替换后若载荷移动失败（或备份写不出）就无法回退。
* **启动闸门不是原子单次**：`ModGateActivity.startGame` 在 `startActivity` 之后才置 `gameStarted`，没有进入时检查；快速双击「开始游戏」或重建的 gate 调用时可能在同一进程启动两次 `MyGame`，违反 SDL 只初始化一次的约束。

**改法**：

* `MapImporter.extractZip`：改用 `ModPack.normEntry` 做规范路径检查（跳过非法/穿越条目但保留合法名字），拒绝含 ASCII 控制字符的条目名；新增 `MAX_ZIP_ENTRIES=4096`、`MAX_ZIP_ENTRY_BYTES=256 MB`、`MAX_ZIP_TOTAL_BYTES=512 MB`，超限抛 IOException 让整次导入失败并清理临时目录；`zin` 与每个 `fos` 都在 `finally` 关闭，读完条目后统一 `closeEntry()`。
* `ArchiveSource`：`ModPack.Entry` 增加 `localOffset` / `compressedSize` 并在 `validate` 写入；`open()` 在 `ZipFile` 查找失败或抛异常时回退到 `openRaw(e)`，按中央目录偏移读取本地头、换算出压缩数据起点，再用 `BoundedInputStream` + 原始存储流或 `InflaterInputStream`（raw deflate）读取，文件与内存归档都支持；内存 `ZipInputStream` 命中时不再误关流。
* `MapImporter`：新增 `safeMapSegment`（拒绝空、隐藏/点开头、`/`、`\`、C0/DEL 控制符）和 `findMapDir`（精确路径找不到时按 `equalsIgnoreCase` 扫描可见目录）；`remove` 先校验 segment，再删真实文件夹；`importMap` 的投影与日志仍按大写代码。
* `ModImporter.readMeta`：`id` 只在等于目录名时生效，任何不匹配都会清掉伪造的 `idAccepted`；所有展示字段和 `requires` token 走 `cleanDisplay`；空名兜底也清洗；`metaName` 返回值清洗并 trim；`label()` 兜底 id 与版本号都清洗。
* `ModManagerActivity` / `ModImportActivity`：上述残留位置全部加 `cleanDisplay`；`toast` 统一清洗文本；`warnText` 返回前清洗。
* `Takeover`：新增 `cutText`（在代理对边界回退一格）用于 `recordCrash` / `describe`；`read` 最多读取 64 KB；新增饱和计数 `nextFails` 上限 1,000,000。
* `ModImporter.importArchive`：新增 `MAX_ARCHIVE_BYTES = 1 GiB` 的 `copyCapped` / `TooBigException`，超限删除临时文件并返回 `toobig`。
* `ModImporter.installPackage`：在动包目录之前读取旧版本并执行 `backup`，备份失败直接返回 `save` 且不改旧文件；`backup` 复制失败时清理半成品备份目录。
* `ModGateActivity.startGame`：进入时在同步块里检查并预占 `gameStarted`，已启动则记日志并返回 true（调用方照常 finish），`startActivity` 抛异常时回滚标志，成功路径不再重复设置。
* 测试：`PureTest` 新增 27 条（地图 zip 穿越/合法内容解压、segment 校验、地图目录大小写查找、meta id 伪造与字段清洗、GBK 条目名内存/文件归档读取）→ 213；`TakeoverTest` 新增 3 条（崩溃/describe 代理对边界）→ 53；`ModPackTest` 保持 543。

**结果**：`test/run.ps1` 全过（`PureTest` 213、`ModPackTest` 543、`TakeoverTest` 53）；`build.ps1` → BUILD OK（`classes4.dex` 213988 字节，APK 593,026,531 字节 / 565.6 MB，SHA-256 `CDF869AD83711FE00725918B79C6CEF438F549D232379EDF4F63E02D41B3181C`）；`verify_apk.ps1` → RESULT: PASS（G2..G9 全 0，304 条 ffm_ 资源）。版本仍为 `0.2.0`，未提交。

---

## 第 26 轮：对抗性文本排查（三）—— 隐形字符与标签块、`tagGet` 扫描、地图目录名、日志行

**问题**：用户说「继续」。这轮针对字形层面的隐形文本和 XML / 日志读取继续挖：

* **换行符与隐形格式符仍能进 UI**：`cleanDisplay` 没处理 U+2028 / U+2029（Unicode 行 / 段分隔符，Android 文本布局会当换行，元数据名可以借此在单行标签或对话框里插行），也没过滤 U+180E、U+2061..U+2064、U+206A..U+206F、U+FFF9..U+FFFB 以及整个 Unicode TAG 区块 U+E0000..U+E007F（不可见，能把任意隐藏文字塞进显示名）；`safeName` 生成的库键同样保留这些字符。
* **`tagGet` 还能被其它元素的 CDATA 或属性文本里的 `<name>` 骗到**：上一轮改的 `tagGet` 先全局删注释再正则找第一个 `<name`，遇到 `<description><![CDATA[<name>Fake</name>]]></description><name>Real</name>` 会取到 Fake；`<info note="<name>Fake</name>"/>` 的属性值也会被当成真标签；标签属性里带引号包住的 `>` 还会截断匹配。另外值内部的注释会被当正文留下来。
* **非规范地图目录名的显示没清洗**：`MapEntry.display` 在无剧本名时直接返回文件夹名 `code`，`MapImporter.describe`、地图列表副标题（`sub.append(e.code)`）和删除确认框也直接拼 `e.code`；手动拷进 `Custom Maps/` 的目录名若带 bidi / 控制符，会原样显示。
* **日志行可被文件名注入换行**：`LogStore.event` 直接拼原始消息，`displayName(Uri)` 返回的文件名带 `\n`、bidi 时可以在日志里伪造带时间戳的假行。

**改法**：

* `ModImporter.cleanDisplay`：把 U+2028 / U+2029 像 `\n` 一样转成空格；新增 `isInvisibleFormat(char)` 过滤 U+180E、U+2061..U+2064、U+206A..U+206F、U+FFF9..U+FFFB（连同原有的 U+FEFF/U+200B/U+2060 和 bidi 控制符）；代理对按码点判断，落在 U+E0000..U+E007F 的 TAG 字符整对丢弃，普通 emoji 与区域指示符旗帜保持不变。
* `ModImporter.safeName`：上述行分隔符、隐形格式符、零宽字符和 TAG 代理对一律替换成 `_`。
* `ModImporter.tagGet` 重写为顺序扫描器：定位开标签时跳过注释、CDATA 区块、`<?...?>`、`<!...>` 与带引号的属性文本（`tagEnd` 处理引号内的 `>`），目标标签前必须是合法的名字起始字符；查找闭标签同样跳过注释 / CDATA / 其它标签，值里的注释去掉、CDATA 原样保留、正文里的单独 `<` 仍可读，自闭合（含属性）返回空。
* `MapImporter.MapEntry.display` 兜底返回 `cleanDisplay(code)`，`MapImporter.describe` 的代码和目录路径、`ModManagerActivity` 地图行副标题和删除确认框的代码都过 `cleanDisplay`。
* `LogStore.event` 的消息统一经 `ModImporter.cleanDisplay`。
* `PureTest` 新增 16 条断言：`tagGet` 跨元素 CDATA / 属性文本 / 值内注释 / 正文小于号 / CDATA 内注释标记 / 带属性自闭合 / 处理指令，`cleanDisplay` 行段分隔符 / TAG 字符 / 注释符、保留旗帜 emoji，`safeName` 行分隔符 / TAG 字符 / 零宽空格，`MapEntry.display` 代码兜底清洗。

**结果**：`test/run.ps1` 全过（`PureTest` 186、`ModPackTest` 543、`TakeoverTest` 50）；`build.ps1` → BUILD OK（`classes.dex` 210020 字节，APK 593,022,435 字节 / 565.6 MB，SHA-256 `696F9AF3F47A9FC93A642CE51930EDE10986AD690C3B782C13A8E16FA6CBCF16`）；`verify_apk.ps1` → RESULT: PASS（G2..G9 全 0）。版本仍为 `0.2.0`，未提交。

---

## 第 25 轮：对抗性文本排查续 —— 状态文件 BOM、地图文本、对话框详情与区域大写

**问题**：用户要求「继续研究」。把上一轮没覆盖到的文本边界再过一遍，又挖到几类真问题：

* **状态文件带 BOM 时第一条失效**：`ModImporter.readText` / `MapImporter.readText` 不剥 UTF-8 BOM。`.ffm-enabled`、`.ffm-order`、`CustomMapCodeNames.txt`、`.ffm-map-order`、`.ffm-meta`、legacy `mod.txt` / `mod.json` 被 Windows 编辑器存成「UTF-8 带 BOM」时，第一行多出 U+FEFF：第一个启用的库键匹配不上（被当成未启用）、地图保存顺序丢掉第一个代码、`.ffm-meta` 第一行 `id=` 失效；`writeCodes` 更糟：BOM 行被 `firstCode` 判成注释行，同时新代码行又追加一遍，造成重复代码行。
* **`writeCodes` 每次重写多一行空行**：`text.split("\n", -1)` 把末尾换行后的空串当作一条内容行，再统一补 `\n`，每保存一次（启用/禁用/拖动排序都会触发）`CustomMapCodeNames.txt` 末尾就多一个空行。
* **地图名仍可被伪标签劫持**：`MapImporter.mapName` 用自己的 `<name[^>]*>\s*([^<]*)` 正则，没跳过 XML 注释（`<!-- <name>Fake</name> -->` 会被当成真名），`<names>` / `<namespace>` 这类前缀标签也会误匹配，`<name><![CDATA[...]]></name>` 则取不到值退回代码。
* **对话框 / 报表详情仍是显示层漏网之鱼**：`showErrorDialog`、`showReportDialog`、批量导入报表、`ModImportActivity.describe`、详情页 `addKv`（archive / 版本号）、overlay 行、文档列表语言与文件子行仍直接拼接原始字符串。zip 条目名（`normEntry` 只按规范第 4.2 节查路径规则，不拒绝控制字符）或 DocumentsUI 返回的文件名带 U+202E 等 bidi 控制符时，可以在错误框 / 成员列表里反转或隐藏文字。
* **overlay 报告列被 tab 截断**：`overlayOverrides` 用 `split("\t")` 后只取前 4 列，路径里带 tab 时 `p[3]` 只是路径第一段；行尾 `\r` 也没去。
* **语言相关大写用了系统区域**：`Ui.sectionHeader` 的 `toUpperCase()`（无 Locale）、`Ui.flatButton` 和 Tab 栏的 `setAllCaps(true)` 以及 Snackbar 动作的 `toUpperCase(Locale.getDefault())` 都按系统区域转大写，而不是用户选的界面语言。土耳其语系统区域下英文标签会出现带点 `İ`，系统英文但界面选土耳其语时土耳其语按钮会把该带点的 `i` 转成无点 `I`。`L10n.set(null, tag)` 提前 return 也没清字符串缓存。

**改法**：

* `ModImporter` 新增包级 `stripBom(String)`，`ModImporter.readText` 与 `MapImporter.readText` 解码后统一剥 BOM；`writeCodes` 重构为纯函数 `rewriteCodes(text, want)`（剥 BOM、末尾换行当终止符不算空行、保留注释与空行的相对位置、跳过重复的 want 代码、大小写归一），`readCodes` / `readOrder` 抽出纯函数 `parseCodes` / `parseOrder`。
* `MapImporter.mapName` 改用 `ModImporter.tagGet(t, "name")`（跳过注释、支持属性 / CDATA / 实体、拒绝前缀标签、显示清洗），删掉旧的 `NAME_TAG`。
* `ModManagerActivity`：`showErrorDialog` / `showReportDialog` / 批量报表的详情与成员名、`addKv` 的所有元数据值、overlay 路径、列表与 `keyDisplay` 的版本号、文档列表的 `lang` / `file` 子行全部经 `cleanDisplay`；报表警告代码 `trim()`。`ModImportActivity.describe` 的归档名、成员名和详情同样清洗。
* `ModImporter.overlayOverrides` 改为 `split("\t", 4)` 并去掉行尾 `\r`。
* `L10n` 新增 `activeLocale()`（选了语言用所选语言，跟随系统用系统区域）、`set()` 进函数先清 `strCache`；`Ui` 新增 `caps(String)`，`sectionHeader` / `flatButton` / Tab 标签 / Snackbar 动作都改用它，不再依赖 `setAllCaps` 和系统默认 Locale。
* `PureTest` 新增 13 条断言：`stripBom`、`parseCodes` / `parseOrder` 去 BOM 与去重、`rewriteCodes` 保留注释 / 单空行 / 末尾换行不膨胀 / 二次重写不变 / 补新代码、`mapName` 注释与 `<names>` 前缀与 CDATA 与 bidi、overlay 路径含 tab 不截断。

**结果**：`test/run.ps1` 全过（`PureTest` 170、`ModPackTest` 543、`TakeoverTest` 50）；`build.ps1` → BUILD OK（`classes.dex` 208536 字节，APK 593,022,435 字节 / 565.6 MB，SHA-256 `2A9C0DBF9C0F17659827E74A563291AF0476FD749A048602AC730D426055603F`）；`verify_apk.ps1` → RESULT: PASS（G2..G9 全 0，`ffm_` 资源 304 条）。版本仍为 `0.2.0`，未提交。

---

## 第 24 轮：对抗性文本排查 —— 被 aapt2 吃掉空格、印尼语/希伯来语回退、元数据文本解析

**问题**：用户要求「继续对抗性造 bug，特别是文本方面」。把本地化生成器、字符串资源、TOML/JSON/XML 文本读取、文件名与界面显示全部过了一遍，挖到几类真问题：

* **aapt2 会裁剪 / 合并空格**：`<string>` 里没有引号包住的连续空格会被合成一个，首尾空格直接丢掉。于是 `Installed mods: `（资源表里明确带尾随空格）编译进 APK 后变成 `Installed mods:`，列表顶栏显示成「Installed mods:3   Total size:1.2 MB」；报表里的双空格分隔符（`·` 两侧）也被压扁。用 `aapt2 compile/link` 最小工程实测确认了行为：`\u0020` 和 `"..."` 能保留，普通空格和裸 tab 不行。
* **`id` / `he` 语言包永远回退英文**：Java 的 `Locale("id")` 会映射成旧代码 `in`，`Locale("he")` 映射成 `iw`，资源匹配去找 `values-in` / `values-iw`；但 `gen_l10n.py` 只写了 `values-id` 与 `values-he`，`ffm_*` 在这两个目录里没有条目（原始 APK 自带的 `values-in`/`values-iw` 是游戏自己的字符串）。用 `aapt2 dump resources` 看编译产物确认了没有 `(in)`/`(iw)` 的 `ffm_mm_title`。
* **`tf()` 用 `Locale.getDefault()` 格式化数字**：阿拉伯语/波斯语系统区域下 `%d` 输出东阿拉伯数字，而同一行里由 Java 字符串拼接的计数是西文数字，混排。
* **地图详情文本漏了本地化键**：`MapImporter.describe` 用了 `map_code` / `map_dir` / `map_files` / `map_state` / `map_codesfile` / `map_state_missing` 六个表里不存在的键，任何语言都显示硬编码英文回退。
* **legacy `mod.json` / `mod.txt` 解析朴素**：`jsonGet` 用 `indexOf('"')` 找值结尾，`\"` 会把值截断、`\uXXXX` 与 `\n` 不解码、description 里引用的 `"name": ...` 能被当成真名；`tagGet` 只认 `<name>` 不带属性，不处理 CDATA/实体/注释；`writeIndex` 的 `esc` 只转 `\` 和 `"`，名字带换行就写出坏 JSON。
* **显示层可被双向控制字符劫持**：元数据 `name` / `description` / 地图名 / 文档标题 / 链接标题里的 U+202E 等 bidi 覆盖、零宽字符和 C0/C1 控制字符会原样进 UI；`safeName` 与库键截断 `substring(0, 48)` 还会把代理对（emoji）从中间劈开。
* 其他小项：`ModPack.readDoc` 把 UTF-8 BOM 当正文首字符显示；`compareNumeric` 按字符串长度比较而没去前导零，`1.02` 与 `1.2` 被判成不等。

**改法**：

* `gen_l10n.py`：`android_escape` 把位于首尾或长度 >1 的空格逐位输出为 `\u0020`，tab/CR/控制字符/bidi 控制字符也走转义；`id`→同时写 `values-id` 与 `values-in`，`he`→`values-he` 与 `values-iw`。新增构建期校验：逐语言对比 `%` 占位符（位置 + 转换符、禁止位置索引与自动混用、位置必须 1..n 连续、禁止孤立 `%`）、校验表里不得有控制/双向字符、正则覆盖 `tf(...)` / 三元键 / `t(c, "key")`、`ModPack` 的每个 `ERR_*`/`WARN_*` 必须存在 `mm_err_*`/`mm_warn_*` 键、带占位符的键必须经 `tf()` 使用。补齐 6 个地图键到第 10 轮（zh-rCN/zh-rTW/ja/ko/ru 有译文，其余回退英文），共 304 键。
* `ModManagerActivity.tf` / `ModImportActivity.tf` 改用 `Locale.US`。
* `ModImporter.jsonGet` 改成逐字符 JSON 字符串扫描器，正确解转义并跳过字符串值里的假键名；`tagGet` 支持属性、CDATA、注释跳过、嵌套标签、XML 实体与数字引用、拒绝 `<namespace>` 这类前缀误匹配；`MapImporter.mapName` 同样解实体。`esc` 转义控制字符与 U+2028/U+2029。
* 新增 `ModImporter.cleanDisplay`（去 bidi 覆盖/隔离符、零宽空格与 word joiner、U+FEFF，控制字符变空格，孤立代理项替换为 U+FFFD），用于模组名/描述、地图名、文档标题、链接标题与 `label()`；`safeName` 替换 C0/C1 与 bidi 控制字符并去尾随点号；新增代理对安全的 `cut()` 替代 48/100 字符截断。
* `readDoc` 去 BOM，`compareNumeric` 去前导零。`PureTest` 新增 22 条文本对抗用例（`jsonGet` 转义与假键、`tagGet` 属性/CDATA/实体/注释、`cleanDisplay`/`safeName`/`cut`、`esc`、`xmlDecode`、文档 BOM、前导零版本比较）。

**结果**：`PureTest` 157 + `ModPackTest` 543 + `TakeoverTest` 50 全过；`build.ps1` → BUILD OK（`classes.dex` 207812 字节，APK 565.5 MB / 593,018,339 字节）；`verify_apk.ps1` → RESULT: PASS（G2..G9 全 0，`ffm_` 资源 304 条）；`aapt2 dump resources` 确认 `ffm_mm_mods_count` 编译后为 `"Installed mods: "`（尾随空格保留）、报表双空格保留、`ffm_mm_title` 同时存在 `(id)`/`(in)`/`(he)`/`(iw)` 配置。版本仍为 `0.2.0`，未提交。

---

## 第 23 轮：启动闸门 —— 在 `.so` 加载之前进管理器

**问题**：用户问「真的是 so 运行前进入模组界面吗」，核查后答案是否定的：旧入口 `MyGame` 是
`extends SDLActivity` 的启动 Activity，`onCreate` 第一句 `super.onCreate` 就把 `SDL2*` 与
`libmain.so` 加载并起了原生主线程，然后才拉起管理器；这时游戏已按旧 `Mod/` 配置跑了起来，
启动接管形同虚设。用户要求管理器真的在 `.so` 运行前出现，「不然看门狗等于空气」。

**改法**（启动闸门 `ModGateActivity`）：

* 新类 `ModGateActivity`（普通 `Activity`，`MAIN`/`LAUNCHER`）：`onCreate` 只做日志 / 崩溃钩子 /
  `Takeover.onBoot()`，不加载任何 `.so`。判定接管 → `startActivity(ModManagerActivity)` 并
  `finish()`；判定直进游戏 → `startGame()`。`startGame()` 按类名（`Intent.setClassName`）
  启动游戏原生的 `com.windowsgames.firefight.MyGame` —— 管理器源码不再引用 `SDLActivity`，
  编译期桩 `core/stub/org/libsdl/app/SDLActivity.java` 删除。
* 补丁不再替换/删除游戏的 `MyGame.smali`（`patch_worktree.py` 缺了就从
  `core/backup/MyGame.smali.orig` 还原）；清单里把原 `MyGame` 的启动项改名为 `ModGateActivity`，
  原 `MyGame` 留成 `exported="false"` 的活动，只能被闸门或管理器启动。
* `MyGame.rootOfStatic` 移到新类 `Sandbox.rootOf`（游戏原版 `MyGame` 没有这个静态方法）；
  接管标记、`Takeover` 判定表与 `TakeoverTest` 50 项不变。
* 管理器「开始游戏」（溢出菜单或返回键，dirty 与否都一样）不再弹「立即重启」、不再写
  `.ffm-skip-takeover`、不再 `killProcess`：直接 `ModGateActivity.startGame()`。`.so` 此刻才
  第一次加载，`libmain.so` 读到的 `Mod/` 已是最终叠加层。管理器界面构建失败时也直接拉起游戏兜底。
* 同一进程已经启动过游戏时再出现新的闸门实例：跳过接管直进游戏，避免同进程二次初始化 SDL2。
* 工具链：`build.ps1` 改为 7 步（去掉桩编译，`[2/7]` 直接跑 `patch_worktree.py`）；
  `verify_apk.ps1` G5 检查 `launchable-activity=ModGateActivity`，G6 检查注入 dex 含
  `ModGateActivity`/`Sandbox` 且不含 `MyGame`（不遮蔽游戏原类），G9 检查四个 Activity；
  `smoke_test.ps1` 启动 `ModGateActivity`；`test/run.ps1` 不再需要桩。

**验证**：`test/run.ps1` 全过（PureTest 119、ModPackTest 543、TakeoverTest 50）；
`build.ps1` 构建成功、`verify_apk.ps1` 全绿；模拟器 `emulator-5606` 实测：点图标后焦点为
`ModManagerActivity`，logcat 在点「Start game」之前没有任何 `SDL`/`libmain.so` 日志；点
「Start game」后依次出现 `manager 0.2.0 start game` → `game launch sent` → `manager paused`，
随后才是 `SDL: onCreate()` 与 `Load .../libmain.so ... ok`；强杀后再启动仍先进管理器。

---

## 第 22 轮：0.2.2 —— 主题色 `#858177`、观感修正与预测性返回

**问题**：0.2.1 交付后用户反馈「太怪了」，并要求主题色改为 `#858177`。排查到的怪相：
① 所有不足 1 MB 的体积都显示 `0.0 MB`（`ModImporter.mb` 固定一位小数 MB）；
② 详情页对没写 `min`/`max` 的模组警告「Game version: The running game is 13.4.1, newer than
this mod supports (13.2.0)」——0.2.1 把缺省边界回落到 `target`，而包规范 0.2.0 第 6.3 节写的是
「When `min` or `max` is absent, no bound on that side is declared」；
③ 扩展图标是细线 U 形轮廓，像缺图占位；④ 页签下划线用 `accent` 而文字用 `primaryDark`，两色不一；
⑤ chip 三色过艳。走查中另发现：Android 16（targetSdk 36）默认启用预测性返回，`onBackPressed()`
不被调用，详情页按返回直接 `finish()` 整个管理器。

**改法**：
* `Theme.java` 整文件重写为 `#858177` 灰橄榄色系：浅色 toolbar/primary/fab `#858177`、
  primaryDark/accent `#625E54`、iconBg `#E5E3DA` / iconFg `#625E54`、chip `#EDEBE2`/`#5A5646`、
  chipOk `#E6EADF`/`#4C5940`、chipMissing `#F3E6E1`/`#8A4B3A`、selectedBg `#EDEBE2`、
  switchTrackOn `0x80858177`、snackbarAction `#D6D2C5`；暗色 toolbar `#514E46`、
  primary/primaryDark/accent/fab `#B5B1A4`、iconBg `#3A3833` / iconFg `#C7C3B6`、
  chip `#3B3934`/`#DAD6C9`、chipOk `#343C2F`/`#BBC8AB`、chipMissing `#4B3531`/`#E8B4A5`。
  页签指示条改用 `primaryDark`。
* `ModImporter.mb` 改为自适应 `N B` / `%.1f KB` / `%.1f MB` / `%.2f GB`。
* `MdIcons.EXTENSION` 换成实心 Material extension 拼图路径。
* `ModPack.gameCompatibility` 只比较已声明的 `min` / `max`（`target` 不再兜底）；
  `gameCompatRange(min, max)` 返回 `min ~ max` / `min+` / `<= max` / 空。
* `patch_worktree.py` 与 worktree manifest 给两个管理器 activity 加
  `android:enableOnBackInvokedCallback="false"`，`verify_apk.ps1` G9 检查该属性。
* `PureTest` 的 `testGameCompat` 重写为 17 条，新增 `testHumanSize` 8 条（共 119 条）；
  当时版本号写作 `0.2.2` / `ffm-0.2.2`（现统一为 `0.2.0` / `ffm-0.2.0`）。

**验证**：`PureTest` 119/119、`ModPackTest` 543/543、`TakeoverTest` 50/50、`verify_apk.ps1`
PASS；模拟器 `Pixel_9_API_36`（emulator-5606）：7 个模组列表显示 `334 B` / `79 B` / `42 B` /
`892 B` 等自适应体积与拼图图标、灰橄榄配色；Alpha 详情无版本告警；导入的 `delta.bounds`
（min 13.0 / max 13.3.0）提示 `13.0 ~ 13.3.0`，`echo.bounds`（min 13.5.0）提示 `13.5.0+`；
详情页按返回键回到列表；暗色模式配色正常。

---

## 第 21 轮：0.2.1 —— Android 16 状态栏、叠加层报告、升级提示、批量导入与 `.ffmods` 入口

**问题**：API 36 模拟器上状态栏图标看不见（浅色背景上的白色图标）——强制 edge-to-edge 后
`setStatusBarColor` 被系统忽略；多模叠加没有任何「谁覆盖了谁」的逐文件视图；重装已有模组是
静默替换；文件选择器一次只能选一个包；`.ffmods` 合集包不会路由到 `ModImportActivity`；
DocumentsUI 的 `getLastPathSegment()` 返回 document id（如 `msf:40`），渗进了档案名和 legacy
库键；每次渲染列表都遍历所有模组目录统计大小；包规范 0.2.0 的 SHOULD 提示（运行中的游戏版本
超出 `game_version` 范围）尚未实现。

**改法**：
* `ModManagerActivity` 记录顶部窗口 inset，用 `LayerDrawable` 给根 `FrameLayout` 铺背景（上方
  `insetTop` 像素为标题栏橙色，下方为主题背景）；`applySystemBars` 设置
  `FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS`，浅色主题才设 `LIGHT_NAVIGATION_BAR`，在 `onCreate` 与每次
  `rebuildUi()` 都调用。
* `ModImporter.rebuildOverlayLocked` 计算启用槽顺序 + 每槽载荷/元数据大小与修改时间指纹；`Mod/`
  存在且与 `.ffm-overlay` 首行匹配就跳过拷贝；否则重写 `Mod/` 与报告（首行 `sig=`，之后每行
  `O\t<被覆盖>\t<覆盖方>\t<相对路径>`）。`overlayOverrides()` / `overlayCounts()` 驱动列表行的
  覆盖 chips 和详情页 FILE OVERRIDES 区块（最多 8 条 + `… +N`）。
* `ImportOutcome` / `MemberReport` 增加 `replaced/oldVersion/newVersion`，Snackbar、成员行和批量
  报告显示 `Updated: 旧 → 新`；`ModImportActivity` 走同一逻辑并用本地化对话框展示。
* `pick()` 对模组选择器设 `EXTRA_ALLOW_MULTIPLE`；最多 20 个 URI 依次导入并汇总成一份报告
  （`Installed N · warnings N · rejected N`、更新行、失败行）。
* `patch_worktree.py` 为 `.ffmods` 增加 content/file 两条 VIEW filter；`ModImportActivity` 收集
  `getData`、`ClipData`、`EXTRA_STREAM` 列表（去重，最多 32 个）。
* `displayName(Uri)` 与 `fileName(Uri)` 先查 `OpenableColumns.DISPLAY_NAME`，再回退
  `getLastPathSegment()`。
* `.ffm-meta` 增加 `bytes=`；`ModEntry` 缓存 `files`/`bytes`（`statsCached`），`addSlots` 直接复用
  缓存而不再逐目录遍历。
* `ModPack.gameCompatibility` / `gameCompatRange` + `gameVersionName()`（自身包 `versionName`），
  运行中的游戏版本超出 min/max 范围时在详情页显示红底提示卡。
* 搜索输入 150 ms 防抖；l10n 第 10 轮新增 15 键（共 298 键）；当时版本号写作 `0.2.1` / `ffm-0.2.1`（现统一为 `0.2.0` / `ffm-0.2.0`）。

**验证**：`PureTest` 105/105、`ModPackTest` 543/543、`TakeoverTest` 50/50、`verify_apk.ps1`
PASS；模拟器 `Pixel_9_API_36`（emulator-5606）走查：橙底状态栏且图标可见、启用 Alpha + Bravo 后
的覆盖 chips 与 FILE OVERRIDES、Bravo 2.0.0 → 2.1.0 升级、多选批量导入 `UpgradeBravo.ffmod` +
`TwoPack.ffmods` 报告、`.ffmod` 与 `.ffmods` 的 VIEW intent、Alpha（target 13.2.0）相对运行中
13.4.1 的游戏版本提示。

---

## 第 20 轮：0.2.0 —— 模组包规范 0.2.0、Material 1.x 界面、列表顺序即加载顺序与前置依赖

**目标**：把管理器从 0.1.4 升到 0.2.0：包格式读取方升到规范 0.2.0（多成员 bundle、流式归档读取、
新限额与新错误/警告码、`requires` 元数据、导入报告）；界面按 2016 年前后的安卓 Material Design
重做；模组与地图统一成「单列表顺序 = 最终加载顺序」，多启用模组按列表顺序叠加进 `Mod/`，并在
启用 / 禁用 / 删除时自动处理 `requires` 前置。

**归档与规范（A 线）**

* 新增 `ArchiveSource`：自解析中央目录（含 Zip64），`of(byte[])` / `of(File)` 两个后端，先 `listing()`
  统一校验（条目数 4096、成员数 32、单条 256 MiB、总量 512 MiB、压缩比 100、元数据 512 KiB、加密、
  压缩方法、符号链接、重复路径），再 `open()` 流式读。原来 `ZipInputStream` 顺序扫描拿不到中央目录
  信息，也没有办法先校验后解压，这是 0.2.0 读取方重写的原因。
* 新增 `BundleReader`：一个压缩包最多 32 个成员（`Mod/` 或元数据→规范成员；直接 `mod.txt`→旧版
  成员；其它目录忽略），逐成员 `ModPack.inspectPackage()`，成员间重复 `id` 给后者追加 `dup_id`。
* `ModPack.classify()` 按规范 10.2 节判定顶层布局：顶层 `Mod/` 或元数据 → 单包；顶层 `mod.txt`
  → 根载荷旧版包；顶层文件夹 → bundle；任意深度唯一 `mod.txt` → 旧版包；其余 `nomodtxt`。
  由此单文件夹包（`SomePack/mod.txt`）变成单成员 bundle，`Mod/` 旁再有多余 `mod.txt` 是
  `conflict`——`ModPackTest` 的旧断言按新语义改写，并新增 0.2.0 用例（`requires`、`conflict`、
  bundle 成员与键、重复 id、成员隔离、bundle 文档、4096 条目 / 32 成员限额、声明大小 `toobig`、
  文件后端 `ArchiveSource`）。
* `ModPack.SUPPORTED_SPEC` 升为 `0.2.0`；旧版无元数据包 `spec_version` 默认值随之变为 `0.2.0`；
  0.2.0 不再报 `spec_newer`，测试改用 `0.2.1`。

**列表模型与依赖（C 线）**

* `ModImporter`：`Mod-disabled/<key>/` 保存每个已安装模组的完整载荷（启用与否都在），`Mod/` 是
  按列表顺序重建的派生叠加层：后启用的模组覆盖前面模组的同名文件，先写 `Mod.tmp_<ts>` 再换名。
  `.ffm-order` 是唯一顺序，`.ffm-enabled` 是启用键。0.1.4 的「同时只启用一个」库在首次
  `listSlots()` 时迁移。
* 新增 `ModDeps`（纯 Java）：`resolveEnable` 做 DFS 闭包（前置先启用、给出环链）、`normalize`
  把已启用模组的前置挪到紧上方、`dependentsOf` 列出仍启用且依赖某模组的项。启用有连带时 UI 弹
  Snackbar 并可撤销；禁用 / 删除被依赖的模组先对话框询问是否连带；缺前置 / 有环时明确拒绝。
* 导入键：被接受的 `id`；否则规范包 `name_archiveBase`、旧版成员用归档主干名；多成员 bundle
  追加 `@<成员目录>`（成员目录按 UTF-8 字节 `%XX` 转义、≤64 字符、整键 ≤100；单成员 bundle
  不加后缀）。`escapeMember` 最初按 UTF-16 取低两位十六进制，中文成员名会产生错误转义，测试发现后
  改为 UTF-8 字节。
* 修 `installArchive` 单包分支把带扩展名的归档名传给 `pairKey` 的问题（`Mini_mini.ffmod`），
  改为去扩展名的主干名。
* `MapImporter` 合并成一份顺序：`.ffm-map-order` 是列表顺序，每次改动把已启用地图按列表顺序
  投影进 `CustomMapCodeNames.txt`（注释/空行保位）。

**界面（B 线）**

* 新增 `Theme`（浅 / 深两套 token，主色橙色 `#FF9800` / 深橙 `#F57C00`，强调色青色 `#009688`）、
  `MdIcons`（28 个自绘 Material 图标）、重写 `Ui`（卡片、水波纹、圆角图标徽章、chips、开关、
  搜索框、FAB、Snackbar 等控件工厂）。
* 重写 `ModManagerActivity`：`FrameLayout` 根 + Toolbar + TabBar（Mods / Maps / About）+ ScrollView
  列表 + FAB + Snackbar host；模组 / 地图行带拖拽手柄、序号、圆形图标 / 缩略图、前置 chips、
  开关与 `⋮` 菜单；子页与返回层级；导入结果支持 bundle 逐成员报告；新增 `l10n_round9.py`
  （43 键，共 283 键，16 语种完整）。
* 模拟器走查时发现 Snackbar 的 UNDO 文字按钮被右下角 FAB 遮住，把 `snackHost` 的底边距从 8dp
  改为 88dp（FAB 上方），重建后确认 UNDO 完整可见且可点。

**产物与验证**

* 测试：`PureTest` 74 项、`ModPackTest` 543 项、`TakeoverTest` 50 项全部通过。
* 构建：`out/Firefight-Mod-Manager-13.4.1-mgr0.2.0.apk`，592,985,571 字节（565.5 MB），
  SHA-256 `AC0DF99486863442D4F6D836FC93F5D332344ED8E4E8A89D42EE64B2390613A9`；
  `verify_apk.ps1` `RESULT: PASS`（新增 G6 的 `Theme/MdIcons/ArchiveSource/BundleReader/ModDeps` 类检查
  与 G8 的 0.2.0 资源键检查）。
* 模拟器（`Pixel_9_API_36`，`emulator-5606`）：冷启动接管、强杀后下一次安全直进游戏；
  预置 3 个模组后列表顺序 / 前置 chip / 开关正常；启用依赖方自动启用前置并排到其上方，
  `Mod/` 叠加层中后者文件覆盖前者；Snackbar 显示「已启用 X 及其前置」且 UNDO 可用（点击后恢复
  未启用状态与空 `Mod/`）；关闭被依赖的模组弹出「连带禁用」对话框并一次禁用两个；
  About 页显示 `0.2.0 / ffm-0.2.0`；全程无崩溃日志。

**文档**：README（中 / 英）、`mod-format` 新增 §1.7 与新的地图单顺序描述、重写 `architecture`
（中 / 英）、`flow` / `deploy` 产物名、`CHANGELOG` 的 `[0.2.0] - 2026-12-31`。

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

**为什么改重启流程**：旧流程在改动后由管理器在同一进程里再次拉起 `MyGame` —— 等于让 SDL2 库
（`SDLActivity` 的静态原生状态与 SDL 线程）重新初始化一次，SDL2 库就此出问题：之后游戏不再加载
音乐与音效。0.1.2 因此不做任何重启：改动只把本次会话标记为「有未完成更改」，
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

## 第 18 轮：启动直接接管 + 防崩溃 + 全流程日志

**需求**：开始直接接管游戏，避免可能的崩溃，log 也加上。

**改了什么**：

* `MyGame`：去掉 0.1.4 的提示框与 15 秒倒计时（`PROMPT_SECONDS`、`showPrompt`、`tick`、`promptText` 整段删掉）。`onCreate` 仍先 `super.onCreate` 让游戏照常初始化，再由 `Takeover.onBoot()` 判定：正常启动在 `ui.post` 里直接 `startActivity(ModManagerActivity)` 接管；拉起失败只记日志、撤掉待确认标记、游戏继续。活动重建（`savedInstanceState != null`）或本进程已请求过接管时不再叠第二层管理器。
* 新类 `Takeover`（纯 Java，可离线测）：沙盒根目录五个标记文件 + 判定表。
  - `.ffm-takeover`：拉起管理器前写，管理器建完界面调 `managerReady()` 删；残留 = 上次接管没就绪。
  - `.ffm-skip-takeover`：管理器「立即重启」时 `requestStartGame()` 写，下次启动 `MyGame` 读后即删并直进游戏。
  - `.ffm-manager-fg`：管理器 `onResume` 写、`onPause` 删；残留 = 上次会话死在管理器界面。
  - `.ffm-takeover-fails`：连续失败计数，`managerReady()` 清零（只写日志，不设永久关闭阈值）。
  - `.ffm-crash`：未捕获异常文本，下次启动抄进新日志后删。
  - 判定：有 skip → 直进游戏并清 pending/fg/失败计数；有 fg 或 pending → 直进游戏（安全启动）、失败 +1；都没有 → 写入 pending、接管。
* `ModManagerActivity`：标题栏右侧按钮文字 `mm_exit_quit` → `mm_start_game`（开始游戏）；`askExit()` 无改动 `finish()` 回已在后台运行的游戏（日志 `close: game resumes`），有改动弹「重启游戏使更改生效」+「立即重启」（`mm_restart_now`）/「返回管理器」；`quitGame()` 先 `Takeover.requestStartGame()` 写直进标记、`finishAffinity()`、`killProcess`。`onCreate` 把 `setContentView/buildRoot/showTab/settleLayout` 一起 try/catch，失败只记日志并 `finish()` 回游戏（以前 `showTab` 等异常会直接崩掉整个游戏进程）；`onResume`/`onPause` 维护前台标记；新增 `log()`。
* 日志：统一 `log()` 同时写 `LogStore` 与 logcat（tag `FFM`）。`MyGame` 记录 SDL 初始化结果、是否重建、沙盒目录、`boot decision: action=… reason=… fails=…`、拉起耗时 / 失败、`onDestroy`；管理器记录 `manager ready in … ms`、`manager resumed / paused`、重启与直进标记；每次启动开新日志文件，所以 `MyGame` 会把上次崩溃文本抄进当次日志。
* 崩溃钩子：`MyGame` 装 `Thread.setDefaultUncaughtExceptionHandler`，先把 `FATAL uncaught exception on thread …` + 栈（最多 3 层 cause × 8 帧，限长 3800 字符）写日志并留 `.ffm-crash`，再调用原处理器结束进程。
* SDL2 约束：游戏的 `MyGame` 是 `SDLActivity`（SDL2）宿主。接管全程不在进程内再拉起第二个 `MyGame` —— 没有改动直接回游戏只是 `finish()` 管理器，原 `MyGame` 走 `onPause` / `onResume`（`pauseNativeThread` / `resumeNativeThread` 的状态机，SDL 线程本来就在第一次 surface 就绪并恢复时延迟启动）；「立即重启」写标记后 `finishAffinity()` + `killProcess`，下次启动是全新进程、SDL2 全新初始化。`MyGame` 记录本进程存活的 SDLActivity 实例数 `liveSdl=`（`onDestroy` 里减回去），大于 1 时写告警 —— 旧「原地重启」踩的就是这个雷；`quitGame()` 里 `killProcess` 若返回或抛异常也写日志。
* 文案：新增 `l10n_round8.py`（`mm_start_game`，28 语种）并接进 `gen_l10n.py`；`mm_prompt_*` 留表不用；`verify_apk.ps1` 的 G8 键表加 `ffm_mm_start_game`。
* 用例：新增 `core/tools/test/TakeoverTest.java`（50 项）并接进 `test/run.ps1`。
* 文档：README（中英）、`docs/zh-CN` 与 `docs` 的 architecture / flow / deploy / history / project-layout、CHANGELOG、工程台账 `Manager020Plan.zh.md`（4.9 节）同步。

**结果**：75 个 class 文件，`classes4.dex` 137816 字节；240 个键，Java 引用的 84 个全部覆盖；`PureTest` 35 + `ModPackTest` 457 + `TakeoverTest` 50 全过；`build.ps1` → BUILD OK；`verify_apk.ps1` → RESULT: PASS（`ffm_mm_start_game` 存在，240 条 `ffm_` 资源，注入 dex 含 `Takeover` / `Takeover$Decision`）；产物 `out/Firefight-Mod-Manager-13.4.1-mgr0.1.4.apk`（592,866,787 字节，565.4 MB，testkey 签名）。未上真机（无连接设备），接管 / 安全启动 / 直进游戏的真机走查待做。

---

## 第 19 轮：其他优化（列表过滤 / 本地化 / 日志 / 缩略图）

**需求**：其他优化。

**改了什么**：

* `ModManagerActivity`：模组 / 地图列表的筛选改成一次扫描返回匹配的 0 起始位置列表（`matchedSlots` / `matchedMaps`），行号直接取位置 + 1 —— 去掉每行一次的 `ModImporter.indexOfId` 与 `maps.indexOf`；计数与行用同一份筛选结果（原来每个按键扫两遍）。地图页构建时一次读好加载顺序（`loadPos` / `loadTotal`），卡片里 `loadPosOf(code)` 直接查表 —— 原来每张卡的 `loadIndexOf` 都要重读码表、列地图目录再线性查找。`applyModFilter()` / `applyMapFilter()` 统一「筛选 → 更新计数 → 填行」。
* `Ui`：浅色 / 深色调色板改成静态常量数组，取色不再每次 new 一个 `int[5]`；地图缩略图 `thumb()` 加 4 MB `LruCache`（键 = 路径 + 最后修改时间 + 字节数 + 像素尺寸），搜索框每按一次键、切一次页不再重新解码全部图片。
* `L10n`：`lookup()` 缓存 name → resource id，`t()` 按当前语种缓存已解析的字符串；`init()` / `set()` 切换语言时清空字符串缓存。缓存用 `ConcurrentHashMap`，不再每次查词都走 `getIdentifier`。
* `LogStore`：改为增量追加 —— 已经写过文件时 `flush()` 只用 `FileOutputStream(file, true)` 追加新增的行（`writtenLines` 记录已写行数），不再每个事件重写整个缓冲；时间戳复用同一个 `SimpleDateFormat`。
* `MapImporter`：`listedPresent` / `permuteList` 用 `HashSet` 查找与去重（原来是 `List.contains` 线性扫）；`mapName` 的正则改为静态常量 `NAME_TAG`。
* `ModImporter.applyOrder`：一次建 id → 首个位置映射再按顺序文件放置（原来每个顺序项都要 `indexOfId` + `ArrayList.remove` 搬移）；`PureTest` 加 2 条用例（重复 id 只取一次、没有顺序文件时保持读入顺序）。
* `ModImportActivity`：导入线程用 `finally` 关闭输入流。

**结果**：`PureTest` 37 + `ModPackTest` 457 + `TakeoverTest` 50 全过；`build.ps1` → BUILD OK；`verify_apk.ps1` → RESULT: PASS（G2..G9 全 0，`classes4.dex` 140744 字节，240 个 `ffm_` 资源）；产物 `out/Firefight-Mod-Manager-13.4.1-mgr0.1.4.apk`（592,870,883 字节，565.4 MB，testkey 签名不变）。未上真机。

---

## 踩过的坑（速查）

| 坑 | 教训 |
| --- | --- |
| `weight` 在 `AT_MOST` 下塌成 0 | 假说错了；要先用实测读数（红底 + 尺寸打点）证伪，再改代码 |
| 分隔线画不出来 | `Ui.fill()` 会把控件自带的 `LayoutParams` 覆盖成 `WRAP_CONTENT`，这类「尺寸工具」要么显式传参，要么别用 |
| `javac: 不兼容的类型: int 无法转换为 String` | 改方法返回值时回头搜调用点 |
| `aapt2: unescaped apostrophe in string` | 生成 XML 字符串时要转义 `'`、`"`、换行、行首 `@`/`?`（`gen_l10n.py` 的 `android_escape()`） |
| 字符串资源里的尾随空格 / 连续空格在 APK 里消失 | aapt2 会 trim 未加引号 `<string>` 的首尾空格并把连续空格压成一个；要保留就把这些空格写成 `\u0020` 转义 |
| 印尼语 / 希伯来语选了却还是英文 | Java 的 `Locale` 把 `id`→`in`、`he`→`iw`，资源目录要同时提供 `values-in` / `values-iw` 别名 |
| 文本扫描正则只抓 `t("key")` 漏掉 `tf(...)` 和动态键 | 构建期校验要覆盖 `tf(`、三元键与 `mm_err_`/`mm_warn_` 前缀的常量表 |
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
