# Firefight Mod Manager (Android)

[English](README.md) | **中文**

把一套**纯 Java 的模组管理器界面**追加进你自己的 Firefight（交战）Android APK：
不改游戏逻辑，和游戏同包名同签名，共用存档、模组目录与权限。

* 启动时**先在 `.so` 加载之前打开管理器**：桌面图标进的是普通 Activity `ModGateActivity`（完全不碰
  SDL，进程里没有任何原生库），标题栏 `[开始游戏]` 才启动游戏原生的 `MyGame` 并加载 `libmain.so`——
  此时 `Mod/` 已是改完后的最终叠加层，不需要杀进程，也没有「立即重启」确认框。某个模组更新后
  直接生效。接管没就绪或上次会话死在管理器里时，当次直进游戏（安全启动），下次再尝试接管。
  接管全过程都有日志，未捕获异常也会记下来。
* 0.2.0 界面重做成 2016 年前后的安卓 Material Design 风格：主题色灰橄榄
  `#858177`（标题栏、状态栏色带、页签指示条、开关与悬浮按钮同一色系，深浅两套），页签栏、卡片列表
  （40dp 圆形图标、拖拽手柄、开关与溢出的「⋮」菜单：详情 / 上移 / 下移 / 删除）、
  搜索框、悬浮按钮（导入）与底部 Snackbar（带「撤销」），浅色 / 深色跟随系统日夜模式。
* 管理器三个页签：**模组**（启用 / 禁用 / 详情 / 删除 / 导入 / 拖拽排序）、**地图**（导入、
  启用 / 禁用、缩略图、排序）、**关于**（使用帮助、管理器信息与诊断、官网、仓库、作者、许可证）。
* **模组、地图都是「列表顺序 = 最终加载顺序」**：拖动手柄或「上移 / 下移」即可改顺序；编号
  就是列表位置（地图另显示游戏内加载编号，最多启用 27 张）。启用的模组按列表顺序叠加进游戏的
  `Mod/` 目录——排得靠后的模组覆盖靠前模组的同名文件；每张模组的全部文件都留在模组库里。
* **前置依赖自动处理**：在 `Mod_Information.toml` 写 `requires = ["其它模组的 id", ...]`，
  启用时会自动按依赖顺序把前置一起启用并挪到依赖方紧上方（可撤销）；禁用 / 删除被依赖的模组
  会先问是否连带处理依赖它的模组；缺少前置时会说明缺哪一个、循环依赖会列出环。
* 模组包格式升到 0.2.0：一个压缩包里可以装多个模组（bundle，逐成员校验并给出导入报告）、
  新增 `requires` 字段、新错误 / 警告码（`conflict`、`toomany`、`toobig`、`dup_id`、`badreq`），
  以及条目数 4096、单文件 256 MiB、总量 512 MiB、压缩比 100、成员数 32 的限额。
  只有载荷进游戏的模组目录；元数据、`README.md`、`LICENSE` 与 `DOCS/` 留在库里
  （`Mod-disabled/.ffm-pack/<id>/`），文档可在详情页直接阅读。字段表见
  [docs/mod-format.md](docs/zh-CN/mod-format.md)。
* 更改后不再弹重启提示：标题栏菜单 `开始游戏`（或列表页按返回键）直接启动游戏——`.so` 此刻才第一次
  加载，`libmain.so` 读到的就是改完的 `Mod/`。
* 0.2.0 细节与导入链路：状态栏涂成标题栏色、图标可见（Android 15/16 同样生效）；体积自适应
  显示 `B / KB / MB / GB`（不再满屏 `0.0 MB`）；扩展区图标是实心拼图块；模组列表行与详情页
  显示叠加层逐文件覆盖关系（覆盖了靠前模组哪些文件 / 被靠后哪个模组覆盖）；详情页在「运行中的
  游戏版本」超出包内 `game_version` 声明的 `min` / `max` 时给出提示（没写范围就不告警，不拿
  `target` 兜底）；重装已有模组会提示版本更新（旧 → 新）；一次可多选多个压缩包并给出批量导入
  报告；`.ffmods` 合集包可从文件管理器或分享直接打开（`ModImportActivity` 已本地化并复用管理器
  导入报告）；搜索输入防抖；`.ffm-meta` 缓存 `files` / `bytes`，列表不再逐目录统计大小；
  Android 16 上按返回键能从详情页回到列表（`enableOnBackInvokedCallback="false"`）。
* 界面语言 28 种（0.2.0 共新增 43 + 15 条文案），可随时在标题栏切换，游戏本体不受影响。
* 管理器以额外的 `classes4.dex` 追加进 APK，原有的 dex 与体积巨大的 `.so` 条目不重写。

## 快速开始

```powershell
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass -Force
pwsh -File core/tools/prepare_work.ps1 -GameApk "D:\APK\你的交战.apk"   # 反编译 + 打补丁
pwsh -File core/tools/build.ps1                                        # 编译 + 注入 + 签名
pwsh -File core/tools/verify_apk.ps1                                   # 静态验证
adb install -r out\Firefight-Mod-Manager-13.4.1-mgr0.2.0.apk
```

Firefight 13.4.1 还要给 `prepare_work.ps1` 加 `-MapsDir <电脑上交战的 Maps 目录>`：那个 base APK 自身没有 `assets/Maps`，36 张地图要打进去。

（示例里的 `pwsh` 指 PowerShell 7；只有 Windows PowerShell 5.1 时把 `pwsh` 换成 `powershell`，两者都能跑。）

需要什么工具、每一步在干什么、装不上怎么办：**[docs/deploy.md](docs/zh-CN/deploy.md)**。

## 目录结构

```
core/                 # 全部「core」：源码、资源、构建脚本
  src/                #   管理器 Java 源码（com.windowsgames.firefight）
  assets/Mod/         #   随包发布的示例模组
  tools/              #   构建与验证脚本（PowerShell + Python）
  work/               #   [生成] 反编译出来的游戏工作树
  build/ out/ logs/   #   [生成] 中间产物 / 产物 / 日志
docs/                 # 文档
```

工作树、构建产物、日志、框架文件都不进版本库，见 `.gitignore`；
仓库里只有源码、脚本和文档（< 1 MB）。

## 文档

| 文档 | 内容 |
| --- | --- |
| [docs/deploy.md](docs/zh-CN/deploy.md) | **部署指南**：需要的工具、两条命令做了什么、往包里加了什么、常见问题、回滚 |
| [docs/deploy-mt-mcp.md](docs/zh-CN/deploy-mt-mcp.md) | **手机端部署**：用 MT 管理器的 MCP 注入编译好的 dex、改清单、签名，不依赖 PC 工具链 |
| [docs/build.md](docs/zh-CN/build.md) | 构建脚本参数、工具链解析顺序、脚本自身怎么验证 |
| [docs/architecture.md](docs/zh-CN/architecture.md) | 管理器代码结构：每个类负责什么、界面怎么搭、数据存在哪 |
| [docs/flow.md](docs/zh-CN/flow.md) | 流程图：仓库结构、构建产物从哪来去哪、待完成功能 |
| [docs/mod-format.md](docs/zh-CN/mod-format.md) | 模组包与自定义地图的文件格式（做模组/地图时看） |
| [docs/project-layout.md](docs/zh-CN/project-layout.md) | 目录约定与「哪些东西不该进仓库」 |
| [docs/history.md](docs/zh-CN/history.md) | 开发过程记录：每一轮改了什么、踩了什么坑 |

## 仓库约定

发到 GitHub 上的一切都用**英文**写：仓库简介、提交信息（commit message）、Pull Request 的
标题与正文、Issue 正文。源码注释和脚本输出也是英文。只有文档有中文版，放在
`docs/zh-CN/`，以及 `README.zh-CN.md`。

英文那一侧仅剩中文/日文的地方都是**译文数据**，必须原样保留：`core/tools/l10n_*.py` 里的
译文表、`verify_apk.ps1` 里用来匹配包内译文的 `自定义地图` / `カスタムマップ`、示例模组的
`name_zh` 字段，以及各文档的中文版。

## 链接

| 项目 | 地址 |
| --- | --- |
| 官网（游戏） | <http://www.windowsgames.co.uk/ff.html> |
| 仓库 | <https://github.com/BiancaoAwa/Firefight-Mod-Manager-Android> |
| 作者 | <https://github.com/BiancaoAwa> |
| 哔哩哔哩 | <https://space.bilibili.com/1499437543> |
| 爱发电 | <https://afdian.com/a/bc_awa> |
| 邮箱 | BC_awa@163.com |

## 许可

MIT，见 [LICENSE](LICENSE)。

管理器代码由本项目作者编写；交战（Firefight）游戏本体、官方打包器与官方框架的版权归
Windows Games Ltd. 所有。发布打过管理器的整包前请自行确认你有权分发其中的游戏内容。
