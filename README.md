# cchess · TCHESS 安卓移植版

本项目移植自 **sojourners 的 TCHESS V2.0**，是供学习、对弈和复盘使用的非官方安卓版。支持从相册识别局面、手动摆子、引擎分析和棋谱管理。适用于 Android 8.0 及以上的 ARM64 手机和 x86_64 设备。[TCHESS 原项目](https://github.com/sojourners/public-Xiangqi) · [本次移植所用的上游版本](https://github.com/sojourners/public-Xiangqi/tree/3f2bfa8373d171509987aaa91f9b6f38efa998f5)

**[下载安卓安装包 0.2.18](https://github.com/gaoqiangks/cchess/releases/download/v0.2.18/TCHESS-Android-0.2.18.apk)** · [最新版本说明与源码](https://github.com/gaoqiangks/cchess/releases/latest)

安装后即可离线识图、摆子、同机双人对弈和管理棋谱。与电脑对弈或分析局面，需要先导入一次皮卡鱼官方棋力权重。[首次安装皮卡鱼棋力权重](#首次安装皮卡鱼棋力权重) · [来源与许可](#来源与许可)

**识别实物棋盘和书封。** 从相册选图即可。遇到倾斜的实物棋盘，应用会沿棋盘线确认交点，逐枚转动棋子图像辨字。原识别流程得不到可导入的实拍局面时，应用会用 APK 内置的 RakuXQ 模型在手机上再读一次。大块字幕盖住的位置会在编辑页用橙框提示核对。长截图里的书封小棋盘会从原图放大后再读一次。

**古谱和教学图。** 应用能读木刻古谱的正反字、黑白印刷棋子以及用图标画出的马、炮等棋子。古谱的河界宽度可以不同，应用用九宫斜线区分棋盘和书页边框。一张图中读到两盘时，可分别打开。

**用棋规辅助识别。** 识图会比较同一交点的多个候选，按双方子数、将帅九宫、士位、象位、未过河兵卒的路数和将军状态选出合法局面。只有一方可以行棋时会自动选中这一方。将帅被挡住或有疑点无法消除时，当前对局继续保留，可点「手动补子」打开草稿。

<p>
  <img src="docs/screenshots/analysis.png" width="230" alt="棋盘箭头分别标出红黑双方的第 1、2、3 招，下方列出相应招法">
  <img src="docs/screenshots/position-editor.png" width="230" alt="编辑局面，选择行棋方、摆放棋子和撤销">
</p>

## 首次安装皮卡鱼棋力权重

1. 用手机打开皮卡鱼官方发布页，展开 **Assets**，下载 `Pikafish.2026-09-06.7z`。这个版本与应用里的引擎配套。权重适用皮卡鱼自己的许可，官方说明个人非商业使用免费，商业使用须另行授权。[官方发布页](https://github.com/official-pikafish/Pikafish/releases/tag/Pikafish-2026-09-06) · [官方权重许可](https://www.pikafish.com/list.html?lang=zh-CN)
2. 解压下载的文件，把其中的 **`pikafish.nnue`** 放在手机的「下载」目录。也可以在电脑解压后只把这个文件传到手机。APK 已带有引擎程序。
3. 打开应用，点 **菜单 → 引擎管理 → 皮卡鱼旁的「配置」→ 导入引擎权重文件**，选择刚才解压的 `pikafish.nnue`。应用会在手机上试算一步来检查文件。导入成功后即可点「保存」关闭配置。
4. 回到棋盘，点顶部 **分析**。出现深度和红黑双方的推荐招法，就说明安装成功。以后断网也能分析和对弈。从旧版覆盖升级时，手机里已有的配套权重可以继续使用。

## 在手机上使用

- **下棋。** 默认你执红，可以点选或拖动走棋。点顶部「新局」直接回到标准开局，沿用当前红黑方设置。「红方」「黑方」分别切换该方是否由引擎托管，长按任一方可打开对弈选项。下方「上一着」「下一着」浏览棋谱，长按分别悔棋和选分支。
- **相册识图。** 点底部「识图」选图，也可从相册把图片分享到「TCHESS 象棋」。编辑局面时按原图显示红黑朝向，点「完成」沿用编辑页的视角，也可以先点「反转」。行棋方在编辑页单独设置。应用会在原图上分区放大棋子，用同一副棋子的字形复核容易混淆的马、车和炮。长截图里的小棋盘会分段查找。遇到彩色箭头会另读一张减弱箭线的副本，遇到视频按钮会核对周围的棋子、图标和计数。橙框标出需要核对的格子。棋子被完全盖住时，可依据棋谱手动补回。
- **摆子和浏览。** 点「摆子」后，点选棋盘上的棋子，再点目标位置即可移动并覆盖。点选棋子栏里的棋子可以摆放一枚，双击棋盘上的棋子可以移除。底栏从左到右为「初始、清空、撤销、反转、工具」。「初始」恢复标准开局并设为红先，「反转」切换视角。点「完成」会校验棋子数量、落点、将帅照面和行棋方，局面有误时会在编辑页提示原因。局面菜单支持导入或复制 FEN、图片剪贴板和导出 PNG。分屏时可以把图片拖到棋盘。
- **引擎分析。** 点顶部「分析」开始，再点一次或进入「摆子」即可停止。回退、前进、手动走棋、选择变招和打开其他棋谱时，引擎会跟着当前局面继续分析。线路上方显示深度、分数、每秒节点数、用时和红黑优劣，下面每行四着，按实际行棋方着色。标准模式可滚动浏览，精简模式显示首条线路的前四着。点首着可在棋盘上走出这一着。「引擎管理」可为每个引擎分别配置搜索参数。
- **棋盘提示箭头。** 红方和黑方各自从 1 编号，默认每方显示 3 招。红先时依次为红 1、黑 1、红 2、黑 2、红 3、黑 3。黑先时从黑 1、红 1 开始。默认绿色代表当前行棋方，紫色代表对方。多条分析线路同时显示时，`2·3` 表示第 2 条线路中该方的第 3 招。棕色箭头的数字对应棋谱分支。点「菜单 → 外观与布局 → 箭头配色与棋子阴影 → 每方提示几招」可设为 1–20，保存后立即生效。引擎给出的线路较短时，只画实际算出的招法。
- **存谱。** 第一次点「存谱」时授权一个文件夹，应用在其中建立「TCHESS棋谱」目录，以 TXQ 保存变招、注解和评分。点存谱后可以继续操作棋盘，写入完成时会短暂显示文件名。未命名的新棋谱采用手机本地时间，例如「2026-02-04 01:29:30」。共享文件名使用全角冒号，便于复制到电脑。「我的棋谱」中使用半角冒号。再次存同一盘会更新原文件，同名的新棋谱会自动编号。
- **我的棋谱。** 点主菜单「我的棋谱」直接进入列表。手动保存和自动保存的棋谱在后台读取，按最近修改时间排列，点名称即可打开。长按列表中的棋谱可单独开关自动保存，也可以在「棋谱管理 → 棋谱设置」中设置当前棋谱和新棋谱的默认值。已授权目录时自动更新其中的 TXQ，尚未选目录时自动副本保存在应用内，可从「我的棋谱」打开。
- **棋谱管理。** 支持 TXQ、PGN、XQF、CBR，有比赛信息、逐着注解、变招选择和排序、回放、逐着打分和局势图。关闭后会恢复当前棋谱和浏览位置。「另存为」可以把副本导出到其他位置或选择其他格式。PGN 导出当前选中线路，XQF 和 CBR 支持变招、注解。
- **开局库。** 从「菜单 → 开局库」导入 XQB、OBK 或 pfBook。支持多库排序、出招策略、脱谱回合和延迟。APK 内附引擎与模型，本地开局库由使用者导入。可选中国象棋云库默认关闭。启用后会把查询局面的 FEN 发往设置的云库地址；图库照片始终在手机上识别。
- **外观与布局。** 点「棋盘」或「棋子」查看缩略图，选择后立即应用。七种内置棋盘和八套内置棋子可独立搭配。摆子工具和导出的局面图片使用同一套样式。「箭头配色与棋子阴影」可调整箭头、序号和阴影。
- **其他引擎。** 「引擎管理」列表底部的「添加引擎」可导入独立的安卓 UCI 或 UCCI 引擎文件，或接入已安装的 Open Exchange 引擎。单独导入文件时，按系统提示安装「TCHESS 本地引擎库」。每个引擎都有「删除」按钮，确认后移除该项和配置。内置皮卡鱼可从「添加引擎」恢复。

按本次移植范围，桌面版中跨应用抓取棋盘、自动点击代走、实时观战和相关连线设置均未移植。静态识图和本机引擎分析独立运行。

## 源码与构建

使用 JDK 21，Android SDK Platform 37.0 和 Build Tools 36.0.0。工程使用 Gradle Wrapper 9.7.0、Android Gradle Plugin 9.2.1、ONNX Runtime Android 1.24.3、Android apksig 9.2.1。首次解析 Gradle 依赖需要网络。构建普通 APK 不需要重新训练模型或编译引擎。

```powershell
.\gradlew.bat :app:assembleDebug
python tools/install_rakuxq_photo_models.py
.\gradlew.bat :app:assembleRelease :app:lintRelease
```

Linux 或 macOS 可使用 `./gradlew`。调试包在 `app/build/outputs/apk/debug/`。发布任务生成未签名的 APK，可以用自己的 Android 发布密钥和 `apksigner` 签名。GitHub Releases 提供已签名的安装包。

构建发布包前，先运行模型安装脚本。脚本从固定的上游版本下载 RakuXQ 实拍补识别所需的两份 ONNX 权重，并核对 SHA-256。发布构建会再次核对两份权重并把它们打包进 APK。已下载的权重也可以通过 `--from-dir` 指定目录导入。装好后可直接离线识图。

| 路径 | 内容 |
| --- | --- |
| `app/src/main/java/org/tchess/mobile/` | 原生安卓界面、棋局、引擎通信、编辑器、识图、文件和开局库 |
| `app/src/main/java/com/sojourners/chess/` | 原版移植的数据结构、棋规、中文记谱、棋谱编解码和本地库读取 |
| `app/src/main/assets/` | 棋局识别 ONNX 模型、皮肤、字体与许可证 |
| `app/src/main/jniLibs/` | arm64-v8a 和 x86_64 的皮卡鱼 Android PIE |
| `third_party/pikafish/` | 与内置可执行文件对应的皮卡鱼源码 |
| `tools/` | 引擎重编译、引擎库清单生成、兼容性测试 |
| `app/src/androidTest/` | 真正运行在 Android 上的棋规、棋谱、识图、引擎及操作流程测试 |

重编引擎可安装 NDK r28c（28.2.13676358），设置 `ANDROID_HOME` 后运行 `python tools/build_engines.py`。只重编某架构可附加 `arm64-v8a` 或 `x86_64`。修改外部引擎包清单后的重编命令是 `python tools/build_pack_template.py`。

## 测试

在专用模拟器上安装调试版和测试包，再按前面的步骤把官方棋力权重导入调试版，然后运行回归测试。若有多个设备，可在安装和测试命令中使用 `adb -s 设备名`。

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
# 此时打开调试版，导入皮卡鱼官方权重，供下面的引擎用例使用。
adb shell am instrument -w -e class org.tchess.mobile.PortTests,org.tchess.mobile.MobileWorkflowTests,org.tchess.mobile.InsetDiagramTest,org.tchess.mobile.RotatedPiecesTest,org.tchess.mobile.PrintedDiagramsTest,org.tchess.mobile.DiagramGlyphsTest org.tchess.mobile.test/android.test.InstrumentationTestRunner
```

0.2.18 改进了实拍棋盘定位和漏子复核。0.2.17 原来出错的 35 张实拍中，有 34 张整盘正确且可直接导入，余下 1 张的 12 个遮挡格留作待核。另留的 86 张棋局中，整盘正确且可导入的数量从 57 张升至 84 张。

0.2.15 新增 RakuXQ 实拍补识别。在 Android 15 上复测同一批 33 张实拍照片，其中完整标注的 11 张，整盘正确数由 6 张增至 9 张。整批 454 张图片中，426 张得到通过棋规的主盘，27 张留作待核对草稿，1 张未读出。

0.2.14 改进电子棋图上实心、空心棋子和简繁体字形的识别。第二页的 10 张原图共核对 900 个交点，0.2.13 错了 63 个，0.2.14 全部相符。4 张黑白开局谱的缩小压缩版和倒转版也逐格相符。筛选后的 454 张图中，422 张得到通过棋规的主盘，31 张保留为待核对草稿，1 张未读出。逐格核对与通过棋规分别统计。数字来自 Android 15 模拟器的相册导入测试。[电子棋图字形识别与复现方法](tools/diagram_glyphs/)

0.2.13 增加黑白古谱圆形棋子的字形识别。在用于定位问题的前 10 张图上，按两盘均须逐格一致的口径，整图正确数从 3 张增至 10 张，共核对 12 个棋盘。第 10 张保留了原图上越出象位的红相，以草稿展示。另测来自两部古谱的 5 张新页面，6 个棋盘中有 4 个逐格一致，1 个错认一枚棋子，1 个未读出。[字形训练数据与方法](tools/engraved_glyphs/)

0.2.12 在 Android 15 上复测了筛选后的 454 张图片。按相同棋规检查，上一版有 367 张主盘合法，新版有 416 张。33 张实拍照片中，合法主盘从 3 张增至 17 张。在有完整人工标注且新版通过棋规的 35 张图片中，30 张的 90 个交点与原图一致。

将 `GalleryCorpusTest` 的输出和对应的编号图片交给报告工具，即可在浏览器中并排核对原图和识别局面。每张图的「正确」或「错误」标记可以改选、撤回，也可以随清单导出。[逐图核对工具与用法](tools/recognition_report/render.py)

0.2.11 在 Android 15 上测试了 462 张图片。0.2.10 能读出 338 张，新版能读出 435 张，包括 161 张古谱、260 张电子棋图和截图、14 张实拍照片。实拍中有 3 张只返回部分棋子，另有 27 张实拍未读出。8 张双盘图都返回了两个局面。另选 34 张未参与训练、90 个交点均可辨认的古谱和电子图逐格核对，28 张整盘一致，其中 7 张黑白印刷谱和 9 张图标教学图全部一致。实拍另核对 3 张，2 张整盘一致。这些逐格数字只覆盖抽查样本。

0.2.10 在 Android 15 上读出了前一版未能识别的两张实物棋盘和一张书封棋图。逐格核对后，三张原图上可见的 7、5、9 枚棋子的颜色、棋种和位置均正确。另测 8 张 JPEG 重编码或缩放副本，其中 7 张完全符合标注。书封截图缩到长边 1250 像素时，仍有一枚黑车被误判、一枚黑车漏识。建议从相册选择原图。

0.2.9 的签名发布包在 Android 15 上通过 31 项回归测试，覆盖图片朝向、视频控件、棋盘边线偏差和相似棋子的字形复核。

将两个版本对同一张原图的结果与逐格标注对照，90 个交点的颜色、棋种和空位全部相符才算整盘正确。在一个相册的 94 张开发样本上，0.2.8 整盘正确 87 张，0.2.9 正确 93 张。另取更早年份和不同拍摄日期的 52 张可完整判读的原图，分别为 48 张和 49 张，错格从 11 个减至 8 个。另有 7 张含视频控件的专项截图，两个版本均整盘正确。完全被遮挡的交点不计入整盘准确率。

分析用例分别从红先、黑先的局面核对双方的独立招序，覆盖每方 1、2、3 和 20 招、多条线路、短线路以及非法后续着法。持续分析时把每方 3 招改为 5 招，逐一核对了棋盘上 10 个箭头与下方的招法，并在重启后读回设置。还在正向和翻转棋盘上检查了沿原路返回时两个招序的实际绘制结果。

棋谱列表用例延迟存储读取，验证「我的棋谱」能先打开，关闭后不会再次弹出，再次进入可点开保存的棋谱。此前也在全新安装下通过系统文件选择器导入了官方权重，在飞行模式下得到分析招法，并验证了选错文件后原有配置仍可使用。

- 棋谱有未手动保存的修改时，识图后点「完成」直接切换到编辑好的局面。验证顶部按钮按下、取消和持续选中三种状态，以及持续分析时首条线路与分析标签的位置。检查系统加载自适应桌面图标，Android 15 另检查单色主题图层。

- 从 0.1.0 覆盖安装，验证已有对局与设置。点「识图」后在 Android 11 系统图库、Android 15 照片选择器分别选取图片，均进入局面编辑器。工具栏托管切换和摆局撤销也有设备测试。
- 在已知 32 子的完整开局截图上叠加绿色和蓝色箭头、点赞及评论按钮，验证全部 90 个交叉点。另有可选的 GalleryCorpusTest，可以在专用测试设备中批量运行编号图片。测试输出局面、提示核对的位置和图片编号。

- 标准开局逐层合法局面数 44、1,920、79,666，将帅照面和被牵制的棋子。
- 四格式往返、分支、注解、黑先局面、GBK 中文棋谱和自选变化。用 V2.0 的原始桌面 Java 数据类读取手机导出的 TXQ，写入中文注解，再通过系统文件选择器在手机端打开并核对。三种本地开局库以小型样本实查，云库协议用本机测试服务验证。
- 内置皮卡鱼实际回着、连续分析切换局面、局势打分、回放、悔棋和恢复。
- 持续分析时前进、后退、另走变招、连续切换棋步和重新打开应用。核对四列招法、箭头与行棋方，验证手动停止、进入摆子及返回主界面的开关状态。
- 棋盘和棋子缩略图分别选择、旧主题兼容。默认棋谱名使用本地时间，检查 TXQ 内标题、文件名在不同文件系统中的兼容性、同秒重名处理和手动命名。
- 原项目普通棋盘截图的全部 32 个棋子，以及另一张原始截图中两种皮肤的同一中盘局面，均按全部 90 个交叉点与预期 FEN 对比。还测了无棋盘图、旋转视角的手机棋盘图片往返，以及分享图片、手动改局后再与引擎对弈。
- 在专用 x86_64 模拟器上，另行运行 `python tools/verify_external_engine.py emulator-端口`。该检查让 Android 实际安装由应用制作的本地引擎包，以 UCCI 通信并核对第一着。在 Android 15 的签名发布包上也通过手机界面选择了独立 ARM64 引擎，经系统安装确认后读取了该引擎实时返回的 UCCI 选项。
- 签名发布 APK 在两个模拟器上均单独安装、冷启动，实走「炮二平五」获得引擎应着，退出后重新打开可以恢复同一棋步。实体手机的识图速度、耗电和各厂商系统文件选择器尚待实机验证。

## 来源与许可

- 实拍补识别移植自 RakuXQ 的本地 ONNX 流程。APK 内两份预训练模型由 Chinese Chess Recognition 发布，固定版本上游标注为 MIT。[RakuXQ 源码](https://github.com/rakulgt/rakuxq/tree/33d7117db1db9d66506cc500f0c0a1a713908198) · [代码许可](app/src/main/assets/licenses/RakuXQ-MIT.txt) · [模型来源与许可](app/src/main/assets/licenses/RakuXQ-Models-NOTICE.txt) · [模型校验值](tools/rakuxq_photo_models.json)

- 实物棋子辨字使用 PaddleOCR 的中文 PP-OCRv3 识别模型，ONNX 文件由 RapidOCR 分发，采用 Apache License 2.0。模型随 APK 提供，在手机本地运行。[模型文件与校验值](https://huggingface.co/SWHL/RapidOCR/blob/main/PP-OCRv3/ch_PP-OCRv3_rec_infer.onnx) · [许可与来源说明](app/src/main/assets/licenses/PaddleOCR-NOTICE.txt)
- 古谱、印刷谱和图标棋子的模型 `printed-pieces-v1.onnx` 为本项目训练，随应用离线运行。训练程序、逐格训练标注、图像来源和模型声明可在本仓库查看。[训练程序与标注](tools/printed_pieces/) · [模型声明](app/src/main/assets/licenses/PrintedPieces-NOTICE.txt)
- 实拍棋盘定位和棋子识别的两个模型由本项目训练，可在手机上离线使用。[训练程序、标注与照片来源](tools/photograph/) · [模型声明](app/src/main/assets/licenses/PhotoModels-NOTICE.txt)

- 榉木棋盘棋面字形取自 [霞鹜文楷 TC](https://github.com/lxgw/LxgwWenkaiTC)，打包为只含棋面用字的字体子集。其 SIL Open Font License 1.1 版权声明在 `app/src/main/assets/licenses/Board-OFL.txt`。

- 2026 年 12 月的安卓移植沿用了 sojourners 的 TCHESS V2.0 棋规、棋谱编解码和本地开局库读取代码，并为手机重写了界面、文件操作和引擎通信。识图模型、原版皮肤、声音和部分测试图片取自上游。安卓移植代码采用 GPLv3。上游 README 同时标注 GPLv3 并声明“禁止未经授权用于商业用途”。这些随附素材的独立商用授权尚未逐项确认。[GPLv3 全文](LICENSE) · [上游原版声明](https://github.com/sojourners/public-Xiangqi/blob/3f2bfa8373d171509987aaa91f9b6f38efa998f5/README.md#声明)
- 皮卡鱼引擎来自官方版本 2026-09-06，提交 `4c17cee11f888ae1d48a9494f2e2239f019f0a1f`。引擎程序采用 GPLv3。仓库提供配套源码、作者声明及安卓构建脚本。0.2.4 的 APK 和对应源码快照均不含官方棋力权重。官方权重及其衍生权重有独立使用条款，商业使用须另获授权。[引擎上游及许可说明](https://github.com/official-pikafish/Pikafish/tree/4c17cee11f888ae1d48a9494f2e2239f019f0a1f#terms-of-use) · [此版本的引擎源码](third_party/pikafish) · [官方权重许可](https://www.pikafish.com/list.html?lang=zh-CN) · [皮卡鱼项目对个人非商业使用的说明](https://github.com/official-pikafish/Pikafish/discussions/134)
- 随包棋局识别模型是 TCHESS V2.0 发布的原始 ONNX 文件，元数据标注 Ultralytics YOLO11n、8.4.209 和 AGPL-3.0。仓库公开应用源码、构建脚本和同一份模型。上游未随模型提供训练检查点和训练图片。GPLv3 和 AGPLv3 第 13 条说明了两者的组合使用条件。[上游模型](https://github.com/sojourners/public-Xiangqi/blob/3f2bfa8373d171509987aaa91f9b6f38efa998f5/src/main/resources/model/yolov11.onnx) · [AGPLv3 全文](app/src/main/assets/licenses/Ultralytics-AGPL-3.0.txt) · [Ultralytics 源码与版本](https://github.com/ultralytics/ultralytics/tree/v8.4.209) · [Ultralytics 许可说明](https://www.ultralytics.com/license)
- 「原版默认」棋子使用 Android 系统字体。桌面版附带的 `chessman.ttf` 未提供单独的再分发授权，因此已从 0.2.4 中移除。
- ONNX Runtime 使用 MIT 许可。Android apksig 使用 Apache License 2.0。许可证和第三方声明保存在 `app/src/main/assets/licenses/`。[ONNX Runtime](https://github.com/microsoft/onnxruntime)
- 可用 SHA-256 核对文件。用户从皮卡鱼官方 2026-09-06 包中解压的 `pikafish.nnue` 为 `7d13d73569a9b571ba0eb20cf1596247bc2a42738967e61afef6482b231e900e`。内置识图模型 `yolov11.onnx` 为 `c7a75c66256b15c4274df62cead6b8b00c20e0a17999961b891dda511b2cda39`。
