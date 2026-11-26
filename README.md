<p align="center">
  <img src="assets/logo.png" alt="ClipRelay Logo" width="128" height="128" />
</p>

# ClipRelay

[官网与下载](https://cliprelay.zestybead3.chatgpt.site) · [版本发布](https://github.com/ffffhx/cliprelay/releases)

Mac、Windows 与 Android 手机在同一局域网内互传文本和截图的小工具。选中或截图即发，对方直接粘贴。

官网源码位于 `website/`，包含功能介绍、正式版下载及安装指引。站点通过 Sites 独立部署；向本仓库推送源码不会自动替换已上线的官网。

## Herdr 会话（Windows → Android，本地开发版）

Codex 会话的消息输入框支持常用斜杠命令候选：输入 `/` 可浏览列表，输入 `/per` 显示 `/permissions`「切换权限与审批方式」，也支持 `/model`、`/plan`、`/status` 等常用命令。点选候选只填写手机草稿，点蓝色「发送」才提交给电脑；上方 Enter 仍是直接发送到终端的按键，用于操作已经打开的菜单。候选列表限高并可滚动，跟随系统浅色／深色主题。

补全仅在当前 Codex 会话可输入时显示。完整命令、带参数的命令、普通消息及多行内容不会弹出候选；其他 Agent 不显示 Codex 命令。列表是手机端维护的常用命令提示，实际可用性由电脑上的 Codex CLI 版本和当前状态决定，仍可手动发送列表之外的完整命令。

Android 设备页中，打开已配对电脑的更多操作，选择「Herdr 会话」。手机直接访问电脑当前用户的 `herdr-core`：查看运行中的终端、接收增量输出、发送文字及 Enter / Esc / 方向键 / Ctrl+C。手机与桌面 Herdr 使用同一会话，返回、切到后台或断网不会停止电脑任务。

长按会话卡片可选择「删除会话」，终端页「⋯」菜单也提供相同入口。确认后关闭电脑上对应的本机终端及其中的 Agent，并移除该终端的画面与滚动记录；工作空间、项目文件及其他会话保留。请求核对服务实例、core 身份和终端创建时间，拒绝旧会话或别名误指向；删除结果不明时只刷新列表，不自动重发。电脑端服务和网络组件需一并更新；旧电脑端会提示升级。

会话按 Herdr 工作空间分组，以项目名作为大标题，另列 Agent 与会话名称；支持搜索和按等待输入、运行中筛选，无法判断的状态显示「状态未知」。点项目旁的「＋」可预选项目，底部「新建 Agent」可选择其他项目。Agent 选择器显示电脑已安装的常见 Agent 和 Herdr `programs.json` 中所有带 `run` 的配置；其他 CLI 可以按命令名搜索，只要在电脑当前用户的 PATH 中可调用即可选择，不受 Codex / Claude Code 名单限制。不在 PATH 中的程序可使用 Herdr 中配置的绝对路径。电脑只检查命令是否存在，发现过程不会运行这些 CLI；创建时重新解析并核对当前安装。会话名称可留空，创建后直接进入终端。手机只发送项目和目录中的 Agent ID，实际路径和参数由电脑解析。

提醒、新建 Agent、项目与 Agent 选择、会话操作、删除确认、文字大小及快捷键共用圆角底部面板。提醒按项目、任务、状态和时间分行，长内容自然增高；已读操作固定在底部。选择器支持搜索和空结果，CLI 扫描与创建使用统一加载状态，读取失败可以重试。创建按钮保持在键盘上方；项目路径单行中间省略，完整路径保留在可访问描述中。删除使用独立的危险操作配色。

创建请求先保存在手机，再由电脑持久记录请求标识；断线、丢失回执或服务重启后复用同一标识核对结果。已预留但结果不明的请求不会自动再次启动 Agent。界面跟随 ClipRelay 的系统浅色/深色主题；终端页顶部只保留一行项目名与菜单，字号、最新输出和连接详情收进菜单。底部保留 Esc、Ctrl、上下键、Enter 及原生输入框，移除 Tab；点终端可唤起手机键盘。Codex 当前光标行的空提示 `Ask Codex to do anything` 由原生输入框替代，已有电脑草稿仍按原内容显示；手机草稿点发送后提交。

电脑需要同时更新 ClipRelay 的 Windows 服务和网络组件，并以普通用户身份运行 Herdr。已验证 `herdr-core 0.1.17`，桥接要求 generation 1、framed 流和 `resize_notifications`；旧版本会提示更新。默认连接 `default` core，使用命名 core 时可在手机长按「Herdr」标题修改。自定义 `HC_SOCKET` 路径暂不支持。

通信沿用已配对设备的双向 TLS 和内外网路由，不启动视频串流，也不额外开放 Herdr 原始 RPC 端口。手机在解析电脑终端的字符、颜色与控制序列后，将文字按手机宽度重新排版，长消息和路径自动换行，仅纵向滚动；保留原始字符内容，宽表格及字符画也会折行。字号变化会重新排版，不改变电脑终端尺寸。文字与 ANSI 背景低对比时自动修正前景色，避免白底白字。文字和按键直接通过 Herdr API 发送。手机滑动只移动本地历史，不发送 Page Up / Page Down；默认新建 Codex 会话检测并启用 `--no-alt-screen`，保留连续终端历史。自定义启动参数保持原样，已在运行的旧全屏会话需要以原会话编号恢复到该模式。撤销配对会断开手机观察连接，原有电脑终端继续运行。丢失输入回执时先核对序号；连接服务重启或结果无法确认时不自动重发。

输入栏「＋」可为本机 Codex / Claude Code 会话从系统相册选择一张图片，显示可移除的缩略图；优先使用 Android Photo Picker（照片／影集），不支持时使用相册选图入口。点发送才通过现有加密剪贴板接口把图片传到电脑，然后向该会话发送粘贴和消息提交。图片会替换电脑剪贴板内容。只读取用户选中的图片，沿用图片传输的大小、像素和元数据处理限制；传输失败保留草稿，粘贴结果不明时停止后续提交。普通 Shell 和其他机器上的 Herdr 会话暂不使用此图片入口。

本轮范围为 Windows 后台与 Android 原生界面，未实现 iOS / Mac 接入、聊天卡片、任意文件附件或后台完成通知；尚未发布到自动更新通道。2026-11-03 已在真我 GT Neo5 SE 安装并验证项目创建及终端通信；初轮样式验收不足，后续按真实使用反馈修正了主题、留白、对齐、换行与文字对比度。上一版真机验证涵盖长中英文、无空格路径、Unicode、ANSI 白底白字、字号重排、后台恢复和输入法布局；无键盘时终端约占可用高度 81%。系统合成器截图（含真实键盘）、控件边界及报告保存在 `.tools/artifacts/acceptance/herdr-mobile-readability-20261103/`。后续图片、输入入口与 Codex 全屏滚动修改的验收单独记录在 `.tools/artifacts/acceptance/herdr-mobile-input-20261103/`，不沿用上一版测试结论。

2026-11-04 已将图片与输入修正版安装到同一台真机，3 项 `HerdrHostTest` 全部通过：终端输入与后台重连、手机宽度换行及对比度、Codex 图片识别与历史翻阅。实际系统选图和移除缩略图另经界面验证；测试图片中的数字由电脑 Codex 正确识别。滑动测试通过 Android 系统触摸事件验证上下两个方向，包含按住后拖动；同时修复空英文提示隐藏位置及长按吞掉滑动的问题。记录和实际屏幕截图见 `.tools/artifacts/acceptance/herdr-mobile-input-20261104/`；Claude Code 图片发送尚未单独实测。

Herdr、普通终端及其弹窗允许系统截屏。2026-11-04 已移除这些窗口的 `FLAG_SECURE`，并在安装版真机上直接截图验证；验收截图也不再临时改动窗口标记。记录见 `.tools/artifacts/acceptance/herdr-screenshot-20261104/`。

终端文字排版移至后台线程，合并连续样式，空轮询不再重建页面；进入会话会取消尚未完成的只读列表请求，有积压输出时立即继续读取。Codex 首次启动的点阵装饰及大段空白折叠为紧凑首屏，保留正文、已有草稿和对话中的字符图。会话列表使用 Herdr 自带的 Codex / Claude Code 图标，来源与许可随 APK 打包。

2026-11-04 的性能修正版在同一真机通过 4 项 `HerdrHostTest`，包含图片识别、上下拖动、后台重连和长记录渲染。相同长记录下，16 次界面线程追加与绘制的中位耗时从 188.8 ms 降至 10.3 ms，最慢样本从 200.5 ms 降至 25.7 ms；旧版随后发生无响应，新版通过测试。这是固定负载的界面线程测量，不代表网络加载耗时或完整帧率。相册选图、缩略图及移除已另行真机验证；记录见 `.tools/artifacts/acceptance/herdr-mobile-ux-20261104/`。

最终安装包另通过 2 项排版／性能回归（中位 13.6 ms，最慢 29.5 ms）及 9 项协议单元测试；两个 Agent 图标、手机创建 Codex 后的紧凑首屏已实机核对。验收过程中曾出现一次主页面焦点超时，最终版复测未重现，尚未确定该次超时的根因；未将其计作图标解析崩溃。测试会话和相册测试图已清理，共用的 Android 测试组件为同期其他验收保留。

后续按真实滑动反馈修复了更新时机：手指拖动和惯性滑动期间保留当前排版，结束后合并更新并保持阅读行；连续终端重绘短暂合并，避免展示清屏中间态。连接恢复并成功读取后清除残留的「正在重连」提示。该轮 5 项检查及曾采用的一次拖动一次翻页方案记录在 `.tools/artifacts/acceptance/herdr-scroll-reconnect-20261104/`。

随后彻底移除滑动触发翻页的映射，采用连续像素滚动；真机 5 项检查通过，包含拖动、惯性、历史边缘零按键输入、换行及渲染。独立真实 Codex 会话保留超过终端视口的全部 160 行输出，无需翻页键。garden-lab 经本地 `/status` 核对原会话编号后，以 `resume --no-alt-screen` 恢复同一对话；手机新建默认 Codex 会话也采用此模式。初次观察接入读取最近 300 行历史，连接期间本地保留最多 2000 行；这不是无限历史加载。证据见 `.tools/artifacts/acceptance/herdr-continuous-scroll-20261104/`。

手机 Codex 终端现将活动状态栏里的模型与推理档位固定在输入栏下方，移除同一状态栏里的目录与任务标题，正文中的路径继续保留。正文使用手机字体重新排版，识别桌面宽度造成的续行，保留段落、列表、代码缩进、表格和字符图；列表及命令说明的续行与正文对齐。ANSI 颜色通过调整明暗达到可读对比度，保留原有色相、加粗、下划线及等宽代码，运行耗时采用次要文字样式。该格式化只处理显示，不向原终端发送命令。验收与真机截图见 `.tools/artifacts/acceptance/herdr-mobile-typesetting-20261104/`。

本轮真机测试还定位到设备页退出时的焦点超时：Android 13 的 mDNS 回调持有生命周期锁执行 STUN／主机信息请求，导致界面线程的停止发现操作等待网络。回调现移到生命周期锁外，取消标记仍拦截后续回调；已经派发的回调可以完成。专项回归先复现阻塞，再验证停止操作及时返回、扫描资源回收及过期回调丢弃。

手机版快捷键栏提供 `Shift+←`。电脑端按终端实际协商的键盘模式编码输入，Kitty 模式优先于外层 ConPTY，并分别保存普通屏幕与备用屏幕的模式；发送回执表示文字与回车已送达，不表示 Agent 已开始回答。此变更需要同时更新 Android App 和 Windows 远控组件。

会话列表使用当前 Agent 状态识别运行在 PowerShell 等启动器中的 Codex、Claude Code、Grok，隐藏已退回普通 shell 的终端。真实任务标题优先于通用的「Codex」标签，次要信息显示项目、Agent 和会话编号；列表按待处理、运行中、未读、已完成及其他会话分组，组内最近状态更新优先。阅读排版应用于 Agent 会话，保留代码格式，工具输出样式不会延续到后续消息。

验证入口：`cd network; go test ./inputfocus`；`powershell.exe -NoProfile -ExecutionPolicy Bypass -File windows/tests/herdr.ps1 -Native`（需要本机安装 herdr-core，仅创建并清理独立测试 core）；Android `:app:testDebugUnitTest --tests com.cliprelay.app.HerdrTest --tests com.cliprelay.app.HerdrSessionsTest --tests com.limelight.herdr.HerdrTerminalFormatterTest`。只验证键盘链路可先运行 `herdr.ps1 -ArtifactDirectory <目录>`，再运行 `python windows/tests/herdr_input_native.py <目录>/herdr-tests.exe <目录>`：使用隔离 core 中的原生输入探针，不启动 Agent，不操作用户会话。`HerdrHostTest` 的真机测试须显式传入 `herdrHost=true`、`computerName` 和预先创建的 `cliprelay-mobile-check-…` 终端名；图片与滚动测试另传 `herdrImageCodex` 指定独立 Codex 测试会话，禁止对用户工作会话发送测试指令。设备操作使用 ProfilePilot 的受管入口。

## 2026-10-26 界面更新

### 2026-10-27 AI 控制接口（Windows 0.4.3）

主要入口为 ProfilePilot CLI 的 `ppilot remote`，应用安装时提供接收和连接后台。AI 可以列出和连接服务中的设备，不必先打开视频窗口，也无需注册 MCP；指令通过已有设备证书和加密控制通道交给目标电脑执行，沿用内外网自动路由。双方都需要新版 Windows ClipRelay，目标端开启「允许被连接」；控制端从 ProfilePilot 的同一 CLI 安装入口更新工具及 Agent 指引。本轮没有实现 Mac／Android 的 AI 被控接口。

- 浏览器：目标端安装 ProfilePilot CLI，日常 Chrome 通过对应 Profile 的连接扩展接入。可列出 Profile 和标签页、管理可修改的独立 Profile，以及读取 DOM、按元素引用点击和填写。新建 Profile 的普通启动不会自动开启 Agent 连接；目录中的 `automationReady` 和原因说明配置情况，实际连接还会检查控制权。
- Electron：在目标端 ProfilePilot「本地应用」登记目标应用并准备调试连接后，使用返回的 `local-app:` ID 控制。接口使用登记的 Gateway 逻辑端口；无需将原始调试端口暴露到公网。
- Windows：列出当前交互桌面的窗口，读取 UI Automation 控件及支持的操作，执行按钮、输入、选择、展开、滚动。必要时可返回窗口截图并使用远端键鼠输入。锁屏、系统安全桌面和高权限窗口不在普通用户执行器的可控范围内；自绘控件是否可读取取决于应用。截图使用目标窗口捕获，部分硬件渲染窗口可能无法正常成像。

CLI 流程为 `ppilot remote devices --json` → `connect <设备ID> --json` → 使用返回的 `--session <会话ID>` 调用 `profiles/apps/windows`、`browser/window observe` 和 `action --params-file` → `disconnect`。运行 `ppilot remote --help` 查看完整参数。每次动作携带最新观察版本；结果不确定时先检查状态，同一请求 ID 仅用于查询原操作回执。截图保存到控制端文件并返回路径，上传文件路径则属于被控电脑。

CLI 命令退出后，应用后台继续保留有独立凭据的会话；默认闲置 300 秒释放，连接时可指定 60–1800 秒的租约。后续命令续期，后台心跳不会无限延长闲置时间，主动 disconnect 立即释放。目标端显示「ClipRelay AI 正在控制」托盘标识，可停止 AI；用户交还控制后需新建已结束的 AI 会话，浏览器接管遵守 ProfilePilot 的 handoff/resume 协议。应用重启后旧 CLI 会话失效；后台失联后目标端租约在 60 秒后失效。进程异常退出时可能仍需在 ProfilePilot 结束残留任务。

可选 MCP 入口仍为 `ai.ps1`，适用于只接收 MCP 工具的客户端；其会话随 MCP 连接关闭而释放，不影响 CLI 租约。需要时将命令设为系统 `powershell.exe`，参数为 `-NoProfile -STA -ExecutionPolicy Bypass -File C:\Users\你的用户名\AppData\Local\ClipRelay\ai.ps1`。例如在 Codex 中手动添加（CLI 使用不需要执行）：

```powershell
codex mcp add cliprelay -- C:\Windows\System32\WindowsPowerShell\v1.0\powershell.exe -NoProfile -STA -ExecutionPolicy Bypass -File "$env:LOCALAPPDATA\ClipRelay\ai.ps1"
```

本机验证覆盖多个独立 CLI 进程及 MCP → 本地管道 → 双向 TLS → 普通桌面用户执行器 → Windows 控件的填写、点击、截图、撤权与重复请求防护；也验证 CLI 凭据隔离、跨命令续接、闲置过期及主动断开。已安装 ProfilePilot 的 Profile 创建／重命名／删除和已登记 Electron 的 DOM 读取也经过实测。浏览器完整输入流程及两台异地电脑的端到端操作需在相应设备和 Profile 可用时验证。相关入口为 `windows/tests/ai-cli-leases.test.cjs`、`windows/tests/ai-control.test.cjs`、`windows/tests/automation-native.ps1`、`windows/tests/automation-profilepilot.py` 和 `network/inputfocus/automation_integration_test.go`；CLI 实链路测试额外设置 `CLIPRELAY_AUTOMATION_TEST_CLI` 为打包的 `profilepilot-cli.cjs` 路径。

### 2026-10-27 添加设备、设备码与连接检测（Windows 开发版本）

远程控制页只显示已添加的电脑。「添加设备／添加电脑」扫描同一局域网中开启「允许被发现」的设备，选择添加后才进入列表。不同网络的电脑通过弹窗中的「输入设备码」配对，不再提供公共设备目录或按公开设备 ID 直接接入。

「设置 → 通用」显示本机固定的 8 位设备码。首次联网获取后保留，重启和配对不会改变设备码；用户可点击「更新设备码」并确认，旧码随即作废，尚未完成的配对请求需使用新码重试。更新不撤销已有授权、不重启连接通道，已配对设备和当前连接不受影响；中途断网或服务重启后会继续恢复同一次更新。「必须输入设备码」开关默认关闭；开启后，局域网的新设备也必须提供正确设备码。校验由被控端执行，缺码、错码、频繁尝试和开启限制前未校验的待配对请求均不能绕过。成功配对后保存设备证书和独立连接凭据，之后重连无需再输入码；设备码不写入控制端的已配对电脑记录。

「重新检测」只刷新已添加电脑的地址、恢复已配对的跨网络通道并检查远控协议响应，不添加扫描到的新设备，也不把离线电脑从列表移除。原有发送目标选择保持不变。连接底层继续自动选择直连／中转；被控电脑最多允许 8 个网络配对设备。关闭「允许被连接」会停止引擎并断开会话。

本次需要同时更新服务器 `cliprelay-pairing`、Windows 服务和桌面程序。服务器保留旧临时配对码接口用于兼容，同时拒绝旧公共目录直接接入。Mac 客户端共享设备码传输协议，但 Mac／Android 的界面和被控端设置仍使用各自已有入口；本次未做 Mac 真机验证。`network/deploy/update_directory.py` 提供服务器程序摘要校验、备份、健康检查与失败回退。

2026-10-27 已部署服务器并更新本机 Windows 安装，保留原有设备、身份和发送选择。验证覆盖固定设备码持久化、首次配对校验、已配对设备免重复输入、旧公共目录拒绝接入、Electron 界面及独立后台运行；已安装服务实测缺码／错码被拒绝、正确设备码可发起配对，临时请求随后撤销。两台异地电脑的实际画面与键鼠操作尚未实机验收。

Windows 主界面收敛为「剪切板」「远程控制」「设置」，支持浅色、深色和窄窗口。剪切板页的所有设备统一使用长条列表，每行可选择是否发送，保留快捷键与最近发送结果；「检测全链路连接」先刷新全部已添加设备的地址，再逐台检查剪贴板接收端并显示失败原因，检测范围和结果不受发送目标选择影响。剪贴板只通过快捷键发送，不提供编辑发送页。远程控制页只列出电脑，独立检查远控协议服务；「添加电脑」自动扫描同一局域网中运行 ClipRelay 且开启「允许被发现」的电脑，也支持手动输入地址。在此添加电脑不会自动选为剪切板发送目标。设置 → 通用的「允许被发现」开关控制本机的局域网广播，关闭后仍可主动扫描、通过已保存地址连接。点击「连接电脑」后在后台自动配对并启动控制窗口，连接进度、错误和取消入口直接显示在卡片上，不再打开第二个配置窗口。已移除「共享本机屏幕」入口及邀请接口。

应用内接收默认开启、配对自动处理，不再展示权限或加密开关。新连接默认不要求串流加密；底层配对协议仍保留必需的证书交换。系统级录屏、通知等授权仍由操作系统管理。Android 改为「设备」「设置」两页，接收历史在底部面板查看，保留全屏查看和复制。当前 Android 支持控制电脑，尚不支持作为被控手机。

界面联调：`powershell.exe -NoProfile -STA -ExecutionPolicy Bypass -File windows/tests/run-electron-live.ps1 -Mode renderer`；实际 PowerShell 后台联调使用 `-Mode native`。结果写入输出目录中的 `test-results/results.json`。Android 构建与单元测试使用 `:app:assembleDebug :app:testDebugUnitTest`。下方开发记录中的旧菜单名称和默认值以本节及当前源码为准。

- Windows 和 Mac 端使用 Electron。Windows 窗口由 HTML/CSS 复刻，剪贴板、热键、网络及后台服务继续调用原来的 PowerShell 5.1 / .NET 实现。
- Mac 将原 `init.lua` 的菜单、单目标发送、剪贴板恢复和发现逻辑迁入 Electron；首次启动导入原有 ClipRelay 设置。
- Android 端使用仓库维护的原生 APK，工程位于 `android-app/`，接收电脑发送的文本和截图。

## 工作原理

- 配对连接固定两端证书，使用双向 TLS 传输文本和图片。Windows 向 Android/Mac 的普通广播通过接收端长轮询 `/v1/relay` 完成；Android/Mac 主动发送使用 `/v1/clipboard`。
- 旧版兼容默认关闭。明确开启后才使用 HTTP `47632`（`/push`、`/push-image`）和旧版 mDNS 发现；Mac 的旧版 HTTP 只接收文本，配对连接可接收文本和 JPEG。
- Mac 按下 `Ctrl+Alt+G` 后，脚本模拟 `Cmd+C` 获取选中文本、恢复原剪贴板，再发送给对端。
- Windows 直接监听普通的 `Ctrl+C`：当前应用照常完成复制，ClipRelay 把新文本并行发送给所有启用的接收设备；若没有发生新复制，则发送剪贴板当前文本。
- Windows 按 `Ctrl+Alt+F12` 时，在内存中截取并编码所有显示器一次，再把同一份 JPEG 并行发送给所有启用设备；不打开截图界面、不写文件，也不改本机剪贴板。
- 对端收到后写入系统剪贴板并弹出通知，直接按 `Cmd+V` 或 `Ctrl+V` 即可粘贴。
- Windows 可维护最多 16 个广播目标；Mac 可保存 16 台配对电脑，每次选择一台收发。Android 在远控剪贴板面板中可主动收发，前台接收服务可接收配对广播。配对失败不会回退到旧版 HTTP。
- mDNS 声明包含随机设备 ID、显示名称、协议版本、平台、端口和认证状态，不包含访问密钥、剪贴板内容或历史记录。
- 原生 Android 默认使用“品牌 + 型号”作为发现名称（例如 `realme RMX5002` 或 `OnePlus PHK110`），并在 TXT 记录中分别声明 `brand` 和 `model`；设置页仍可覆盖成自定义名称。

## Mac 端

[下载 macOS 0.4.3](https://github.com/ffffhx/cliprelay/releases/tag/macos-v0.4.3)：提供 Apple Silicon（arm64）与 Intel（x64）完整功能包，要求 macOS 14.2 或更新版本。解压后将 `ClipRelay.app` 拖入「应用程序」。安装包使用 ad-hoc 签名，尚未完成 Apple Developer ID 签名和公证；首次打开受阻时，确认下载来源及 SHA-256，再按 [Apple 官方说明](https://support.apple.com/zh-cn/102445)在「隐私与安全性」中选择「仍要打开」。

本次按“先发布、后验收”发布：构建、原生剪贴板／登录项和包完整性检查通过后提供下载；实际视频／音频串流、用户 Mac 安装、系统授权及两台电脑端到端验收仍待完成。发布页附安装限制、构建记录、`SHA256SUMS` 与 `macos-update.json`；后者明确记录各架构的组件和验收状态。下方保留源码构建及历史开发记录。

在 macOS 上使用 Node.js 22.12 或更新版本、Xcode Command Line Tools 构建：

```bash
npm run setup:electron
npm run build:mac -- arm64  # Intel Mac 使用 x64
```

产物位于 `.tools/mac-electron/`，解压后将 `ClipRelay.app` 拖入「应用程序」，通过 Finder 打开。源码安装也可运行 `bash mac-bootstrap.sh`。

1. 首次切换时，先停用 Hammerspoon 配置中的 ClipRelay 并 Reload，释放监听端口和快捷键。保留原配置文件，Electron 会读取其中的标准配置常量，以及 `hs.settings` 保存的设备、密钥、设备 ID 和发现开关；不会修改其他 Hammerspoon 配置。
2. 为 ClipRelay 授予「辅助功能」权限（系统设置 → 隐私与安全性 → 辅助功能），用于 `Ctrl+Alt+G` 获取选中文本。
3. 菜单栏 `ClipRelay` →「配对电脑与安全收发…」，输入可访问的电脑 IP 或主机名，默认远控端口 `48789`。在电脑端打开待配对列表，核对与 Mac 相同的验证码后确认。配对时无需共享账户密码或复制私钥。
4. 选择已配对电脑。`Ctrl+Alt+G` 会发送选中文本并恢复旧的纯文本剪贴板；「发送当前剪贴板」可主动发送文本或 PNG 图片，失败会显示原因。
5. 电脑端添加本 Mac 为「配对加密」广播目标后，Mac 会自动接收该电脑的文本和 JPEG。Mac 不为此打开接收监听端口；暂停、切换或移除电脑会取消正在等待的连接。移除只清理本机记录，电脑端授权请在电脑的设备列表中撤销。
6. 只有需要连接旧客户端时，才明确选择「使用旧版目标收发（未加密）」并开启旧版兼容；旧版设备仍可通过扫描或手工地址选择。

新配置位于 `~/Library/Application Support/ClipRelay/config.json`；之后启动优先读取此文件。`peer`、`peerPort`、`peerToken`、`localPort` 和 `hotkey` 可用于手动配置，修改后重新打开 App。持续集成已验证双架构构建与下载产物；开发包尚未完成 Developer ID 签名或公证，本次按要求不做 Mac 真机安装、系统权限与串流验收。`init.lua` 保留为迁移对照与旧版回退文件。

Mac 配对身份和主机记录保存在 `~/Library/Application Support/ClipRelay/paired/state.json`。私钥使用 Electron 的系统密钥保护功能加密保存；钥匙串不可用时拒绝配对，不降级保存明文私钥。后续 TLS 连接在发出 HTTP 请求前核对电脑证书；证书改变会停止连接。接收日志只保存消息 ID、摘要和处理状态，最多 4096 条；写入时清理超过一小时的记录，回执丢失不会重新覆盖剪贴板。

包含被控端引擎与辅助组件的开发包提供菜单「允许其他设备连接这台 Mac…」，可启动、停止本机远程访问，并管理待确认请求和已配对设备。运行期间关闭设置窗口会保留后台服务；停止远程访问或退出 ClipRelay 会回收它启动的原生进程。新配对请求会触发后台提醒，菜单栏同时显示待确认数量；点击提醒打开当前请求列表，核对两端验证码并勾选确认后才能允许连接。「已配对设备」中的「撤销访问权限」会先停用设备、核对状态，再移除授权；未能确认撤销时会显示错误，已停用的设备不会自动恢复权限。

「打开 ClipRelay 时自动启动远程访问」默认关闭，只保存明确勾选的设置，下一次打开应用时生效。每次启动仍会检查屏幕录制与键鼠控制权限；权限不足时停止启动并显示状态。菜单「本机远程访问权限…」只读取权限，分别点击「前往授权」才请求对应权限；如果仍未授权，会打开相应的系统设置页，避免系统不再弹窗时没有后续入口。请开启 ClipRelay 的权限后返回重新检查；打开设置不代表已经允许。窗口关闭或应用退出会取消并回收尚未结束的权限命令，迟到的请求不会再打开设置；授权拒绝、超时和校验失败不会显示为已允许。引擎声明 `com.cliprelay.host-engine` 身份；[Intel 测试机上的完整应用屏幕授权提示](https://github.com/ffffhx/cliprelay/actions/runs/39020812312)已确认显示外层 ClipRelay，并可从提示进入含有 ClipRelay 条目的系统设置页；实际授权生效及用户安装环境仍待验收。

同一设置窗口提供独立开关「登录 Mac 后打开 ClipRelay」。应用启动和查看设置只读取系统登录项，明确勾选或取消才申请更改；此开关不修改下方的远程访问自动启动设置。设置后回读系统状态，区分已开启、需要系统批准和无法确认；需要批准时提示前往「系统设置 → 通用 → 登录项与扩展」。在系统设置中关闭后，ClipRelay 不会自行重新开启。此功能需要打包的 Mac 应用；开发包的实际登录拉起与正式签名、公证仍需安装验收。

[Apple Silicon 与 Intel 原生登录项验收](https://github.com/ffffhx/cliprelay/actions/runs/38979143741)各通过 6 项系统检查，覆盖首次读取、明确开启、退出应用后保留、明确关闭、外部关闭后的状态更新及清理。54 项策略、界面状态和主进程检查覆盖系统待批准、设置失败、窗口权限及与远程访问自动启动的独立性。原生检查使用独立身份的临时测试应用，读取包内生产模块，未登记正式 ClipRelay 或更改用户安装；系统真实注销、重新登录和用户界面操作不在该结果范围内。源码哈希与下载回执已核对，见 `.tools/uu-parity/mac-login-startup-native.json`。

包含登录开关的 [Intel 完整开发包](https://github.com/ffffhx/cliprelay/actions/runs/38979145444)通过上述 6 项原生登录项检查，以及 6 项实际串流和 16 项 Electron 剪贴板检查，并保留原生终端、配对与生命周期回归。下载压缩包中的源码、程序哈希和各项回执已独立核对，应用提交为 `d099d99`，详细记录见 `.tools/uu-parity/mac-login-startup-artifacts.json`；尚未更新用户安装或公开发布。

Mac 被控端仍处于开发阶段。包内真实引擎与辅助组件的验收覆盖进程生命周期、证书配对、设备授权撤销、后台请求监测与启动设置持久化；通知回调测试不代表系统通知已经展示。Mac 被控端已接入下述文件传输、主动剪贴板读写、可选自动剪贴板同步和配对终端；语音和音频控制等能力仍待补齐，隐私屏进度见下文。

Mac 隐私屏的遮罩模块已接入正式辅助程序的私有入口，并通过[原生开发验收](https://github.com/ffffhx/cliprelay/actions/runs/38990019663)：ARM 和 Intel 各通过 8 项检查，覆盖透明准备、明确激活与停止、15 秒租约到期、控制管道断开、崩溃清理、错误进程与管道拒绝，以及父进程退出或崩溃但写管道仍被持有时的恢复。两种架构的父进程丢失恢复耗时约 0.1～0.3 秒；三平台各通过 9 项租约策略及竞态检查，回执中的 13 个源文件已逐一匹配提交 `2ee7e85`。这些私有进程检查不代表已通过配对隐私串流验收。详细记录见 `.tools/uu-parity/mac-privacy-worker-artifacts.json`。

Mac 采集底层已迁移到 ScreenCaptureKit。[两种架构的引擎验收](https://github.com/ffffhx/cliprelay/actions/runs/38989065909)各通过 51 项检查及 4 项真实画面检查，覆盖自有遮罩排除、采集实例隔离、静态桌面持续取图、撤罩恢复和 NV12/P010 颜色转换。包含该引擎及私有遮罩程序的 [Intel 完整应用](https://github.com/ffffhx/cliprelay/actions/runs/38990630486)通过 6 项实际串流、16 项 Electron 剪贴板、6 项登录启动和 8 项遮罩进程检查，并保留配对、终端、文件传输和唤醒回归；撤销当前设备后约 970 毫秒正常结束串流，另一台已授权设备仍可呈现画面。下载包中的源码、组件程序与回执已逐一核对，应用提交为 `2375879`，记录见 `.tools/uu-parity/mac-capture-artifacts.json`。这仍是开发产物，尚未更新用户安装或公开发布。

Mac 引擎进一步接入私有窗口过滤登记与恢复逻辑，[ARM、Intel 验收](https://github.com/ffffhx/cliprelay/actions/runs/38994396737)均通过：8 项过滤状态检查、4 项实际遮罩与采集画面检查、3 项 HTTPS 接口检查，并保留原有 51 项引擎检查及 4 项采集检查。登记核对进程出生时间、所属用户、父进程链和窗口身份；只有新过滤采集对应的新编码帧才能建立就绪状态，租约到期立即撤销继续开启的资格，确认原遮罩进程退出后才移除过滤。准备阶段不遮挡桌面、激活后远程采集排除遮罩，以及退出后重建采集均已实测。两份引擎产物各 157 个文件、50 个源码哈希已匹配提交 `9809fe2`，并通过应用端产物校验；记录见 `.tools/uu-parity/mac-privacy-filter-artifacts.json`。此项原生过滤验收不包含配对编码串流。

Mac 配对隐私服务现已接通：每次开启创建独立遮罩进程，通过固定地址与证书校验登记窗口，等待新过滤采集的编码帧后再激活；结束时先确认遮罩进程退出，再移除过滤。独立到期计时可中断阻塞请求，迟到的续期回执不能延长已失效的授权，关闭失败也不会报告恢复成功。[辅助组件验收](https://github.com/ffffhx/cliprelay/actions/runs/38997809837)在 Linux、Intel、ARM 各通过 21 组隐私回归；两份 Mac 产物各 181 个源码文件匹配提交 `983aee9`，并保留 38 项接口与 8 项原生遮罩进程检查。初始记录见 `.tools/uu-parity/mac-privacy-broker-first-artifacts.json`；加入内部诊断后的组件提交 `e6d2a80` 也通过同样验收，记录见 `.tools/uu-parity/mac-privacy-broker-artifacts.json`。

[Intel 完整应用验收](https://github.com/ffffhx/cliprelay/actions/runs/39002048338)现已通过 11 项串流与隐私检查：开启时确认新的过滤编码帧及本机遮罩，覆盖续期关闭、连续三轮开启和恢复、无后续请求时到期、旧租约拒绝、撤销配对恢复，以及独立软件解码器确认遮罩期间的真实画面内容。该画面检查已成为生成完整包前的强制门槛，保留正式 Qt 客户端的呈现与恢复要求。三轮重复开启及帧流确认约耗时 1.3～1.4 秒，撤销当前设备约 883 毫秒结束串流；均为 CI 本机环回测量。该包另保留 16 项 Electron 剪贴板、6 项登录启动及 8 项原生遮罩进程检查，下载包内源码、组件、测试程序哈希和回执已独立核对，应用提交 `47a8e3d`，记录见 `.tools/uu-parity/mac-privacy-pixel-full-app-x64.json`。首次完整包曾在开启时返回状态未确认，原因尚未确定，后续通过不能证明偶发问题已消除；实际界面和跨设备验收仍待完成，开发包尚未安装或公开发布。

[遮罩期间解码画面检查](https://github.com/ffffhx/cliprelay/actions/runs/39001465995)先在独立 Intel 组件验收中通过，随后纳入上述完整包：基准时本地与远端均为红色；开启遮罩后才把自有窗口改成绿色，本地中心采样为黑色，远端通过加密串流解码为绿色；关闭后改成蓝色，两端均为蓝色。三阶段对应递增的采集代次，遮罩阶段的解码帧晚于新过滤编码的首帧，排除了沿用旧画面的情况。原始提交 `b649b68` 的记录见 `.tools/uu-parity/mac-privacy-pixels-first-artifacts.json`；加入三轮恢复和测试程序来源校验后的[组件复验](https://github.com/ffffhx/cliprelay/actions/runs/39002045706)也通过，记录见 `.tools/uu-parity/mac-privacy-pixels-artifacts.json`。检查使用独立 H.264 软件解码器及自有色块的九个采样点，本地只读取未保存的 16×16 中心区域；这不代表正式 Qt 播放器像素、整个屏幕、多显示器、实体设备或公网体验已验收。

Mac 系统声音的[Intel、ARM 开发组件链路验收](https://github.com/ffffhx/cliprelay/actions/runs/39005396550)已通过：真实打包引擎采集隔离云端的自有测试音，经强制加密的本机串流传输，再由独立 Opus 接收器解码。静音、1000 Hz、1600 Hz、再静音四个阶段分别要求连续两组新的半秒采样匹配，音频解码错误为零；接收器关闭后释放串流，主机关闭后默认输入、输出设备、采样率和缓冲区大小保持原状，所有自有进程已回收。源码、原生测试程序及产物哈希核验记录见 `.tools/uu-parity/mac-audio-stream-39005396550.json`。

首次运行的无声现象已确认是云端运行器的系统声音授权弹窗尚未确认；测试通过正常系统弹窗完成这次隔离授权，随后沿用原有生产采集实现通过上述检查。此结果限于开发组件和独立解码器；完整 Electron 应用的权限归属、实际播放器输出、被控端静音恢复、麦克风回传与公网链路仍待验收。此前的[只读设备检查](https://github.com/ffffhx/cliprelay/actions/runs/39002782494)仅证明设备和接口可用，两类证据分别保留。

播放器已修正 SDL 音频入队失败仍返回成功的问题，使会话能够进入既有的播放器重建分支。[原生回归任务](https://github.com/ffffhx/cliprelay/actions/runs/39006823440)的 Linux 检查使用真实 SDL 虚拟输出设备及一次真实接口错误，同时复现原版漏报并通过修改后的 6 项检查，覆盖正常入队、空数据、积压丢弃、错误上报、资源释放及新建播放器后重新入队；回执和源码哈希已独立核对，记录见 `.tools/uu-parity/desktop-audio-regression.json`。这项检查不等于完整会话自动恢复、设备热插拔或实际扬声器播放已验收。

完整 Mac 应用已补入系统声音用途说明、首次授权提示及打包前的强制音频验收。[Intel 完整包复验](https://github.com/ffffhx/cliprelay/actions/runs/39007640850)通过 5 项真实系统声音链路检查，并保留 11 项串流与隐私、16 项剪贴板及 6 项登录启动检查。下载包内源码、原生组件、音频用途说明和测试回执均已独立核对，应用提交 `f03786b`，记录见 `.tools/uu-parity/mac-audio-full-app-x64.json`。音频测试从完整包启动主机组件，经加密串流送入独立 Opus 解码器；它不证明正式 Electron 界面的权限归属、Qt 播放器实际输出或物理扬声器效果。

[首次音频完整包任务](https://github.com/ffffhx/cliprelay/actions/runs/39006158426)曾在原有隐私屏检查中失败：回执剩余约 13 秒时，遮罩进程仅约 4.4 秒后便退出，因此未执行新音频检查。已补充内部恢复原因记录；上述复验中回执剩余 13.9 秒、约 14 秒后退出，原有超时、授权期限和验收要求保持不变。此次未复现不能证明提前退出的原因已经消除。

用于播放器验收的[进程音频采样工具](https://github.com/ffffhx/cliprelay/actions/runs/39008257649)已在 Intel、ARM 各通过 3 项原生检查：两个自有进程同时播放时，私有 Core Audio Tap 只跟随指定进程的静音、1000 Hz、1600 Hz、再静音变化，排除另一进程持续的 1600 Hz 干扰；关闭后销毁采样资源，默认设备、采样率和缓冲区保持不变，子进程退出。原生采样分别为 44100 Hz 和 48000 Hz，测试不保存 PCM；源码、产物及回执核验记录见 `.tools/uu-parity/mac-audio-observer-artifacts.json`。

正式 Qt 输出已接入，但同机音频验收仍有隔离缺口。[Intel、ARM 受控实验](https://github.com/ffffhx/cliprelay/actions/runs/39010420208)均确认，私有 `CATapMuted` 不会把音源排除出主机的全局采集：静音前后收到的 1000 Hz 幅度几乎不变，音源自身停止后才恢复静音。两端均通过原有 5 项音频链路及 3 项采样工具检查，Qt 日志确认 CoreAudio 输出与音频首包；实际输出仍分别在 1600 Hz 和恢复静音阶段失败。[此前一次 Intel Qt 测量通过](https://github.com/ffffhx/cliprelay/actions/runs/39010012510)不能证明反馈隔离或异机音质，需要独立的主机和播放器音频环境继续验证。同轮 ARM 独立接收器无音频回调的问题本次未复现，原因仍保留待查。完整回执、源码与产物摘要已独立核对，见 `.tools/uu-parity/mac-audio-stream-39010420208.json` 和 `.tools/uu-parity/mac-audio-muted-recapture-both.json`；原有音质与静音阈值未放宽。

独立环境所需的[临时 CI 通道](https://github.com/ffffhx/cliprelay/actions/runs/39013008259)已通过跨机器验收：Linux、Intel Mac、ARM Mac 各通过 7 组带竞争检测的原生检查；两个独立 Linux 作业通过临时外网入口，以内层双向 TLS 认证传输 2 MiB TCP 数据和 0～65507 字节的六种 UDP 数据包，并校验内容、半关闭、未授权身份拒绝和退出清理。证书绑定、产物摘要、源码及回执已独立核对，所有子进程退出、主机活动连接归零，记录见 `.tools/uu-parity/audio-environment-bridge-artifacts.json`。该任务只验收测试通道；临时入口准备期间曾出现 DNS 和连接错误，后续可达，一次成功不证明该临时服务的稳定性。

[Intel](https://github.com/ffffhx/cliprelay/actions/runs/39014595709)和 [ARM 异机音频任务](https://github.com/ffffhx/cliprelay/actions/runs/39015054527)均已通过，每种架构使用两个独立 Mac 虚拟机：固定版本主机与正式 Qt 播放器正常配对，保留加密要求，实际输出依次满足静音、1000 Hz、1600 Hz、恢复静音的原有阈值，每阶段均有两次新采样和持续视频接收。退出后流会话归零，私有音频采样资源销毁，两端默认设备、采样率及缓冲区保持不变，每种架构的六个原生子进程全部正常退出；Intel 采样为 44100 Hz，ARM 为 48000 Hz。双方各通过一次精确匹配的测试机系统音频授权提示；管理端口不经临时通道转发，私钥和主机管理凭据留在所属作业。源码、组件固定版本、产物摘要、证书绑定和采样回执已独立核验，两种架构使用相同的关键测试源码与正式播放器，记录见 `.tools/uu-parity/mac-isolated-audio-both.json`。首次任务因临时域名解析失败未启动音频；现仅为该测试入口增加进程内 HTTPS 解析，保留域名 TLS 校验，不改系统 DNS。物理扬声器、正式 Electron 权限归属、完整会话自动恢复、ARM 视频实际呈现和生产公网质量仍未据此验收。

原生会话的音频错误恢复也已通过 [Intel](https://github.com/ffffhx/cliprelay/actions/runs/39024253049)和 [Apple Silicon](https://github.com/ffffhx/cliprelay/actions/runs/39024738947)异机验收。测试仅向自有 Qt 播放器进程加载辅助库，通过私有管道触发一次真实 SDL 无效设备入队错误；播放器和 SDL 文件保持原样，设备关闭与重建由正式 Session 执行。两种架构均在同一进程、同一配对连接中观察到旧设备关闭、新设备打开及成功入队，随后 1000 Hz、1600 Hz、静音各有两次新采样通过原有阈值，视频接收持续。两次实测从错误到重新成功入队分别为 978 毫秒、325 毫秒，不是所有故障的恢复时延保证。原有四阶段音频检查与退出清理同时通过，合计十二个原生子进程正常退出；源码、固定组件、产物摘要和回执已独立核对，校验器另拒绝了十八种无效证据，记录见 `.tools/uu-parity/mac-audio-session-recovery-both.json`。本项使用受控错误注入，仍不代表设备热插拔、完整 Electron 权限及钥匙串、物理扬声器、被控端静音、麦克风回传或生产公网体验已验收。

Mac 被控端静音后台已通过 [Intel、Apple Silicon 原生验收](https://github.com/ffffhx/cliprelay/actions/runs/39027204388)：每种架构的 11 组原生/租约测试、12 组配对控制回归和 4 项正式工作进程检查全部通过，无跳过。后台只持有临时的私有全局 `CATapMuted`，不采集音频数据、不修改设备音量、硬件静音位或默认设备；停止后销毁自己的 Tap。测试确认启动、续期、停止、管道关闭、信号退出和 15 秒租约到期均正常清理；两种架构到期退出实测分别为约 15.038 秒、14.985 秒，与返回的剩余时间一致。配对接口仍要求唯一的当前串流和新鲜音频代次；引擎以 `system-tap` 明确报告 Mac 采集方式，桌面和 Android 使用相同限制。两版产物的 192 个源码文件、二进制及原始测试记录已独立核对，见 `.tools/uu-parity/mac-host-audio-native-39027204388.json`。该后台检查本身不代表完整界面或真实扬声器已验收。

随后 [Apple Silicon](https://github.com/ffffhx/cliprelay/actions/runs/39028269741)与 [Intel](https://github.com/ffffhx/cliprelay/actions/runs/39028274878)均通过静音异机串流验收：正式配对接口开启静音后，另一台 Mac 的正式 Qt 播放器仍连续通过 1000 Hz、1600 Hz、静音三个阶段；手动停止后继续收到新测试音，再次开启静音后退出串流，分别约 972 毫秒、1037 毫秒通过状态接口确认解除，此时原租约仍剩约 15 秒。两端默认设备、采样率和缓冲区不变，十二个直接原生子进程正常退出，两名静音工作进程也确认退出。原有音质阈值、四阶段基线和一次真实 SDL 入队错误恢复检查全部保留。源码、固定组件、产物摘要和原始回执已独立核对，校验器另拒绝了 25 种无效证据；首次测试误把停止确认当作能力状态的失败记录也予以保留，汇总见 `.tools/uu-parity/mac-host-mute-both.json`。这些时间是本次状态接口观测值，不是恢复时延保证；完整控制界面、正式应用权限及钥匙串、真实扬声器、设备热插拔、异常杀进程和生产公网质量仍待验收。

完整 Mac 开发包已通过另行执行的 [4 项界面与退出验收](https://github.com/ffffhx/cliprelay/actions/runs/39019310219)：经系统正常独立启动，从原生菜单打开正式主机窗口，通过界面读取屏幕录制及键鼠权限，正常退出并清理测试配置。此次修复了打开窗口后退出仍残留进程的问题：等待主机和权限组件清理完成后，在下一轮事件循环重试退出，避免重入尚未结束的取消事件。新回归测试在旧代码上失败，修正后相关 41 项测试通过；[完整包构建](https://github.com/ffffhx/cliprelay/actions/runs/39018206671)同时保留原有音视频、隐私、剪贴板和登录启动验收。最终界面测试未修改应用包、入口或标识，未强制终止进程；源码、产物与回执已独立核验，记录见 `.tools/uu-parity/mac-app-ui-39019310219.json` 和 `.tools/uu-parity/mac-quit-full-app-x64.json`。本轮只读取权限状态，未验收正式授权、钥匙串、完整应用音频或物理 Mac。

权限请求返回未允许、系统未再弹窗时，「前往授权」现会打开对应的系统设置页；取消、关闭窗口和退出后的迟到请求不会再打开设置，打开失败会显示手动操作说明。相关 42 项回归检查通过；[修正后的完整包](https://github.com/ffffhx/cliprelay/actions/runs/39021464747)保留原有音频、串流与隐私、剪贴板、登录启动验收。[屏幕录制设置](https://github.com/ffffhx/cliprelay/actions/runs/39022926180)与[键鼠控制设置](https://github.com/ffffhx/cliprelay/actions/runs/39022928391)各通过 5 项实际界面检查，确认正式按钮打开正确页面及 ClipRelay 条目，应用包保持一致并正常退出。两项进一步授权测试仍未通过：设置开关变化后应用仍读到未允许，键鼠路径明确出现测试机密码确认；不能据此宣称权限、钥匙串或完整应用音频已经验收。原始失败和一次已撤回的弹窗误判记录均保留，汇总见 `.tools/uu-parity/mac-permission-settings-navigation.json`。

Mac 远控会话使用原生 Metal 渲染，能力探测和软件解码回退也避免进入已触发虚拟 GPU 崩溃的 MoltenVK 路径。[Intel Mac 完整包验收](https://github.com/ffffhx/cliprelay/actions/runs/38975309199)通过 6 项实际串流场景：包内主机采集与编码、加密传输、Qt 播放器呈现 1280×720 画面、暂停输入后的显示重建与新画面确认、控制端退出清理，以及撤销当前设备后正常结束并保留另一台设备的连接能力。此次撤销约 822 毫秒完成；同一包另通过 16 项真实 Electron 剪贴板场景。下载包的源码、组件程序与测试回执均已核对，记录见 `.tools/uu-parity/mac-host-stream-artifacts.json`。验收对应应用提交 `60b1096` 和播放器提交 `0bc76ac`，不代表物理键鼠输入效果、两台真实电脑、公网体验、系统权限交互或钥匙串已验收。

Apple Silicon 的实际画面呈现仍未通过验收。当前 macOS 15／26 ARM 云机器在与 ClipRelay 无关的[独立 MetalKit 对照测试](https://github.com/ffffhx/cliprelay/actions/runs/38974945954)中，同样没有返回有效的画面呈现时间；窗口可见、应用激活和唤醒显示器后仍如此，Intel 对照则正常。串流失败后在同一 ARM 机器运行独立对照也复现这一限制。因此继续保留真实呈现与新画面确认要求，不把帧提交或 GPU 执行完成当作成功显示，也不据此判断实体 Apple Silicon Mac 的行为。开发包尚未替换用户安装或公开发布。

开发分支会向桌面和 Android 连接端反馈配对被拒绝、取消或过期，并清理相应的原生等待请求；底层拒绝先于状态轮询返回时，也会核对本次请求的原因。原生配对使用独立标识并绑定客户端证书，旧请求不能进入下一次配对，也不能取消新请求。允许请求后仍须完成 PIN、证书及私钥证明；清理未完成请求不会删除已有授权。Windows 关闭服务前会先通过受保护的本地管道停止新配对、等待有时限的清理，再结束后台进程。旧版主机继续使用原有握手。

[Windows 安装包验收](https://github.com/ffffhx/cliprelay/actions/runs/38899519425)通过 11 项实际安装后场景，两种架构的 [Mac 完整包验收](https://github.com/ffffhx/cliprelay/actions/runs/38900657460)各通过 9 项配对和生命周期场景，覆盖拒绝、取消、实际两分钟过期、迟到请求拒绝、证书保留和退出清理。[Android 构建](https://github.com/ffffhx/cliprelay/actions/runs/38900656075)执行通过 308 项 JVM 测试，其中 13 项覆盖配对反馈；4 项 Windows 专用互操作测试在 Linux 跳过，没有安装到手机。[同一 Windows 包的视频回归](https://github.com/ffffhx/cliprelay/actions/runs/38901360390)收到真实加密 H264 帧，撤销当前设备后约 1.18 秒收到正常结束通知，另一台已授权设备随后在同一引擎重新收流。未验证解码显示、Mac 视频或真机界面。详细记录见 `.tools/uu-parity/native-pairing-cleanup-artifacts.json`。

异常情况下的配对回收已补充验证：原生引擎每秒检查超时请求，停止服务时先结束并等待回收线程退出。[Windows 安装包验收](https://github.com/ffffhx/cliprelay/actions/runs/38905634944)通过 12 项实际安装后场景；强制结束配对辅助进程，使其无法发出清理请求后，旧请求约 120.7 秒自动结束，辅助进程自动恢复，引擎和已有两台设备的授权保持正常。两种架构的 [Mac 完整包验收](https://github.com/ffffhx/cliprelay/actions/runs/38906130091)各通过 10 项配对与生命周期场景；无人负责清理的原生请求约 120.4–120.6 秒自动结束。等待期间未调用配对接口触发清理，迟到请求均被拒绝。三个架构各通过 22 项原生配对测试，其中新增 4 项覆盖独立过期和回收线程停止。这些结果来自临时 CI 环境，尚不代表真机界面、Mac 视频或所有网络故障都已验收；详细记录见 `.tools/uu-parity/autonomous-pairing-expiry-artifacts.json`。

同一新 Windows 包的[视频回归](https://github.com/ffffhx/cliprelay/actions/runs/38907981595)也已通过：先收到 3 帧真实加密 H264 数据，撤销当前设备后约 1.18 秒收到正常结束通知，另一台已授权设备随后在同一引擎收到 4 帧。测试没有解码显示、注入键鼠或验证音频；记录见 `.tools/uu-parity/autonomous-pairing-expiry-stream-artifacts.json`。

Windows 设备授权管理现在统一检查整次操作的 15 秒预算，每次原生请求最多使用 3 秒，并在接受响应前再次检查截止时间，避免迟到确认被误报为撤销成功。[新版完整包验收](https://github.com/ffffhx/cliprelay/actions/runs/38913109320)通过 13 项真实 TLS 测试和 12 项实际安装后场景；测试覆盖慢响应、响应丢失和迟到确认，并检查不重复执行撤销写操作、不影响另一台已授权设备。连续慢响应在约 15.03 秒触发超时，最后一次读取只获得剩余约 1.49 秒预算。这些故障在使用生产策略与传输代码的独立测试进程中注入；不代表能强行中断任意本地文件 I/O 或系统调度延迟。

同一新版包的[真实视频回归](https://github.com/ffffhx/cliprelay/actions/runs/38915694372)收到 5 帧加密 H264 数据，撤销当前设备后约 1.21 秒收到正常结束通知；另一台已授权设备随后在同一引擎收到 3 帧。未覆盖解码显示或音频。首轮完整流程中的音频互通测试曾间歇性失败，后续本地和独立 Windows CI 各 100 次运行均未复现，完整流程本次也通过；根因仍未确认，已保留有界请求诊断，没有修改音频生产逻辑或放宽断言。完整记录见 `.tools/uu-parity/revocation-budget-artifacts.json`。

Mac 被控端现支持浏览个人目录、新建文件夹、上传、下载、暂停、继续和取消，复用已有设备证书与双向 TLS。传输按 256 KiB 分块并校验完整文件；丢失确认或文件工作进程崩溃后，可以手动继续原任务。上传与下载都保留目标位置原有的同名文件，自动选择新名称。记录绑定发起设备的证书，其他已配对设备也不能查询或取消它的任务；已撤权设备在原有连接上发起的新请求同样被拒绝。

文件操作使用已打开的目录句柄限制路径，拒绝链接、特殊文件及跨文件系统路径；应用身份目录与传输暂存文件不通过文件浏览接口提供。文件工作进程由辅助组件拥有，关闭远程访问时回收；父进程消失时即使有其他进程保留输入管道，工作进程也会退出。新版包只在远程访问启动成功后显示文件传输可用，旧组件仍显示缺少此能力。

[原生文件组件验收](https://github.com/ffffhx/cliprelay/actions/runs/38924243260)与 [Mac 两种架构完整包验收](https://github.com/ffffhx/cliprelay/actions/runs/38925478361)均通过。每个架构的 17 项组件场景包含实际桌面控制器、固定证书 TLS、上传丢回执、强杀工作进程后续传、下载校验、同名保护、设备身份隔离、撤权与进程清理；完整 App 从包内加载对应程序和 JavaScript 再执行这些检查。已下载并核对两个完整包及各自 99 个组件源码文件；大小写不同的同目录文件由 Linux 原生测试覆盖。[Windows 完整包回归](https://github.com/ffffhx/cliprelay/actions/runs/38923806676)也已通过，核验 744 个文件及 12 项安装后场景。详细记录见 `.tools/uu-parity/mac-host-files-artifacts.json`。这些是临时 CI 环境中的程序与文件传输验收；真实文件选择器、Mac 系统目录权限、手机保存目录和公网传输尚待验收，未替换本机安装或正式发布。

Mac 被控端现支持已配对设备主动发送和读取文本、PNG 剪贴板，复用设备证书与双向 TLS；Android 的发送图片入口也接入同一原生组件。文本最多 1 MiB，图片最多 8 MiB、单边 4096 且不超过 600 万像素。PNG 在写入前完整解码校验；读取仅处理明确的文字与图片格式，不通过文件 URL 加载本地文件。每次请求均核对授权，读取后再次检查；已撤权设备不能继续使用原有 TLS 连接读取。

剪贴板组件按需启动，随远程访问停止或父进程消失而退出。它在当前进程内保留最近 256 次写入的设备身份与摘要，同一次写入丢失回执后重试，不覆盖用户随后复制的新内容；进程重启后不保留这份记录。界面仅在组件已验证并启动成功后显示此能力。macOS 可能要求在被控电脑上确认粘贴权限；拒绝、重新授权、锁屏及切换登录用户的实际系统行为仍待验收，当前锁屏检测还依赖系统会话字典中的非公开状态字段。Windows 与 Mac 桌面客户端的连接期间自动同步见下文。

[原生剪贴板组件验收](https://github.com/ffffhx/cliprelay/actions/runs/38929862119)和 [Mac 两种架构完整包验收](https://github.com/ffffhx/cliprelay/actions/runs/38930748493)均通过：每个架构执行 24 项组件场景，包含实际系统剪贴板文本与图片、生产桌面传输代码、重复发送保护、撤权、工作进程崩溃恢复及退出清理，并保留文件传输与配对测试。完整 App 从包内加载程序及客户端代码执行相同检查；下载产物的源码、程序哈希和验收记录已核对。[Windows 完整包回归](https://github.com/ffffhx/cliprelay/actions/runs/38929640142)也通过。详细记录见 `.tools/uu-parity/mac-host-clipboard-artifacts.json`。测试使用临时 CI 机器上的合成内容；没有操作开发电脑的真实剪贴板、接管界面或手机，也未替换本机安装或正式发布。

桌面剪贴板已适配 Electron 44 的异步 `ClipboardItem` / `Blob` 接口，修复旧 `readImage`、`writeImage`、`availableFormats` 调用，以及把 `readText()` 返回值当作字符串的问题。修复覆盖配对发送、文本与图片接收、Mac 选区发送及旧版接收、终端复制粘贴；写入完成后才确认接收。等待期间切换目标、关闭窗口或取消请求会使相关后续操作停止。

Windows 与 Mac 的原生主机新增版本观察：剪贴板没有变化时只返回版本；条件写入拒绝过期版本，同一成功请求丢失回执后重试不再覆盖内容。工作进程重启会生成新的版本标识。Windows 在剪贴板锁内比较版本并写入；Mac 在写入前检查 `changeCount`，但 AppKit 没有原子比较替换接口，仍存在系统并发写入的短暂竞态。这些接口已接入下述桌面自动同步。Electron 本机剪贴板同样没有经过验证的原子比较写入接口；写入前后检查能够拒绝已观察到的变化，不能保证消除所有系统并发写入竞态。

[Windows 完整包](https://github.com/ffffhx/cliprelay/actions/runs/38936761049)通过 9 项真实 Electron 剪贴板场景及原生条件写入、独立安装和配对回归；[Mac 两种架构完整包](https://github.com/ffffhx/cliprelay/actions/runs/38937062659)各通过 10 项真实 Electron 场景，并从包内执行 24 项主机组件场景。[原生主机组件](https://github.com/ffffhx/cliprelay/actions/runs/38936327208)另验证条件写入、迟到请求、丢失回执、撤权和进程重启。已核对下载包源码、程序哈希和真实 Electron 记录；详细证据见 `.tools/uu-parity/async-clipboard-artifacts.json`。这些检查使用临时 CI 环境的合成内容，未进行真实用户桌面操作、权限弹窗验收、本机安装替换或正式发布。

Windows 与 Mac 桌面控制端现支持按电脑开启双向剪贴板自动同步。在“配对电脑”页面勾选“与这台电脑自动同步剪贴板”，设置会为该配对电脑保存，默认关闭，重新配对后需重新开启。只在当前远控会话有新鲜画面、输入未暂停时同步新复制的文字与 PNG；开启、重连、解锁或恢复后先记录两端已有内容，不用旧内容覆盖另一端。文件、空剪贴板和清空操作不自动传播。暂停收发、断开、锁屏、休眠和退出时停止自动操作。

两端内容同时变化会提示冲突并暂停；无法确认一次远端写入是否成功时也暂停，不自动重发覆盖。可用“发送当前剪贴板”或“取回电脑剪贴板”选择所需内容，再点“继续同步”。取回按钮在自动同步关闭时仍可使用；等待期间切换电脑、关闭或刷新设置窗口、锁屏，或者本机又复制了内容，迟到的响应不会继续应用。图片按解码后的像素比较，避免 PNG 重新编码造成来回发送；应用收到的配对及旧版转发会重建同步基线。旧版主机不支持版本接口时提示更新，不降级为无条件自动写入。

[Windows 完整包验收](https://github.com/ffffhx/cliprelay/actions/runs/38941494389)通过 15 项真实 Electron 剪贴板场景；[Mac Apple Silicon 与 Intel 完整包验收](https://github.com/ffffhx/cliprelay/actions/runs/38942083768)各通过 16 项。新增检查包含原生主机组件与 Electron 双向交换透明 PNG、条件写入及迟到请求拒绝，以及生产同步控制器的基线、双向文字与图片、冲突恢复、锁屏取消和防止回传。Mac 每个完整包另保留 24 项原生主机组件场景，Windows 保留独立安装及配对回归。下载包源码、程序哈希与验收记录均已核对，见 `.tools/uu-parity/clipboard-sync-artifacts.json`。自动控制器测试使用真实系统剪贴板和受控的远端、会话状态；这些结果不等同于两台真实电脑串流中的整体验收。系统权限弹窗、真实锁屏、外网与用户界面验收仍单独跟踪，未替换本机安装或正式发布。

Mac 被控端的配置准备模块使用应用指定的私有目录，不改动 `HOME` 或已有 Sunshine 数据。配置、管理凭据和日志仅当前用户可读写；已有证书与配对记录保留，链接、过宽权限及损坏的身份记录会使准备失败。管理密码通过 Electron `safeStorage` 保存加密副本，钥匙串不可用时停止准备。应用打包验收会使用临时目录、测试加密提供者和包内真实引擎验证配置解析、日志写入与身份复用；这项检查不代表系统钥匙串或完整被控服务已经验收。

Mac 主动发送文本最多 1 MiB，PNG 最多 8 MiB、4096 × 4096 且不超过 600 万像素；接收 JPEG 最多 25 MiB、32768 单边且不超过 2400 万像素。配对电脑需可从 Mac 访问；开发分支已接入跨网配对界面与网络辅助组件，电脑控制电脑能力见后文。完整 Mac 被控端仍在开发中。

协议测试可运行 `node --test windows/tests/mac-pairing.test.cjs windows/tests/mac-paired-relay.test.cjs windows/tests/mac-controller.test.cjs windows/tests/mac-owned-window.test.cjs`（测试用 Go 生成临时证书）。`TestMacClientRealRelayAndDesktopWorker` 验证真实 Go mTLS 接口到 C# 模拟剪贴板 worker；`windows/tests/mac_sunshine_pairing.py` 在 Windows 上启动隔离 Sunshine 验证真实配对握手，关闭输入与托盘，退出时清理私钥和测试进程。这些测试不替代 macOS App 构建、钥匙串及系统剪贴板验收。

## Windows 端

支持 Windows 10/11 x64，安装包内含 Electron，后台继续使用系统自带的 Windows PowerShell 5.1。安装脚本会：

- 把客户端和配置写入 `%LOCALAPPDATA%\ClipRelay`；
- 注册当前用户登录自启；
- 为监听端口添加仅限“专用网络”的入站防火墙规则；
- 安装后立即启动，系统托盘出现 ClipRelay 图标即表示运行中；
- 左键点击托盘图标可打开深色“设备链路”控制台，查看并一键复制本机主机名（`.local`）或局域网 IP；
- 控制台集中显示本机监听状态、文本/截图快捷键及冲突状态、广播链路和最近一次传输结果；
- 左侧设备列表可直接开关每台目标，通过 `···` 编辑或移除设备；支持添加和扫描最多 16 个目标，名称、地址、端口和访问密钥独立配置；全部关闭时暂停发送，本机仍可接收；
- 支持修改本机监听端口、接收密钥、通知和开机自启，并可并行检测所有广播设备。

从完整离线包安装：解压整个 `ClipRelay-Windows-*.zip`，双击 `Install.cmd`。源码构建需要 Node.js 22.12 或更新版本、Go 1.26.7，以及已登录的 GitHub CLI。在同一个系统 PowerShell 5.1 会话中运行：

```powershell
npm run setup:electron
& .\scripts\resolve_windows_components.ps1 -OutputDirectory .tools\windows-components
& .\scripts\package_windows.ps1
```

`windows/components.json` 固定已验证的 Windows 播放器、桌面网络组件和修改版 Sunshine 构建。固定记录保留各组件的来源提交与构建编号。打包时从指定 Windows Release 提取这三个组件，先校验发行包 SHA-256，再校验引擎文件、播放器和网络清单及其文件摘要。已有本地组件时，可向打包脚本分别传入 `-ViewerArtifact`、`-NetworkArtifact` 和 `-EngineArtifact` 目录。

完整包包含桌面主控、被控服务、网络组件、许可和引擎修改源码。安装器先校验整包，再停止旧应用；缺文件或摘要不一致时不会继续安装。升级保留原配置中的设备身份、配对目标、端口、兼容开关及其他设置。可在解压目录中先运行只读校验：

```powershell
powershell.exe -NoProfile -STA -ExecutionPolicy Bypass -File .\ClipRelay-Windows\install.ps1 -ValidateOnly
```

不支持只下载一个 `install.ps1` 或从未打包的源码目录直接安装。`Windows Complete Package` 工作流在一次性 Windows 机器上构建并验收，产生检查记录和 ZIP，不发布更新。

完整包已通过 [Windows CI 实际安装验收](https://github.com/ffffhx/cliprelay/actions/runs/38712007226)：验证 SYSTEM 服务管道、安装命令退出后的 Electron/后台/监听存活、默认关闭旧版接收，以及 Electron 退出后的后台管道清理。该验收不包含真实硬件串流、用户界面操作或公网远控；尚未替换开发电脑上的正式安装。

添加防火墙规则时会出现一次 UAC 确认。安装后添加配对设备，或在两端明确开启旧版兼容，正常按 `Ctrl+C` 即会同时复制
到本机并广播；按 `Ctrl+Alt+F12` 会静默广播整个虚拟桌面的 JPEG 截图。接收的文本或
截图会进入剪贴板。

配置保存在 `%LOCALAPPDATA%\ClipRelay\config.json`。左键点击托盘图标，或右键选择
`设置 / 配置对方设备...`：在“这台电脑”中切换本机主机名 (`.local`) 与局域网 IPv4，点击 `复制` 后发给对方；
左侧列表始终显示所有已保存设备，开关决定该设备是否接收广播，停用后仍留在列表中。点击 `+ 添加` 可手动添加，点击 `扫描添加设备` 可发现局域网目标并合并到列表；通过每行的 `··· → 编辑设备 / 移除设备` 管理名称、地址、端口和密钥，修改立即保存。检测连接只探测已启用设备，不会修改任何剪贴板。
“检测全链路连接”会先在后台扫描局域网，按设备 ID 更新已有目标的 IP 和端口并自动保存，再检测连接；不会自动新增目标，也不会改动名称、密钥或启用状态。未发现的设备仍按已保存地址检测，扫描失败时也会回退到已保存地址。
文本和截图发送遇到连接失败或超时时，会在允许局域网发现的情况下扫描一次（约 1.8 秒）；仅当同一设备 ID 的地址或端口发生变化时，保存新地址并重试一次。已成功设备不重发，密钥/HTTP 错误不重试；未发现新地址则保留失败结果。自动恢复要求设备已通过扫描关联到真实设备 ID，不能仅凭相同名称识别手动添加的设备。
在设置中可修改“局域网发现名称”或关闭“允许局域网发现”；这两项变化会在保存后重启后台服务。
广播时单台设备离线不会阻止其他设备接收；界面会显示“全部送达”“部分送达”或“全部失败”，并保留逐设备结果。
如果修改监听端口，ClipRelay 会申请更新专用网络防火墙规则并自动重启；这一步可能出现 UAC 确认。
设备列表中某个目标的访问密钥，需要与该目标自己的“接收密钥”一致；主窗口的“本机接收密钥”只保护发往这台 Windows 电脑的请求。留空则兼容未启用认证的旧客户端。
卸载命令：

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass `
  -File "$env:LOCALAPPDATA\ClipRelay\uninstall.ps1"
```

如只想从仓库临时运行，先准备 Electron，再通过独立启动脚本拉起（不运行安装器）：

```powershell
npm run build:windows
powershell.exe -NoProfile -STA -ExecutionPolicy Bypass `
  -File .\windows\start.ps1 -OpenSettings -Peer 192.168.1.100
```

安装后的应用入口是 `%LOCALAPPDATA%\ClipRelay\desktop\ClipRelay.exe`；登录自启使用 `--background`。`start.ps1` 通过独立 helper 启动应用，终端退出后托盘和接收服务继续运行。Electron 与原后台通过随机命名管道通信；关闭设置窗口不退出后台，托盘「退出」会同时结束 Electron 与后台。

迁移回归：`npm run test:electron`；Windows 原生桥接和 HTML 交互测试分别运行 `windows/tests/run-electron-live.ps1`、`windows/tests/run-electron-live.ps1 -Mode renderer`（系统 PowerShell 5.1，`-STA`）。脚本独立启动隔离测试 App 并输出结果目录，最终查看其中 `test-results/results.json` 的 `complete: true`；截图也在该目录。测试配置使用独立端口，配置保存不会改动用户的开机快捷方式。

## Android 端（原生 APK）

Android 0.10.34 优化后台耗电：Android 13 及以下的设备发现只使用 Wi-Fi／以太网接口，离开电脑列表后关闭本次扫描的解析器和计时器；接收服务复用数据库连接，跳过不存在的旧版数据库。外网电脑状态在应用前台每约 3 秒更新，后台状态不变时逐步放缓到最多 30 秒；回到前台或网络变化会立即刷新，相同通知不再重复发布。配对确认、剪贴板长轮询和配对证书校验保持原有流程；后台电脑在线状态的显示可能有最多约 30 秒延迟。这些调整不改变画质、帧率或系统后台权限，实际续航收益仍需相同使用条件下对照测量。

停止接收时立即阻止后续投递，并在后台关闭 TLS 连接，避免 Android 因主线程执行网络关闭而导致应用退出。

原生工程位于 [`android-app/`](android-app/)，支持 Android 8.0 及以上版本。App 会运行一个
带常驻通知的前台接收服务，支持文本 `/push` 和截图 `/push-image`。收到内容后会：

- 将文本或截图写入手机系统剪贴板；
- 弹出可关闭内容预览的通知；
- 在 App 内保留最近 30 条文本与截图，点击进入无系统栏的沉浸式全屏，左右滑动切换；全屏图片支持 1×–5× 双指缩放与放大后拖动，拖到左右边缘后松手，再向外滑动可切换相邻的图片或文字；轻点内容可显示复制、关闭及横竖屏控制；
- 根据设置在手机重启或 App 更新后恢复接收。

文本全屏阅读默认渲染 Markdown，支持标题、列表、引用、表格、链接及带语法高亮的代码块。
预览保留原文中的单次换行，避免复制来的多行文字被合并为同一段连续文字。
独立段落间留一行空白；连续列表项紧凑排列，原文在列表项间留有空行时使用较大间距，嵌套列表分别判断。
预览字号旁可切换深色（黑底白字）和浅色（白底黑字），选择会保存，原文、Markdown、代码高亮和控制栏同步换色；设置页也可调整“预览暗黑模式”。
顶部可切换“查看原文 / Markdown 预览”，全文复制始终保留原始 Markdown；代码块支持横向滚动和“复制代码”。
轻点正文可显示或隐藏控制栏，字号调整、横竖屏和左右切换历史仍可使用。此功能渲染收到的文本，不涉及 `.md` 文件传输。
全屏控制栏直接覆盖正文，显示或隐藏时不改变正文位置。阅读期间收到新文本或图片时，会显示
“收到 N 条新内容 · 点击查看”，约 4.5 秒后收为“新内容 N”提示，直到点击查看或忽略；手动滑到新内容并停下时也会扣除对应提醒，全部看过后自动消失。不自动跳走当前阅读记录。

收到的图片可在历史卡片或全屏预览的控制栏点击“保存到相册”，原图会复制到 `Pictures/ClipRelay`，清空接收历史不会删除已保存的相册图片。Android 8–9 首次保存时需允许存储权限。
本次打开 App 期间，操作成功的内容会显示“已保存”或“已复制”，列表与全屏同步；切到后台或旋转屏幕保留状态，关闭 App 页面或结束进程后重新打开恢复默认文案。“已复制”仍可再次复制，“已保存”不重复写入相册。

### 使用 APK

1. 安装由 GitHub Actions 产出的 `ClipRelay-android-debug` APK，或按下节自行构建。
2. 手机与电脑连接同一个可信局域网，打开 App，点击“开始接收”。
3. 按系统提示允许“本地网络”和通知权限。部分厂商还需把 ClipRelay 的电池策略改为“不受限制”。
4. App 会显示 `192.168.x.x:47632` 一类地址，并在“允许局域网发现”开启时自动声明自己。在 Windows 托盘面板左侧点击“扫描添加设备”即可添加手机；扫描不到时仍可点击“+ 添加”手动填写 IP。
5. 在电脑正常按 `Ctrl+C` 可发送文本；按 `Ctrl+Alt+F12` 可发送所有显示器的截图。收到的内容会直接进入手机剪贴板。

访问密钥默认为空。若在 Android 启用，Windows 的对应广播设备也要填写相同密钥，发送请求会携带
`X-ClipRelay-Token: <密钥>`；缺失或错误的密钥会收到 `401`。

Android 0.10.11 起，可在接收设置中开启「调试时保持亮屏」（默认关闭）。接收服务运行时，只要系统的 USB 调试或 Wi-Fi 调试任一开启，就阻止自动息屏，包括未充电、切到其他 App 的情况；两项都关闭、关闭此选项或停止接收后恢复系统原有息屏规则，不修改原来的息屏时间。手动按电源键仍可锁屏。此功能依赖系统允许 App 读取调试开关，已在 Android 13 真机验证；部分较新系统可能限制读取。

### 本地构建

需要 JDK 17、Go 1.26.7、Android SDK Platform 37 和 NDK 29.0.14206865。远控客户端源码已内置于
`android-app/remote-engine/`，首次构建会同时编译原生解码/传输模块。在 Windows PowerShell 中：

```powershell
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
python scripts/build_network.py android
cd android-app
.\gradlew.bat lintDebug testDebugUnitTest assembleDebug
adb install -r .\app\build\outputs\apk\debug\app-debug.apk
```

可安装的 Debug APK 位于 `android-app/app/build/outputs/apk/debug/app-debug.apk`。正式分发时
请使用自己的 Android 签名密钥构建并签名 Release APK；不要把签名文件提交到仓库。

已有正式版的真机可使用相同签名的 QA 构建运行 Markdown 界面测试：配置本地签名后，执行
`./gradlew connectedQaAndroidTest -PcliprelayTestBuildType=qa`。测试覆盖预览/原文切换、字号、代码复制、
横向滚动与横屏，并在 App 的外部文件目录保存 `markdown-*-qa.png` 截图；测试结束后安装正式 Release 包。
手动验收文本见 [`android-app/markdown-preview-demo.md`](android-app/markdown-preview-demo.md)。

### App 自动更新

正式版会在启动时检查更新，接收服务运行期间每 24 小时再检查一次。发现新版后，App 会显示
更新说明并下载 APK；下载完成后需要按 Android 系统提示确认安装。安装包必须满足以下条件才会
交给系统安装器：

- `versionCode` 高于当前版本；
- 包名仍为 `com.cliprelay.app`；
- APK 签名与已安装版本一致；
- 文件 SHA-256 与发布清单一致。

更新源默认是腾讯云 HTTPS 服务，版本清单和 APK 都从腾讯云下载，手机无需连接 GitHub。部署说明见
[`deploy/README.md`](deploy/README.md)。推送 `android-app/`、正式发布工作流或版本脚本的改动到 `main`
后，`.github/workflows/android-release.yml` 会自动运行测试、构建签名 APK、创建
`android-v<versionName>` 标签，并发布 APK 与更新清单。无需手动修改版本号：如果当前版本不高于
已发布版本，工作流会递增补丁号和 `versionCode`，验证构建成功后将版本修改提交回 `main`；
手动指定的更高版本号会保留。没有未发布的 Android 改动时，重复运行不会产生新版本。
发布任务串行执行，并取最新 `main`；构建期间分支有新提交时不会强推覆盖，后续任务会处理最新代码。
随后 Android Cloud Sync 会同步文件到腾讯云，并校验线上版本和 APK 哈希；失败时可单独重跑同步工作流。
手工推送形如 `android-v0.6.0` 的标签或从 Actions 手动运行工作流仍可作为发布兜底。
仓库需要预先配置
`CLIPRELAY_KEYSTORE_BASE64`、`CLIPRELAY_STORE_PASSWORD`、`CLIPRELAY_KEY_ALIAS`、
`CLIPRELAY_KEY_PASSWORD` 四个 Actions Secrets；这些值必须始终对应首次正式安装使用的签名密钥。
手工标签必须等于 `android-v<versionName>`，且指向本次构建的提交，否则发布工作流会直接失败。

OPPO、realme 等带厂商后台管理的手机，还需要在 ClipRelay 的“耗电管理”中开启“允许应用自启动”
和“允许完全后台行为”。否则厂商系统可能拦截 `MY_PACKAGE_REPLACED`，导致 App 更新后要手动打开一次
才能恢复接收。标准 Android 设备不需要额外设置。

Android APK 当前支持接收电脑发送的文本和截图，尚未提供“手机 → 电脑”的发送功能。

## 配置项

Mac 配置位于 `init.lua` 顶部：

| 配置 | 默认值 | 说明 |
| --- | --- | --- |
| `DEFAULT_PEER` | `peer-mac.local` | 尚未扫描选择设备时使用的手动回退地址 |
| `LOCAL_PORT` | `47632` | 本机 HTTP 接收服务和 mDNS 声明端口 |
| `HOTKEY_MODS` / `HOTKEY_KEY` | `ctrl` `alt` + `g` | 全局热键，冲突可改 |

Mac 扫描选择的 `peer`、`peerPort`、`peerToken`，以及稳定的 `deviceId` 和发现开关保存在 Hammerspoon 的 `hs.settings` 中。

Windows 配置位于 `%LOCALAPPDATA%\ClipRelay\config.json`：

| 配置 | 默认值 | 说明 |
| --- | --- | --- |
| `peer` | 安装时的 `-Peer` | 兼容旧版本的首个启用目标地址；实际广播以 `peers` 为准 |
| `peers` | 从 `peer` 自动迁移 | 广播目标数组；手动项包含名称、地址、端口、访问密钥和启用状态，扫描项还会保存设备 ID、平台和认证状态 |
| `port` | `47632` | 本机接收服务端口 |
| `notifications` | `true` | 是否在收到文本时弹出系统气泡通知（设为 `false` 进入静默同步模式） |
| `accessToken` | 空 | 本机接收密钥；本机在非空时拒绝缺失或错误的 `X-ClipRelay-Token` |
| `deviceId` | 首次安装生成的 UUID | 用于扫描去重和排除本机，不随设备名称或 IP 改变 |
| `deviceName` | Windows 计算机名 | mDNS 中显示的发现名称 |
| `discoveryEnabled` | `true` | 是否通过 mDNS 向当前局域网声明本机 ClipRelay 服务 |

Windows 当前监听不带其他修饰键的 `Ctrl+C`。按键不会被 ClipRelay 拦截，前台应用
仍按原方式完成复制；剪贴板更新后发送新文本，等待约 300 毫秒仍未更新时发送剪贴板当前文本。
剪贴板为空或只有图片、文件等非文本内容时不发送。可以先点击网页的“复制”按钮，再在没有选中文本的位置按 `Ctrl+C` 发送；
若当前应用把 `Ctrl+C` 解释为复制整行等操作，则发送该操作产生的新文本。左键点击
托盘图标可打开设备链路控制台，配置广播设备、本机端口、本机接收密钥、开机自启和接收气泡通知（静默模式）；也可右键托盘图标快速切换通知状态或选择 `退出 ClipRelay`。
同一段文本在 1 秒内连续按普通 `Ctrl+C` 只发送一次；不同文本仍会立即逐条发送，发送失败也不会阻止下一次重试。
广播设备列表变化后，防抖签名也会随之变化；新增目标不会被上一条单设备发送记录误抑制。

截图快捷键固定为 `Ctrl+Alt+F12`。它会被注册为全局热键，不再传给前台应用。
ClipRelay 启动时会检测系统级热键冲突：
注册成功时托盘菜单显示“可用”；如果已被其他程序占用，托盘菜单显示冲突并弹出一次警告，
截图功能保持停用，但 `Ctrl+C` 文本同步和接收服务会继续运行。截图覆盖
整个 Windows 虚拟桌面（所有显示器），以质量 88 的 JPEG 在内存中只编码一次，再通过并行的 `/push-image`
请求广播；发送端不调用系统截图 UI、不写临时文件、不修改本机剪贴板，成功或失败也不会弹通知。
接收端会拒绝超过 25 MiB、格式错误或像素尺寸异常的图片。

## Windows 版本更新

首次安装可直接[下载 Windows v0.1.0 安装包](https://124-221-36-36.anyip.dev:8443/cliprelay/windows/ClipRelay-Windows-0.1.0.zip)，
解压整个文件夹后双击 `Install.cmd`。这个版本已经包含下面的更新提醒功能。

Windows 控制中心右下角和托盘菜单都有「版本更新」入口。客户端启动 10 秒后检查新版，
运行中每 15 分钟再检查一次；不要求朋友与你在同一局域网。发现新版后显示系统通知，
控制中心保留新版入口。同一版本只通知一次，更新通知可以单独关闭，不受剪贴板气泡开关影响。
系统专注模式可能隐藏气泡，仍可从控制中心查看。

更新窗口展示当前版本、新版本和本次更新说明，点击「下载新版」后在后台下载并校验 SHA-256
和文件大小。关闭更新窗口不会中断下载；下载完成后点击「打开下载位置」，解压 ZIP，再双击
`Install.cmd` 安装。设备列表、访问密钥、本机端口及开机启动选择会保留。
不会自动安装或在共享屏幕时强制重启。首次安装的朋友可在控制中心添加或扫描设备。

Windows 更新源：`https://124-221-36-36.anyip.dev:8443/cliprelay/windows/update.json`。
发布者修改 [`windows/version.json`](windows/version.json) 和
[`windows/release-notes.txt`](windows/release-notes.txt)，提交后运行 GitHub Actions 的
`Windows Release`，或者推送 `windows-vX.Y.Z` 标签，即可构建安装包、发布更新说明并同步到云端。
发布流程见 [`deploy/README.md`](deploy/README.md#Windows-发布)。
旧版 Windows 客户端没有更新检查功能，需要先安装一次带这个功能的版本。

## 远程桌面与屏幕共享

Windows 主界面和托盘统一从「远程桌面」进入：

- 「控制其他电脑」：连接已配对电脑，查看画面并操作键盘鼠标。
- 「允许设备连接」：开启本机远控，管理手机和电脑的配对及授权。
- 「共享本机屏幕 · 仅观看」：邀请局域网内的 Windows 电脑观看主屏幕，对方不能操作键鼠；可在此页、主界面的共享状态栏或托盘结束共享。

远控本身包含画面观看。仅观看共享保留由本机发起、对方接受的邀请流程，归入同一入口；打开入口不会自动开启远控或开始共享。

### 手机远程操作电脑

Windows 安装包内置远控引擎；Android APK 内置客户端。双方只需安装 ClipRelay，
不用单独安装 Sunshine、Moonlight 或 Tailscale，也不需要注册 Tailscale 账号。
内置外网连接优先尝试设备直连，无法直连时使用 ClipRelay 服务器中转；手机可以使用移动网络。

1. 电脑运行 ClipRelay 安装程序，允许安装 `ClipRelay Remote Desktop` 后台服务。
2. 打开电脑 ClipRelay 的「远程桌面 → 允许设备连接」，点击「开启远控」。首次安装默认关闭。
3. 手机和电脑连接同一局域网，手机首页点击「连接电脑」，电脑会自动出现在列表中，点选即可发起配对。
4. 核对手机和电脑显示的确认标识，在电脑「允许设备连接」中允许一次即可，不需要手填 IP 或 PIN。旧版电脑继续使用四位 PIN。
5. Android 0.10.17 起，点击「连接这台电脑」后直接进入画面，首次配对完成也会自动连接；已有串流时自动恢复，无需再打开连接选项或点击恢复串流。电脑有其他游戏串流时会恢复该串流，不会将其关闭。Android 0.10.13 起，横屏时如果桌面画面两侧留有足够宽的黑边，操作按钮会自动常驻在左右黑边中，无需收起或展开；按钮较多时可在侧栏内上下滑动，中央桌面画面保持原来的大小。侧栏避开屏幕缺口、系统栏与手机键盘。没有足够黑边时，仍可点右侧边缘的半透明「⋯」展开底部工具栏，小圆点可上下拖动并记住位置。
   工具栏中的「触控」可选择手机触控、直接点击或触控板，选择会保存到下次连接，也可在「画质与操控 → 触控方式」中修改。
   Android 0.10.19 起，展开工具栏点「返回电脑列表」（游戏模式在右上角菜单中），或使用系统返回，直接回到带「重新扫描」「其他添加方式」的电脑列表，不再弹出画中画小窗。返回时停止手机端画面接收并释放键鼠控制，电脑上的应用和会话保留；再次点击这台电脑即可恢复控制。键盘打开时，系统返回仍先收起键盘。

Android 0.10.12 / Windows 0.3.4 起，局域网发现同时使用 ClipRelay mDNS 和 UDP `47634` 查询，后者绑定 Wi-Fi / 有线网卡以兼容手机开启 VPN 的情况；只返回设备名和服务端口，不广播凭据。首次授权通过独立的 TLS `48792` 通道，两端确认标识绑定电脑证书、手机证书和随机数，电脑通过本机受保护的控制接口允许后才提交远控配对。等待两分钟自动过期，手机可以取消。配对证书立即保存，重启保留；重新发现按远控 UUID 合并地址并核对保存的证书，IP 变化不会新增重复电脑或重置配对。手动 IP 和外网配对码在「其他添加方式」中。

新版 Windows 配对界面需要勾选「两端确认标识一致」后才能允许请求，也可直接拒绝。操作绑定本次请求，已取消或被替换的旧请求不能继续批准；桌面和 Android 新连接端可收到拒绝反馈。新服务通过受保护的本机管道处理这些决定，停止使用旧版批准文件。[完整包与临时 Windows 安装验收](https://github.com/ffffhx/cliprelay/actions/runs/38882004035)已验证实际 SYSTEM 服务、原生证书握手、拒绝反馈及未授权证书拦截；下载包的 742 个文件和源码版本核验一致。记录见 `.tools/uu-parity/windows-host-pairing-artifacts.json`。

Windows 撤销授权会先停用设备并确认，再删除配对并确认；响应丢失后只读取实际状态，不自动重复修改或恢复授权。操作绑定当前引擎和设备身份，重启前的旧列表及重新配对前的旧身份不能继续用于撤销；部分完成时显示「已停用」并要求刷新。[两台设备的实际安装验收](https://github.com/ffffhx/cliprelay/actions/runs/38884453648)通过 10 项场景：被撤销设备的新连接和已建立的控制 TLS 连接均被拒绝，另一台仍可访问，重启后撤销保留。下载包的 743 个文件、148 个引擎文件和源码版本核验一致，记录见 `.tools/uu-parity/windows-host-revocation-artifacts.json`。该记录验证证书和控制连接；实际视频验收见下文。

实际视频撤销已通过[临时 Windows 安装验收](https://github.com/ffffhx/cliprelay/actions/runs/38893871348)：第一台设备收到加密 H.264 视频后，从 SYSTEM 服务撤销其授权，客户端在 1192 毫秒内正常结束，随后另一台仍获授权的设备在同一引擎进程收到新的视频串流。旧证书发起的远控请求返回未授权。验收使用固定版本的完整安装包，记录原生结束码 0，且未通过本地停止接收器或重启引擎来代替撤销。测试在 CI 虚拟显示器上进行，只统计压缩视频帧，不解码展示或保存画面；手机界面、实际硬件、两路同时串流及 Mac 视频仍需单独验证。记录见 `.tools/uu-parity/native-active-revocation-artifacts.json`。

Windows 服务对本机引擎的管理请求核对完整证书，限定操作和响应大小，拒绝代理及重定向，并对整个请求设置截止时间。即使引擎不断缓慢发送数据，也不能无限延长等待；修改请求丢失响应后不会自动重发。8 项实际 C# HTTPS 测试覆盖这些异常，[新版完整包](https://github.com/ffffhx/cliprelay/actions/runs/38885442103)重新通过 10 项安装版配对与撤销场景，[三平台回归](https://github.com/ffffhx/cliprelay/actions/runs/38886130534)通过。记录见 `.tools/uu-parity/windows-engine-admin-artifacts.json`；多次请求合计的撤销时限仍需单独做故障注入验收。

需要从外网连接时：电脑「远程桌面 → 允许设备连接 → 外网配对」开启内置通道并生成八位配对码；
手机「连接电脑 → 其他添加方式 → 用配对码添加」输入该码。核对两边显示的六位标识，在电脑允许这台手机，
待手机显示就绪后点击「连接电脑」。如果此前已在局域网完成配对，外网连接会沿用授权；仅通过外网首次配对时，仍需在电脑端输入手机显示的四位 PIN。
配对码五分钟有效、只能使用一次。之后打开电脑列表即自动恢复已启用的通道，并按电脑身份合并局域网和安全通道地址，不需要选择内外网模式。

Android 0.10.8 起，内置通道会自动重建异常退出的 UDP 转发端口，避免电脑仍显示在线但实时控制无法握手；恢复期间显示「正在恢复串流通道」。内置通道连接失败时提供重试提示，不再显示原引擎不适用的公网 47999 端口建议。
Android 0.10.6 起并行探测保存的地址，优先选局域网；内置通道已响应时，最多额外等待 400 毫秒争取更优先的路径，避免失效的旧地址拖住连接。每条路径仍核对电脑身份并使用已保存的配对证书。此选择发生在连接前；串流中换网可能仍需重新连接。
手机「暂停安全通道」会保留配对且仍可局域网直连；电脑可分别关闭外网连接、撤销外网配对或撤销远控授权。
手机可保存多台电脑的外网配对，各自建立独立的安全通道；在电脑列表中选择目标即可连接，无需重新输入配对码。升级会保留旧配对及原地址，添加新电脑失败或取消时不影响已有电脑。每台电脑仍最多允许八台手机。
在「连接电脑 → 其他添加方式 → 用配对码添加」进入外网电脑管理页，可继续添加其他电脑，并逐台暂停、恢复或移除。移除只删除这台手机保存的对应外网配对；其他电脑和局域网发现不受影响，电脑端仍可撤销远控授权。通知栏的「全部暂停」保留全部配对，之后可逐台恢复。每台电脑的设备凭据、网络状态目录及本地转发地址相互独立。
此版本内置外网通道用于手机远控；剪贴板同步和电脑之间的屏幕共享仍使用原有设备地址与访问密钥。

设备密钥保存在各端私有目录中，Android 的设备凭据由系统 Keystore 加密并排除备份。
配对与协调服务部署在现有腾讯云更新服务器上，设备之间使用 WireGuard 加密。
不同电脑的配对组由服务端访问规则隔离，电脑还会检查手机地址白名单；公网不开放远控管理接口。
中转会消耗服务器带宽，适合个人使用的容量需按实际串流码率规划；直连画面不经过服务器。

「手机触控」将手指操作作为真实触屏输入传给电脑：点按、单指滑动滚动、双指捏合缩放和长按菜单由电脑软件处理。
Android 0.10.28 起，手机和平板统一默认 1920×1080、60 FPS，默认使用「手机触控」。升级时原有 1280×720 / 1280×960 设置一次性调整为 1080P，其他分辨率及帧率保持原选择；之后手动选择较低分辨率仍会保存。已经明确选择的触控模式仍会保留。返回电脑列表后，右上角齿轮进入「画质与操控」，可更改分辨率和触控模式。两端共用同一套工具栏：两侧空白足够时显示侧栏，否则使用底部菜单；按钮按应用模式展示，已移除聊天工具栏中的「换行 ⇧Enter」。
手机触控默认发送原生触屏手势，使用 Windows 的圆形触点反馈。Android 0.10.31 起，识别到 Orca 前台应用时，双指张开／捏合转换为 Ctrl+=／Ctrl+- 调整当前终端字号，双指平移转换为滚轮。Orca 已修复无效鼠标坐标导致的 NaN 输入问题，当前开发版恢复终端与侧栏的原生单指触摸，停用此前的 Page Down / Page Up 自动翻页兼容；单指滑动、轻点和长按均交给目标应用处理。先点选目标终端；需要保留 Orca 默认缩放快捷键。双指手势经过防抖后锁定为缩放或滚动，抬起任一手指、加入第三指、切换应用或失去焦点即结束，不会把剩余手指变成点击，也不会持续按住 Ctrl。直接点击和触控板模式仍使用双指滚动。
Android 0.10.26 起，识别到 ChatGPT / Codex 前台应用时，单指滑动自动转成鼠标滚轮，兼容其禁止触屏滚动的会话侧边栏；滚动固定作用于手指起点，轻点左键、长按右键，滑动结束不会点击会话。双指在开始滚动前落下时仍发送原生捏合手势；已开始单指滚动后加入第二指会取消本次手势。其他应用保留原生触控。手势兼容根据电脑实际前台应用自动生效，不需要选择专用工具栏；旧电脑端没有应用识别时，可以通过「更多 → 触控方式」使用直接点击或触控板的双指滚动。需要拖拽会话排序或选字时可使用直接点击模式。
滚动、缩放和选字效果取决于软件的触屏支持，电脑界面不会变成手机版。「手机触控」点进可编辑输入框后会自动弹出手机键盘，点到普通按钮或只读区域后收起自动打开的键盘；手动收起后不会反复弹出。
自动键盘需要新版 Windows 端和 Android 端。自绘控件、部分游戏或旧版电脑端可能无法提供输入焦点，此时仍可从工具栏打开「手机键盘」。
Android 0.10.27 起，ChatGPT / Codex 的兼容触控在手机画面上显示跟手圆点，抬手后淡出；切换模式、切换应用或取消手势会立即清除。圆点由手机本地绘制，不接收点击，不会影响滚动落点，也不改变 Windows 的系统光标；原生触控和双指手势继续使用电脑端原有反馈。
Android 0.10.22 起，输入法反复修订语音识别或拼音候选时，临时文字和组合范围保留在手机端，确认文字后才转发到电脑，避免将每次识别的半句话重复追加。正常连续输入相同词句仍会逐次发送。
手机键盘同步光标和候选范围，并在批量编辑结束后更新输入法状态，修复豆包输入法英文联想逐字重复追加的问题；候选退格和连续输入相同单词仍正常保留。
如果手机连接了实体键盘，或 scrcpy 使用了键盘模拟，Android 可能禁止显示手机键盘。请在手机系统「实体键盘」设置中开启「使用屏幕键盘」。Android 0.10.5 同时修复了前台应用识别更新时取消刚刚点击后的键盘检测的问题；手动收起、切后台与断开连接仍会取消检测。
电脑通过 Windows UI Automation 核对轻点位置是否命中当前可编辑输入框，不读取文字、控件名称或密码。切换会话后自动获得焦点、点击空白处仍保留输入焦点，都不会自动弹出手机键盘；重新点击输入框才会唤起。此判断需要新版电脑端和手机端，旧版电脑端保留手动键盘入口。焦点通道使用现有远控配对证书进行双向 TLS 验证，撤销配对后立即停止访问。
拖动窗口、精确选字或操作老软件时可以切回「直接点击」「触控板」。不支持触屏输入的电脑会提示并切换为直接点击。
手机和平板查看电脑时，三指左右滑切换虚拟桌面，四指左右滑切换显示器：左滑到下一个，右滑到上一个，全部抬手后执行一次。显示器按「更多 → 显示器」中的列表顺序循环，等新画面显示后恢复输入；只有一块显示器时会提示。桌面切换通过已配对电脑的只读状态识别 Windows / macOS，分别发送系统默认的 Win+Ctrl+方向键 / Ctrl+方向键；需要电脑已创建多个桌面，旧主机无法识别系统时提示更新，不猜测快捷键。两个手势适用于手机触控、直接点击和触控板，游戏模式不启用。第三指落下时会取消已有触点，短滑、纵向滑动、取消或失焦不切换；直接点击和触控板仍保留三指轻点唤出键盘，手机触控不使用三指轻点。安卓系统的三指截屏可能拦截手势，可在设备设置中关闭该快捷手势。操作说明位于「更多 → 触控方式 → 操作说明」。

操作模式只保留「通用桌面」与「游戏模式」，通过「模式」按钮手动选择；默认进入通用桌面，旧的 ChatGPT / Orca 工具栏选择不再生效。切换电脑前台应用不会改变操作模式或游戏按键布局。后台应用识别仅用于触摸兼容和切换应用时释放输入，只传输预设应用标识，不读取或传输窗口标题、应用路径及内容，沿用远控配对加密通道。
通用桌面左侧依次为模式、手机键盘、虚拟键盘、语音输入、传图片；右侧依次为返回电脑列表、Enter、退格图标、Esc、Win、更多。复制、粘贴、全选、触控方式、撤销、重做、上下滚动、串流信息和断开连接统一放在「更多」中。画面两侧空间不足时，底部工具栏提供相同按钮。底部黑边能容纳整条工具栏时（例如平板显示 16:9 桌面），工具栏常驻展开并隐藏「收起」，不覆盖或缩小电脑画面；系统栏或键盘占用空间后重新判断。模式切换释放旧按键和触点，不会启动应用或向应用发送文字。

开发版侧栏、底部工具栏与「更多」中增加「自定义键」。可保存最多 12 个具名快捷键，选择 Ctrl / Alt / Shift / Win 与字母、数字、F1–F24、导航键等组合，并支持编辑、删除、上移和下移。配置保存在本机，供各台远程电脑共用；点按时先按修饰键，松开时先释放普通键，结束后不保持任何按键。游戏布局和 Orca / ChatGPT 控件继续独立使用。
「复制」操作的是电脑剪贴板。「更多」中的「粘贴：电脑」粘贴电脑当前剪贴板；「粘贴：手机」（平板显示「粘贴：平板」）读取点击时的本机剪贴板，先传送文字、链接或图片，电脑确认写入成功后自动粘贴。传输失败、取消或断线时不会继续粘贴电脑里的旧内容。滚动作用于电脑鼠标所在区域。

「虚拟键盘」以小型悬浮面板显示，拖动顶部「⠿ 拖动」即可移动，松手记住位置。横屏手机宽度约为可用画面的 65%，平板约为 50%；高度随屏幕调整，并保留最小按键高度。旋转、分屏或系统栏变化后面板保持在可见区域内，面板外仍可操作电脑画面。
面板提供字母、数字、Ctrl、Alt、Shift、Win、Tab、Enter、退格、空格与方向键；「功能」页包含 F1–F12、Esc、Delete、Insert、Home、End、Page Up/Down 和标点。先点亮修饰键，再点其他键发送组合（例如 Ctrl → C、Ctrl → Shift → Esc），也可点亮 Ctrl 后点击电脑画面中的链接。完成后自动松开，再点同一个修饰键可取消选择，长按修饰键则单独发送该键。
点击「×」或手机返回键关闭面板；「输入法」切换到系统输入法，适合输入中文。游戏模式可从右上角「⋯ → 虚拟键盘」打开，关闭后恢复游戏按键。失焦、断开、切换应用、旋转和关闭面板会清除未发送的组合键，键盘区域及拖动手势不会把触摸传给电脑画面。

Android 0.10.23 / Windows 0.3.5 新增侧边栏「语音输入」：先选中电脑输入框，点击按钮并允许手机麦克风权限，看到「请对着手机说话」后开始说话，点击「结束说话」由电脑豆包输入文字；不会自动按回车发送。使用的是手机麦克风，无需打开手机键盘，远离电脑也可使用。
电脑需要正在运行的豆包输入法，以及已启用的 Steam Streaming Microphone 或 VB-CABLE 虚拟声卡。ClipRelay 临时选择虚拟麦克风，结束后恢复原选择；不修改系统默认麦克风或音频格式。音频沿用现有远控配对的双向 TLS 通道，以 16 kHz 单声道 PCM 在内存中转发；识别由豆包处理，遵循豆包自身的联网与隐私设置。
每次最长约 3 分钟。切后台、断开、切换电脑窗口或 6 秒未收到声音数据时取消录音。豆包可能在说话过程中实时输入文字；取消会停止后续录音和输入，已经输入的文字仍保留。每次创建语音连接时，从当前运行的 Windows 豆包安装目录加载本地接口，检查 RPC 入口、设置方法、麦克风列表及配置结构，不再按版本号白名单拦截。接口兼容的新版可继续使用，缺少必要接口时提示需要电脑端适配。豆包会忽略模拟快捷键，因此无需修改快捷键。该接口不是公开 SDK，接口结构检查不能保证未来版本的命令语义不变；录音启动仍需通过实际状态检查，失败时取消并恢复麦克风。
开发验证：`windows/tests/voice-input.ps1` 检查版本兼容限制和麦克风恢复；`-AppMicrophoneRouting` 验证 Windows 为测试进程临时切换麦克风、读回和恢复，不录音；`-Live` 在专用测试输入框中用合成中文语音验证豆包转写与麦克风恢复，不录制真实麦克风。手机权限、生命周期与实际网络仍需真机验收。

开发版增加「电脑 · Typeless」：长按侧边栏的语音按钮，或进入「更多 → 语音输入方式」选择；侧边栏随即显示「Typeless」，再次点击开始，录音时点击「停止录音」结束。默认仍使用豆包。手机与 Windows 电脑端均需要包含此适配的新版本；独立的 Typeless 请求路径会让旧主机拒绝请求，不会误启动豆包。

先打开 Windows Typeless 并完成登录，将「设置 → 音频 → 麦克风」保持为 **自动检测**；在「听写」快捷键中保留 **Right Alt**，或添加只由左右 Ctrl、Alt、Shift 组成且未分配给其他功能的组合。设置方式见 [Typeless 官方设置说明](https://www.typeless.com/help/quickstart/settings)。电脑需要启用 Steam Streaming Microphone 或安装 VB-CABLE。手机录音期间，ClipRelay 临时修改 Windows 为 Typeless 保存的应用输入设备偏好，录音结束、取消或断线后恢复各用途原来的偏好；不会改系统默认麦克风、Typeless 设置文件或账号信息。切换前保存恢复记录，异常退出后在 Typeless 空闲时重试恢复；用户期间手动更改的输入偏好优先。直接在电脑使用 Typeless 仍使用原来的麦克风，两边交替使用无需手动切换，正在进行的电脑听写不会被手机抢占。已明确选用虚拟麦克风的配置也可使用，但这类手动选择会原样保留。

「电脑 · Typeless」始终在电脑上识别和输入；手机可以通过外网远程操作，但电脑必须开机且 ClipRelay 在线，它不是脱离电脑运行的手机本机 Typeless。音频沿用豆包方式的配对加密通道和三分钟上限，由 Typeless 按其自身设置处理。完成录音只输入文字，不自动按回车。

Typeless 适配依据 Windows 2.10.0.137 的设置结构与语音条控件，其他版本先拒绝启动，待验证控件后适配。启动使用已配置的快捷键，确认录音使用虚拟输入后才传输手机声音，并持续检查收音设备。结束和取消向无障碍树中已定位的按钮发送窗口消息，不移动鼠标或抢焦点。应用输入设备偏好使用已知 Windows AudioPolicy 接口，接口不兼容时拒绝切换。设置、控件不兼容、其他录音占用或启动未确认时返回错误，不自动改用其他识别方式。这不是 Typeless 公开 SDK；本机已通过合成中文转写、取消、音频断线和麦克风恢复测试，手机实机录音需单独验收。

开发版新增两种独立的手机语音方式：长按「语音输入」，或从「更多 → 语音输入方式」选择。本机识别使用 Android 12 及以上的 [公开本机识别接口](https://developer.android.com/reference/android/speech/SpeechRecognizer#createOnDeviceSpeechRecognizer(android.content.Context))，需要手机提供可用服务和对应语言模型；系统语音服务使用 Android 的公开识别接口，可能由其提供方联网处理。模式不会在失败时自动切换；原有电脑豆包入口与默认设置保留。手机识别最长 60 秒，最终结果先显示在手机上，可编辑后点「输入到电脑」，仅输入一段文字，不按回车。识别中的半句、重复或过期回调不会输入；后台、画中画、断线、显示切换或切换应用时取消。输入结果不保存为文件，失败后不自动重发。

输入能力验证：Android 256 项本地测试通过，包含 12 项语音状态与自定义键测试；4 项新增界面测试已编译，尚未运行。普通串流文本发送已改为标准 UTF-8 字节，避免 JNI Modified UTF-8 对非 BMP 字符的影响；语音确认路径同时检查底层队列返回值。`python android-app/tools/test_text_jni.py --java-home D:/jdk17` 使用原样生产 Java / JNI 方法与独立记录队列，验证中文、非 BMP 字符、零字符、长文本、返回码、空输入和原有调用入口，共 7 项通过。四种 Android ABI 构建和符号检查、QA、lint、签名通过；这些结果不代表真实手机语音、Android JNI 加载或远端显示已经验收。

先点选电脑上 Orca、ChatGPT 或其他支持图片粘贴的软件输入区，再点远控工具栏的「传图片」，会直接打开手机系统相册选择器。选好后通过现有配对加密通道上传，自动返回串流并执行一次 Ctrl+V，无需再次确认上传或手动粘贴，也不会自动按回车发送消息。取消选图会直接返回；上传失败可重试，不会触发粘贴。选择器仅授权选中的图片，不需要读取整个相册。支持手机可解码的常见图片，源文件上限 20 MB；大图适度缩小后转为 PNG，保留透明通道并去除源元数据，传输上限 8 MB。自动上传及粘贴需要 Windows 0.3.3、Android 0.10.10 或更高版本；选图期间暂停串流，电脑应用继续运行。

当前开发分支新增「更多 → 显示器」：通过配对通道列出、刷新和选择电脑上可采集的显示器，保留视频连接；切换时释放按住的按键和触控，等目标画面实际显示后恢复输入。自动键盘检测按当前显示器的物理坐标和画面黑边映射，拒绝过期串流或引擎重启前的请求。多台设备观看同一电脑时，切换会影响所有观看设备。需要配套的修改版串流引擎；现有安装尚未更新，实际多屏、热插拔与手机界面仍待验收。可识别已经安装且能采集的虚拟显示器，暂未提供虚拟显示驱动安装。源码补丁、构建与接口说明见 [engine/sunshine](engine/sunshine/README.md)。

当前开发分支新增「更多 → 隐私与锁屏」：手机前台远控时可遮住 Windows 电脑的显示器，本机按 `Ctrl + Alt + Shift + P` 恢复。仅允许当前唯一的已配对串流开启；退出、切后台、超时、配对撤销、显示器变化或引擎状态无法确认时恢复显示，恢复后需要用户再次开启。需要 Windows 10 2004 及以上、DWM 合成和配套修改版引擎。此功能是可由本机退出的桌面遮罩，不覆盖锁屏、UAC 等安全桌面，也不锁定本机键鼠。

当前开发分支新增电脑列表长按菜单「远程唤醒设置」。目标电脑在线且已配对时，读取 Windows 物理网卡、魔术包唤醒和电源设置；选择已连接的网卡，再选择目标局域网中另一台已配对、在线且运行新版 ClipRelay 的电脑作为助手。设置绑定两台电脑的配对证书，保存 30 天；目标离线后，从原「唤醒」菜单发送请求。手机可通过现有跨网通道联系助手，由助手向自己的局域网代发唤醒包。选择助手时需确认它确实在目标局域网；相同网段地址不代表一定属于同一个物理网络。没有助手时仍可明确选择「从当前手机发送」，通常需要手机在目标局域网。

`POST /v1/wake` 复用配对双向 TLS。助手只向当前已连接物理网卡的指定匹配网段广播固定的 102 字节魔术包，端口固定为 UDP 9，每个出口发三次；不接受任意目的地址、端口或命令。配对证书隔离请求回执，两分钟内相同请求不重复发送；每个客户端十秒最多一轮，全局每分钟最多六十轮。手机收到发送回执后最多等待一分钟，并通过目标电脑的固定证书再次读取状态，才显示「电脑已上线」。丢失回执、等待超时和硬件能力不明都有独立提示；退出页面会取消请求和等待，不后台自动重试。

网卡检测只读，不自动改 BIOS、电源设置、快速启动或网卡属性。配置已启用也不等于硬件唤醒已实测；[Windows 网卡电源管理定义](https://learn.microsoft.com/en-us/windows/win32/fwp/wmi/netadaptercimprov/msft-netadapterpowermanagementsettingdata)规定电源管理未启用时，其余设置可能没有定义，因此此类状态显示「待确认」。`windows/tests/wake.ps1` 验证检测逻辑；Go `TestWake*` 覆盖授权、局域网出口、重试、撤销和真实双向 TLS，UDP 内容测试只发往本机回环。Android `WakeStateTest` 覆盖协议、配置过期、证书绑定、取消及真实 Windows 检测输出；配置 `CLIPRELAY_WAKE_TEST_WORKER` 指向测试程序或完整服务程序即可运行跨进程检查。完整服务和 Android QA 包已构建，实际睡眠/关机唤醒、安装版 SYSTEM 服务和 Android 界面操作仍待验收。

`POST /v1/privacy` 使用双向 TLS，将操作绑定到配对证书、引擎实例、串流和随机租约；桌面用户 worker 独立计时，15 秒未续约即撤罩。遮罩使用 [WDA_EXCLUDEFROMCAPTURE](https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-setwindowdisplayaffinity)，不改变显示器电源、分辨率或音频。已通过生命周期、授权和恢复测试，以及生产遮罩在小型自有测试窗口上的真实 DXGI 捕获验证；正常退出与强制结束进程均移除遮罩。验证入口为 `windows/tests/privacy-screen.ps1`、`privacy_capture.py` 和 Go `TestPrivacy*`；捕获测试先用 LLVM-MinGW 编译 `privacy-capture.cpp`（`-D_WIN32_WINNT=0x0A00 -DWINVER=0x0A00 -ld3d11 -ldxgi -luser32 -lole32`），只读测试窗口内的一个像素。完整 Sunshine 编码串流、实际全屏/多屏与 Android 界面、SYSTEM 用户进程切换仍待验收；已安装服务未替换。被控端静音的实现和验收进度见下文。

同一菜单可独立开启「本次远程结束后锁屏」，默认关闭，仅绑定当前唯一的配对串流。`POST /v1/session-lock` 只接受 `status`、`arm` 和 `disarm`；手机不能直接提交锁屏，也不负责维持锁屏计时。电脑端每秒检查引擎，在持续空闲至少 1.5 秒后再次确认没有任何串流，再由桌面用户 worker 先移除隐私遮罩、后发起锁屏。短暂控制故障不表示会话结束；出现新串流、引擎重启、配对撤销、本机会话变化或持续无法确认状态会取消安排。切后台只恢复遮罩，已开启的结束锁屏安排继续由电脑端跟踪；服务或 worker 退出时不额外锁屏。

锁屏是一次性操作，回执丢失或用户解锁后都不重试。[LockWorkStation](https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-lockworkstation) 返回成功仅表示已发起，实际成功需收到本会话的 `WTS_SESSION_LOCK` 通知；没有通知会报告未确认。`windows/tests/session-lock.ps1` 用模拟工作站验证策略，Go `TestSessionLock*` 覆盖授权、撤销、引擎状态、断开判断和真实 worker 通信；测试没有实际锁定用户电脑。Windows 工作站锁定/解锁、完整 Sunshine 断开流程、Android 菜单及后台行为仍待实机验收。

被控端静音已接入桌面用户工作进程、配对控制接口 `/v1/audio-mute` 和手机“隐私与锁屏”菜单。菜单分别提供隐私屏、电脑扬声器静音、结束后锁屏，并显示当前状态；手机退出远程画面、后台或画中画时会请求恢复声音。接口只允许唯一的当前串流持有静音，并绑定音频采集代次；端点采集、音频未就绪或采集重建时拒绝开启或续期。断线、撤销配对、过期、工作进程失效、设备变化和本地手动调整会触发恢复；丢失响应后仍重试恢复，已取消的请求在两分钟重试窗口内不能重新开启。恢复记录存于桌面用户的 `%LOCALAPPDATA%\ClipRelay\audio-mute.json`，服务每分钟检查新出现的崩溃记录，未完成的恢复每 30 秒重试；工作进程自己还维持独立的 15 秒到期恢复。`windows/tests/audio-mute.ps1` 的 26 项场景、Go 的 11 组静音控制测试及 Android 的 221 项单元测试通过，QA 构建和检查通过。静音不修改音量或默认设备，并保留 Steam Streaming Microphone / VB-Audio 的语音输入通道。

修改版引擎的完整构建和加密串流音频测试已通过：已有、非默认的 Steam 虚拟扬声器上生成的测试音，经采集、Opus 编码、传输和解码后，静音前、静音中、恢复后的幅度均为 0.005031733，串流和音频采集代次不变，设备设置恢复一致。服务通过受信配置 `cliprelay_audio_exclude_pid` 指定自身 PID；引擎验证存活的父子关系和创建时间，排除服务及语音输入工作进程，避免回音。完整串流反例中，旧引擎会传回模拟语音输入的测试音，新引擎接收端测得为 0；普通应用的测试音仍正常传输。无声程序的独立采集也保持健康。复现入口为 `windows/tests/engine_control_test.py <engine目录> --stream-client <测试接收器> --audio-test <audio-loopback.exe> --audio-host-root`。测试未改变真实扬声器或保存原始音频。新采集使用 [Windows 按进程采集接口](https://learn.microsoft.com/en-us/samples/microsoft/windows-classic-samples/applicationloopbackaudio-sample/)（系统构建 20348 及以上），开发选项 `cliprelay_process_audio` 仍默认关闭，当前仅支持 48 kHz 双声道；其他情况保留原采集且不报告静音支持。真实声卡、SYSTEM 恢复、Android 实际操作和安装版整链路仍待验收，当前结果不代表这些项目已完成。

当前开发分支新增「更多 → 剪贴板同步」：在已配对电脑的远控中，主动发送手机剪贴板或取回电脑剪贴板，支持纯文本和图片；收到后手动粘贴，不自动向电脑应用发送按键，也不后台监听剪贴板。该入口使用双向 TLS 和保存的电脑证书，旧电脑端不支持时提示更新，不退回 HTTP。文字上限 1 MiB（UTF-8），图片转为 PNG 后上限 8 MiB、600 万像素；电脑桌面锁定时拒绝读取和写入。

接口为 `POST /v1/clipboard`，支持主动 `read` / `write`，以及用于桌面自动同步的 `observe` 和带 `expect` 版本条件的 `write`；写入的随机请求 ID 按配对证书隔离，进程内保存最近 256 次写入摘要，近期重复请求只确认而不再次覆盖剪贴板。每次请求以及读取结果返回前检查配对撤销。Windows 的剪贴板 worker 使用登录用户令牌和 STA 线程，stdin 关闭后退出，不保存剪贴板历史。`windows/tests/clipboard-exchange.ps1` 使用模拟剪贴板测试；将生成的 worker 路径传入 `CLIPRELAY_CLIPBOARD_TEST_WORKER` 后，Go 测试还会验证真实 C# 跨进程往返。手机实际 UI、SYSTEM 到用户进程和服务部署仍待验收。

开发分支也新增普通 Windows `Ctrl+C` / 截图的配对广播：先完成手机远控配对，在 Windows「添加接收设备」中选择已配对的手机，并在手机开启接收。该目标固定绑定配对证书，不依赖局域网 IP；通过现有双向 TLS 通道传输，失败不会转为 HTTP。发送状态需等手机处理完成并返回回执。文本 JSON 上限 1 MiB，JPEG 上限 25 MiB；屏幕预览翻页控制暂不支持此新目标。

手机主动长轮询 `POST /v1/relay`，不新增手机监听端口。Windows 常驻服务使用受保护的本地管道向内存队列发布，发送前校验管道所属进程；队列总容量 64 MiB，每台手机最多 16 条未完成消息，内容最迟五分钟清理。手机保存消息 ID、摘要及处理状态，回执丢失后不重复覆盖剪贴板；处理中崩溃或无法持久化结果会拒绝该条消息，需要用户重新发送。接收记录最多 4096 条，保留一小时。新增 `windows/tests/paired-relay.ps1`、`paired-targets.ps1` 和 Android `RelayDeliveryTest`；设置 `CLIPRELAY_RELAY_TEST_WORKER` 可运行 Go 到真实 C# 发送器的协议测试。此链路已做本地协议与构建验证，Electron 实际界面、Android 前台服务和安装后的 SYSTEM 服务仍待验收。Windows、Android 和 Mac 的旧版 HTTP 收发现已改为明确开启的兼容模式，升级时保留地址和密钥，但不会自动允许明文传输。Mac 加密配对客户端已接入相同的证书握手和广播回执协议，支持选择一台电脑收发；Mac App 打包、系统钥匙串与实际界面仍未在 macOS 验证。

当前开发分支新增「文件传输」：在电脑列表长按已配对的在线电脑，或在远控「更多」菜单中进入。可浏览电脑用户目录、桌面、文档和下载目录；上传时支持系统文件选择器多选，下载时先勾选多个文件，再选择手机保存目录。队列显示进度，支持暂停、继续和取消；应用进程退出后保留记录，重新打开后由用户点击继续。进入文件页面会暂时停止视频串流，返回后重新连接；文件队列通过独立前台服务运行。

文件通道复用远控的双向 TLS 身份，电脑在每次请求检查配对撤销，文件读写使用登录用户权限。分块和完整文件均校验 SHA-256；同名文件自动改名，不执行收到的文件。Windows 暂不支持链接、联接点和带重解析属性的云盘路径；Android 下载先存入应用私有临时文件，校验后发布到所选目录，因此手机需要临时文件及最终文件的空间，保存目录需支持重命名。后台服务超过系统时限会保存进度并暂停。此功能尚未发布，Android 设备和实际 Windows 服务验收仍待完成。

开发验证：`windows/tests/file-transfer.ps1` 运行 Windows 文件路径、空间、续传和崩溃恢复测试；传入 `-TestWorkerOutput <路径>` 可保留隔离测试 worker。将该路径设置到 `CLIPRELAY_FILE_TEST_WORKER`，Android JVM 的 `FileTransferTest` 会额外运行 Java 客户端与真实 C# worker 的跨进程往返测试。`network/inputfocus` 覆盖双向 TLS、配对撤销和请求边界；Android 的 `FileDestinationTest`、`FileTransferUiTest` 使用独立临时目录、测试文档提供程序和模拟器内 TLS 服务，不连接用户电脑或读取真实文档。

独立终端已接入 Windows 和 Mac 被控端，Android 与桌面客户端按电脑返回的能力选择 Shell，设备界面及生产安装验收仍待完成。Windows 后端接入 [ConPTY](https://learn.microsoft.com/en-us/windows/console/creating-a-pseudoconsole-session)，通过配对双向 TLS 的 `POST /v1/terminal` 管理交互式 cmd / Windows PowerShell 5.1。Shell 使用登录用户的非管理员令牌，拒绝继承 SYSTEM 或提升后的令牌；不自动加载 PowerShell 配置文件或 cmd AutoRun。每台配对设备最多四个运行中的会话，电脑总计最多八个，重新连接可列出原会话并按字节位置继续读取 UTF-8/VT 输出。每个会话保留最近 1 MiB 输出，超出时明确报告缺口；连续 30 分钟没有访问会结束会话。

创建会话和写入使用独立递增序号，丢失回执后的同序号重试不会再次创建 Shell 或输入命令；工作进程重启后，旧实例请求被拒绝。输入队列与输出均有容量限制，接口区分「输入已接收」和「已写入终端」，不把它们当成命令执行成功。服务每三秒同步配对授权；撤销配对会结束对应会话，工作进程二十秒收不到有效授权也会自行结束会话。关闭、退出及撤销使用独立进程 Job 清理 Shell 和子进程，输出处理与 ConPTY 关闭分线程进行，避免旧版 Windows 关闭时死锁。

Mac 使用普通登录用户的原生 PTY，支持交互式登录 zsh / bash，读取用户的 Shell 配置并保留前台程序的正常终端模式。它复用配对授权、多会话、输出续读、重复请求保护及鼠标协议；拖拽停止续期后由主机释放，尺寸或鼠标模式变化会使旧手势失效。每个会话由独立守护进程监测父进程；主服务退出、被强制结束或授权撤销时，关闭所属 Shell。主动脱离会话的守护任务不属于已验证的进程清理范围。长粘贴保留 3 秒无写入进展超时和 30 秒总时限；超过安全长度的单行输入需等待行编辑器，避免被系统规范输入缓冲截断。

Mac 终端的 [原生回归](https://github.com/ffffhx/cliprelay/actions/runs/38958581445)在 Linux、ARM Mac 和 Intel Mac 通过；[组件验收](https://github.com/ffffhx/cliprelay/actions/runs/38958581471)在两种 Mac 架构各通过 31 项 TLS／客户端检查和 12 项终端进程检查。覆盖真实 Shell、中文与长粘贴哈希、鼠标释放、丢失回复重试、输出缺口、证书隔离、撤销及进程重启。桌面检查使用生产控制器与 TLS 传输；安卓检查使用生产协议和会话状态类配合 JVM TLS 测试适配器，不代表 Android Activity、NvHTTP 或设备界面已经验收。下载后的组件均核对了 147 个源码文件及程序哈希；[Android APK](https://github.com/ffffhx/cliprelay/actions/runs/38958581594)通过签名与内容核验，313 项 JVM 用例中 309 项通过，4 项 Windows 原生互操作用例按预期跳过。

本阶段的 [Windows 完整包](https://github.com/ffffhx/cliprelay/actions/runs/38958834728)及 [ARM／Intel Mac 完整包](https://github.com/ffffhx/cliprelay/actions/runs/38959885824)均已通过构建与下载核验。Mac 使用实际包内组件重新执行上述 TLS／客户端检查；三平台保留原生剪贴板、配对和生命周期回归。源码、组件固定版本与测试记录匹配，汇总见 `.tools/uu-parity/mac-terminal-artifacts.json`。这些是开发验收包，未更新用户安装或公开发布；实际桌面／安卓界面和公网体验仍待验收。

开发验证：`windows/tests/terminal.ps1 -Native` 运行策略测试和独立 Shell 验收，覆盖真实 cmd/PowerShell、多会话、重复输入、输出续读、尺寸变化、撤销、子进程与 EOF 清理。将 `CLIPRELAY_TERMINAL_TEST_WORKER` 设置为生成的 `terminal-tests.exe` 或完整服务程序，可运行 Go `TestTerminal*` 的真实 TLS 到 ConPTY 验证。测试只在新建 Shell 中执行测试指令，不控制已有终端。Android 从电脑菜单或串流工具栏的「终端」进入，提供 PowerShell / CMD 多会话、UTF-8 / VT 画面、颜色、光标、备用屏幕、滚动历史、软键盘及控制键。渲染器基于固定版本的 Termux terminal-emulator / TerminalRenderer，来源和许可见 `android-app/remote-engine/src/main/assets/cliprelay-remote/termux/`。返回原会话按输出字节位置继续读取；输出过期时重置画面并明确提示，旧输出中的终端查询不会再次发送。退到后台暂停网络请求、丢弃未发送按键并使旧输入法连接失效；结果未知的那一条输入保留原序号与内容用于确认。服务实例或配对身份变化时不把旧命令转发到新会话。进入终端会暂停视频串流，返回后按原有流程恢复。

Android 终端现支持显式选择文字与复制：选择模式暂停新输出读取和远端尺寸调整，已有请求与输入确认继续完成；新输出、尺寸变化或会话切换会清除选区，避免复制到变化后的内容。可跨行、跨历史记录选择，中文宽字符和组合字符保持完整；单次复制上限 256 KiB。点「粘贴」才读取系统剪贴板中的纯文本，先展示可编辑预览，确认后发送；不读取 URI 内容，远端 OSC 剪贴板指令仍被忽略。控制字符会移除，换行可能执行命令。单次正文最多 4084 字节 UTF-8，加上括号粘贴标记后放在同一个 4096 字节协议请求中，避免后台清理或队列拒绝留下半段粘贴标记。预览绑定当前会话、连接和前台生命周期，旧确认不能发送到新会话。

文字选择与粘贴阶段，本地完整 272 项 JVM 测试通过，含真实 Windows Shell 的协议互通、重复命令验证，以及新增 12 项文本选择、UTF-8、粘贴与队列边界测试；QA 应用、设备测试包和 lint 检查通过。12 项终端设备测试已编译，覆盖输入法、选区失效、查询回应、粘贴整批提交和 Canvas 渲染，但尚未运行。实际 Android 界面、浅色/深色预览、剪贴板系统行为、中文输入法兼容、屏幕旋转、网络切换和安装版 SYSTEM 路径仍待验收。现有 Orca 和 ChatGPT 交互入口保持可用。

Android 终端进一步修复历史回放与新输出混在同次读取中的情况：按实际输出字节位置拆分，保留同一个 UTF-8/VT 解析器，新输出中的查询可正常回应。4 项新增解析器回归及本地完整 260 项 JVM 测试通过，无失败、错误或跳过；QA 应用、设备测试包、lint 与签名验证通过，未安装到设备。多电脑、文件传输、隐私与锁屏、助手唤醒、终端、输入工具及配对剪贴板的 Android 源码现纳入开发构建分支，保留已有版本号和 Orca 手势改动。此前桌面开发分支上的 Android CI 未包含这些本地新增源码，不能用作它们的构建验收。

完整 Android 源码提交 `67bec799` 的 [CI 构建](https://github.com/ffffhx/cliprelay/actions/runs/38784674666)现已通过。下载后的测试 XML 与本地 260 项用例清单完全一致：Linux 通过 257 项，跳过 3 项仅适用于 Windows 的文件、Shell 和网卡互操作测试；这 3 项均已在本地 Windows 通过。APK 的签名、17 个新增功能类、四个 ABI 的 UTF-8 JNI 导出及 Termux 来源/许可文件已核验。该包仅完成构建与内容验证，没有安装或执行新增设备测试。记录见 `.tools/uu-parity/android-publication-artifacts.json` 和 `.tools/uu-parity/terminal-replay-artifacts.json`。

文字选择与粘贴预览提交 `bb24687` 的 [Android CI](https://github.com/ffffhx/cliprelay/actions/runs/38789927499)已通过。下载的 XML 与本地 272 项用例清单完全一致：Linux 通过 269 项，仅跳过上述 3 项已在本地 Windows 通过的互操作测试。CI APK、本地 QA 应用与测试包均通过签名检查；新功能类、四个 ABI 的 UTF-8 JNI 导出、Termux 许可及宽字符高亮修改说明已核验。12 项终端设备用例确认已包含在本地测试 APK 中，尚未执行；没有安装到模拟器或替换现有应用。记录见 `.tools/uu-parity/terminal-interaction-artifacts.json`。本次仅修改 Android，Windows 与 Mac 沿用已验证的包。

Android 终端提供显式「鼠标操作」模式。远端程序请求鼠标输入、相关输出已绘制且尺寸确认后，触摸立即按下左键，移动实时发送给请求拖动的程序，抬起时释放；默认触摸仍滚动本地历史。外接鼠标支持左/中/右键、Shift / Alt / Ctrl、悬停和横向/纵向滚轮，每轴单次最多 8 个步进。鼠标使用独立请求和确认序号，按住时仅由前台界面续期；取消、多指、越界、尺寸变化、会话更换、失焦或后台化会撤掉旧手势，电脑端负责期限到达后的清理。未知回执不会导致重放旧按下。旧电脑端提示更新并保留历史和文字选择，不通过原始键盘字节模拟持续按住。

首次点击/滚动阶段本地 285 项 JVM 测试全部通过，新增 13 项涵盖真实 VT 编码、坐标边界、滚轮方向与数量限制、手势取消、队列拒绝和未知回执；QA 应用、测试包、lint、两包签名与内容核验通过。当时的 18 项设备用例已编译，尚未执行，原测试包单独保留。触屏/外接鼠标、尺寸确认时的实际界面、窗口焦点与网络切换体验仍待验收，未替换现有安装。

鼠标点击/滚动提交 `c100555` 的 [Android CI](https://github.com/ffffhx/cliprelay/actions/runs/38793451439)已通过，下载后的 APK、签名、功能类、四个 ABI 的 UTF-8 JNI 导出和 Termux 说明已核验。测试清单与本地 285 项完全一致，Linux 通过 282 项，仅跳过已在本地 Windows 通过的 3 项互操作测试。源码哈希及测试包中 18 项设备用例的记录见 `.tools/uu-parity/terminal-mouse-artifacts.json`；设备测试仍未执行。

Android 独立鼠标请求阶段，本地 299 项 JVM 测试全部通过，新增 14 项覆盖能力与回执校验、连续点击、实时移动合并、前台续期、未知回执、取消、重复硬件事件和调度公平性。真实 Windows 终端互操作验证了 Java 客户端发送的移动在抬起前到达，持续续期超过 1.5 秒仍保持按下，停止续期后收到对应松开。QA 应用、测试包、lint、两包签名、四个 ABI 及终端资源核验通过，21 项设备用例已编译但未执行，其中包括 Canvas 绘制回执、从历史返回实时画面、触摸拖拽、外接鼠标与失焦清理。记录见 `.tools/uu-parity/terminal-typed-mouse-artifacts.json`；这些结果不代表实际 Android 窗口、触屏或外接鼠标已经验收，旧 18 项测试的授权请求和冻结包保持独立。

该 Android 源码 `5450f3b` 的 [CI 与 APK](https://github.com/ffffhx/cliprelay/actions/runs/38816353781)已通过。下载 APK 已核对签名、功能类、四个 ABI 的原生资源和许可；299 项用例清单与本地一致，Linux 执行 295 项，四项 Windows 原生互操作用例仅在本地 Windows 执行并通过。下方桌面最终源码 `88036b5` 的 Android 子目录与此版本相同。当前设备测试仍未执行，APK 构建成功不能替代设备验收。

输入清理审计曾复现两类桌面终端边界缺陷：暂停或路由失效时，输入队列可能保留已发送的鼠标按下、却丢弃待发松开；超过一个协议请求的括号粘贴也可能丢失结尾标记。桌面长粘贴现已改为预览后完整提交，鼠标改用独立请求，由电脑端负责过期后的松开，验证情况见下方。原分段队列的复现脚本及记录保留在 `.tools/uu-parity/terminal-desktop-cleanup-probe.cjs`、`.tools/uu-parity/terminal-desktop-cleanup-probe.json`。Android 实时拖拽也已接入新鼠标协议；粘贴仍限制在单个完整请求内，实际设备行为待验收。

在工具栏点击「模式 → 游戏模式」，先选择《速速上菜》或《星露谷物语》，再显示相应触屏方向控制和游戏按钮；游戏模式不再单独占用工具栏按钮。取消选择保留当前模式，右上角「⋯」菜单中的「切换游戏」可重新选择，并记住上次使用的游戏。《速速上菜》的键盘预设为：
WASD 移动、P 拿放、O 操作、K 准备，另有 Enter 确认和 Esc 暂停。
方向支持斜向移动，按钮支持长按，可多指同时操作；游戏仍在电脑上运行。
《星露谷物语》采用电脑默认键位：WASD 移动、C 使用工具、X 互动、E 背包、Tab 切换工具栏、Esc 暂停；顶部可直接选择 1–12 号物品格，菜单中有 F 任务日志和 M 地图。需要操作背包、商店或对话选项时，点「菜单触控」临时改为直接点击画面；点「返回按键」继续移动与工具操作。
右上角半透明「⋯」菜单可打开按键设置、暂停或返回桌面模式；点击菜单外可收起。
「按键设置」可以改键、调整按钮大小与不透明度、交换左右布局，两个游戏分别保存设置，重置仅影响当前游戏，升级保留原有速速上菜设置。
按键需要与电脑游戏内的设置一致。切换游戏、进入菜单触控、退出游戏模式、打开设置、失去焦点或断开连接时会释放已按住的键。
游戏按键模式中空白区域不会发送鼠标点击；菜单触控和返回桌面时可操作电脑画面，退出菜单触控后恢复之前的桌面触控方式。

电脑可以撤销手机授权、断开当前远控或关闭引擎。授权保存在后台服务的数据目录中，
安装升级会保留；卸载会删除服务及配对数据。桌面画面和键鼠消息由独立引擎处理。

后台服务安装于 `%ProgramFiles%\ClipRelay\Remote`，状态与密钥保存在
`%ProgramData%\ClipRelay\Remote`，仅 SYSTEM 与管理员可写。ClipRelay 设置界面通过仅限本机、
受 Windows 用户权限约束的命名管道管理服务；管理密码不会传给手机。
引擎管理接口仅允许本机访问，远控防火墙规则限于本地子网和 Tailscale 地址段。

电脑控制电脑已加入开发构建：Windows 从「远程桌面 → 控制其他电脑」进入，Mac 从配对电脑窗口进入「远程桌面」。可输入可达地址直接配对，也可输入被控电脑的 8 位外网配对码：先在电脑核对 6 位入网标识，再确认 12 位 TLS 配对标识。电脑列表按设备保存身份、启用状态和独立网络目录；不保存临时回环端口。提供 720p / 30 帧、1080p / 60 帧、4K / 60 帧选项，画质在打开窗口前选择。

桌面组件基于固定版本 Moonlight Qt 6.2.0，复用 ClipRelay 的双向 TLS 配对，固定电脑证书，拒绝重定向和 HTTP 回退。私钥由 Electron safeStorage 保护，仅通过子进程管道交给串流组件，不写进命令行或 Moonlight 设置。网络组件为每台电脑分配仅绑定 `127.0.0.1` 的独立端口组；播放器校验 RTSP 和媒体端口映射，内置网络使用 1024 字节远程数据包。Windows 与 Mac 各自保存控制端配对，不复制已有 Moonlight 身份。

网络断开或临时路由替换后，桌面端等待旧播放器退出，再以原画质恢复同一台已配对电脑。恢复最多持续 90 秒、尝试 8 次；短时间反复断开共用重试预算。点击结束、关闭远控窗口、切换电脑、暂停、移除或撤销授权会取消自动恢复；证书改变、主机错误、画面处理错误和无法识别的退出也不会自动重连。暂停或撤销外网记录后，不再回退到保存的直连地址。界面区分正在连接、已连接、正在恢复和已结束。

[播放器组件构建](https://github.com/ffffhx/cliprelay/actions/runs/38710965221)通过真实 Qt 双向 TLS、受信但不匹配的证书、父进程管道、退出原因及端口映射检查，生成 Windows 和 Mac 通用组件。Windows 292 个、Mac 1,845 个组件文件与补丁来源已核验。[三平台管理器检查](https://github.com/ffffhx/cliprelay/actions/runs/38711283539)通过，本地实际 Electron 也通过 49 项路由和恢复用例；另有 16 项窗口、配对及桌面回归和 12 项 Windows 组件暂存检查。

隔离 Windows 实测使用真实播放器和加密用户态网络节点：断开通道后旧播放器正常退出，在新端口上自动恢复，前后分别渲染 29.91 和 29.97 帧/秒；本次新路由就绪到连接建立为 4,922 毫秒，结束后 375 毫秒退出并释放主机串流。同一最终组件直连回归为 29.82 帧/秒、344 毫秒退出。测试使用本机协调服务、关闭键鼠输入和音频，未录制画面；这些数字不是公网恢复时间、首帧延迟或与 UU 的性能对比。

组件构建与协议见 `engine/desktop-client/README.md`。Windows 完整包使用 `windows/components.json` 固定已验证组件；Mac 打包时填写成功的播放器和网络组件构建编号。保留许可证和对应源码归档。播放器必须声明 `session-events-v1`，旧组件需要更新；安装更新只复制清单校验通过的文件，保留配对数据。

[Mac 完整包构建](https://github.com/ffffhx/cliprelay/actions/runs/38712199302)已包含这版恢复逻辑，Apple Silicon 与 Intel 包分别核验 23 个应用源码文件、1,845 个播放器文件、4 个网络组件文件和 163 个相对框架链接。构建包仍为开发版，尚未正式发布。

桌面配对窗口新增「文件传输」，Windows 和 Mac 都可浏览已配对 Windows 或新版 Mac 电脑提供的目录、翻页、新建文件夹，并通过系统选择器批量上传和下载。队列支持进度、暂停、继续、取消和完成后定位文件，最多保存 128 条记录，单文件上限 1 TiB。关闭配对窗口后传输继续；退出应用、切换电脑、暂停连接、路由改变或撤销配对后停止，重新打开须手动继续。文件功能与远程画面独立，不要求停止串流。

传输绑定原电脑证书、控制端身份和外网配对记录；本地路径仅由主进程的系统选择器取得。256 KiB 分块及完整文件均校验 SHA-256，续传检查源文件和保存目录是否被替换。下载临时文件位于所选目录，校验后以不覆盖同名文件的方式发布；同名文件自动改名。保存目录需要支持硬链接，例如 NTFS、APFS；不支持时保留记录并提示，不使用覆盖写入降级。取消请求未获电脑确认时显示等待确认，可手动重试；若文件已发布则报告完成。

桌面文件验证命令为 `node --test windows/tests/desktop-files.test.cjs windows/tests/desktop-files-ui.test.cjs windows/tests/desktop-client-window.test.cjs windows/tests/mac-owned-window.test.cjs`。Windows 先运行 `windows/tests/file-transfer.ps1 -TestWorkerOutput <路径>`，将生成程序的绝对路径设为 `CLIPRELAY_TEST_FILE_WORKER`；测试包含真实 C# worker 重启、固定证书双向 TLS、丢失确认后的续传、完整哈希、同名文件保护、发布中断恢复和窗口权限检查。真实桌面界面、系统文件选择器和公网文件传输仍待验收。

桌面文件实现已通过本地 Node 和实际 Electron 各 24 项检查、10 项 C# 文件场景，以及[三平台检查](https://github.com/ffffhx/cliprelay/actions/runs/38722025081)。[Windows 完整包](https://github.com/ffffhx/cliprelay/actions/runs/38722025953)核验 648 个文件，并通过隔离安装、独立进程存活及管道关闭后后台退出检查。[Mac 完整包](https://github.com/ffffhx/cliprelay/actions/runs/38722030820)的两种架构分别核验 27 个应用源码文件、1,845 个播放器文件、4 个网络组件文件和 163 个相对链接。Mac/Linux 跳过仅适用于 Windows 的 C# worker 用例，其余文件用例通过；此用例已在本地 Windows、Windows CI 和实际 Electron 运行时通过。以上为开发包验证，尚未正式发布或替换本机安装。

Windows / Mac 控制端已接入独立终端窗口，从已配对电脑的「终端」打开。使用固定版本 xterm.js 6.0.0 与 addon-fit 0.11.0，静态资源和 MIT 许可随包提供；来源及完整性记录在 `windows/electron/mac/vendor/terminal/manifest.json`，可用 `python scripts/vendor_terminal.py` 从官方 npm 仓库重建。支持 CMD / PowerShell 多会话、UTF-8 / VT 输出、文本选择、显式复制粘贴和终端鼠标报告；中文输入法实际兼容性仍待界面验收。失焦、最小化或页面重载会暂停输入，需要手动继续。关闭窗口保留远端会话，「结束会话」需要再次确认。会话仅运行在 Windows 被控端。

桌面粘贴新增可编辑预览：按钮、Ctrl+V / Ctrl+Shift+V、⌘V、Shift+Insert 和终端区域的原生粘贴事件均需确认后发送。换行统一，除换行与制表符外的 C0/C1 控制字符会移除，修改后的内容需要再次确认；预览绑定当前电脑和会话，暂停、断线或切换后失效。新电脑端通过 `list.pasteLimit=16396` 声明完整粘贴能力，最多 16384 字节 UTF-8 文本连同括号标记作为一项请求和原生队列项目提交；空间不足时整段拒绝，丢回执时按原序号与完整内容核对，避免发送前半段后丢失结尾。旧主机只允许装入单个 4096 字节请求的内容，长文本明确提示更新，不静默截断。电脑接收或写入终端不代表命令已执行成功。

本阶段本地 24 项桌面终端检查通过，包含实际 xterm 解析器、预览取消/旧会话拒绝、队列满额、旧主机限制、完整长粘贴的暂停与重试，以及真实双向 TLS 到普通用户 ConPTY 的丢回执去重。完整 Windows 服务和网络程序已编译，正式 Go 接口与 Android 现有终端协议的互操作也已验证。预览使用模拟剪贴板测试，未读写真实系统剪贴板；实际窗口验收与新安装包验证单独记录，不以这些测试替代。记录见 `.tools/uu-parity/terminal-paste-artifacts.json`。

长粘贴最终源码 `157a8c8` 的[三平台 CI](https://github.com/ffffhx/cliprelay/actions/runs/38798360020)、[Windows 完整包](https://github.com/ffffhx/cliprelay/actions/runs/38798364756)与 [Mac 两种架构完整包](https://github.com/ffffhx/cliprelay/actions/runs/38798369812)均已通过。三平台终端用例清单与本地 24 项一致：Windows 全部通过，Mac/Linux 各仅跳过 Windows 专属 ConPTY 一项。本地 Electron 自带运行时另有 27 项相关检查通过。下载包已核对最终源码、完整性清单、终端许可资源及原生组件；Windows 在临时测试机通过安装和独立进程验收，下载包内实际服务程序也通过了长粘贴丢回执重试。实际用户窗口、中文输入法仍待验收；后续鼠标修复见下方，未替换本机现有安装。

Windows 终端主机新增 `list.mouseProtocol=1` 和独立的 `mouse` 请求，按会话、模式版本、手势和请求序号管理鼠标。VT 输出解析器跟踪鼠标模式，按控制序列规则处理 OSC/DCS 等字符串及其中的 ESC/C1 边界；支持左/中/右键、修饰键、拖动、悬停和滚轮的协议编码。按住状态 1500 毫秒不再续期时，撤掉尚未写入的事件；已经写入的按下通过保留的队列容量优先释放。相同请求重试不会延长期限或复活旧手势。程序切换模式后不会补发旧模式的松开；输入管道持续阻塞时标记失败，由会话维护器关闭该终端及其子进程，不能承诺阻塞的管道仍会收到松开。

主机阶段先接入电脑端协议和原生写入器，后续桌面接入见下方；Android 尚未改用新请求，原始字节鼠标输入不享有上述手势清理。15 组队列/模式检查、真实双向 TLS 与 ConPTY 自动松开检查已通过，包括丢回执重试、队列满额、模式切换与调整大小交叉、写入中断和多键清理；另外 47 个输出序列与随包 xterm 的真实解析结果一致，电脑端逐字节接收时也保持一致。完整服务编译、当时的 24 项 Node / 27 项 Electron 终端检查与 12 项 Android 终端协议检查通过；这不是实际桌面或手机界面验收，未修改现有安装。

鼠标主机阶段最终源码 `a702acd` 的[三平台 CI](https://github.com/ffffhx/cliprelay/actions/runs/38805880911)和 [Windows 完整包](https://github.com/ffffhx/cliprelay/actions/runs/38805885657)已通过，Windows 普通用户环境实际执行了新鼠标接口、双向 TLS 与原生自动松开测试。下载包已核对源码、全部文件哈希、网络程序的提交号及原生组件；包内服务在本地隔离终端中再次通过丢回执去重和自动松开检查，观察到松开约需 1.58 秒。该阶段 Mac 应用源码未变，两种架构完整包已重新核对。记录见 `.tools/uu-parity/terminal-mouse-host-artifacts.json`；当时尚未接入客户端，未替换现有安装或执行新增设备测试。

Windows / Mac 桌面终端现改用独立鼠标请求，支持程序请求的左/中/右键、Shift / Alt / Ctrl、实时拖拽、悬停及横向/纵向滚轮。鼠标输入等待对应输出完成解析和尺寸确认；移动事件有界合并，连续点击保留各自的手势，键盘输入和输出读取不会被持续移动挤占。失焦、暂停、选择文字、粘贴预览、切换会话或线路会停止续期并丢弃旧手势；恢复连接不会重新发送未确认的旧按下。选择文字有独立按钮，支持拖选、双击选词、三击选行及宽字符边界。旧电脑端保留文字选择，明确提示更新后才能操作程序鼠标。

桌面鼠标阶段本地 42 项 Node、45 项 Electron 运行时检查通过。真实 xterm 与双向 TLS / ConPTY 链路验证了：抬起前程序已收到移动，持续续期超过 1.5 秒时仍保持按下，暂停后电脑自动发送松开；键盘和鼠标使用不同的确认序号。界面事件测试还覆盖快速连续点击、右/中键、修饰键、悬停、滚轮数量限制、队列满额、丢回执、旧视图/尺寸拒绝和选择文字。实际 Chromium 窗口、物理鼠标、输入法、公网及 Android 新鼠标接口仍待验收或接入，不能以模拟事件测试替代；本机安装保持不变。

桌面鼠标源码 `058e0f7` 的[三平台 CI](https://github.com/ffffhx/cliprelay/actions/runs/38811412323)、[Windows 完整包](https://github.com/ffffhx/cliprelay/actions/runs/38811416746)与 [Mac 两种架构完整包](https://github.com/ffffhx/cliprelay/actions/runs/38811421298)均已通过。42 项终端用例清单与本地一致：Windows 全部通过，Mac/Linux 各仅跳过 Windows 专属 ConPTY 一项；Windows 普通用户环境还通过了 Go 终端接口检查。下载后的三个包均核对最终应用源码、终端资源与原生组件，Windows 包核验 739 个文件，并在临时测试机通过安装、独立进程存活和后台断管退出检查。下载包里的实际 Windows 服务与同版本桌面控制器再次通过实时移动、持续按住续期、暂停后自动松开，以及既有长粘贴和输入去重检查。记录见 `.tools/uu-parity/desktop-terminal-mouse-artifacts.json`；这是开发包与协议验收，尚未正式发布或替换本机安装。

后续延迟审计复现并修复了请求调度问题：持续键盘输入时，输出读取与按键请求可能交替占用队列，让鼠标移动一直等不到发送机会。桌面与 Android 现均限制连续普通请求数，并在读取后为已等待的键盘输入保留机会。桌面本地 43 项 Node、46 项 Electron 检查通过；新增回归用受控时钟模拟每次请求 120 毫秒及额外 100 毫秒界面调度开销，检查输出、按键和鼠标均能持续推进。这是调度正确性验证，不能代替真实公网体验；此次更新的完整包另行记录于 `.tools/uu-parity/terminal-typed-mouse-artifacts.json`。

本轮 CI 还发现隐私屏的短时间窗测试不稳定。改用受控单调时钟后，复现了到期定时器迟执行时，晚到续期回执可能短暂恢复已过期状态的问题。共用的前台租约控制器现直接核对先前到期时间，不依赖定时器先执行；隐私屏、静音和锁屏相关 42 项 Node / 42 项 Electron 检查通过。回归保留真实固定证书 TLS 请求，明确检查到期后没有恢复活动状态。

最终源码 `88036b5` 的[三平台 CI](https://github.com/ffffhx/cliprelay/actions/runs/38817160358)、[Windows 完整包](https://github.com/ffffhx/cliprelay/actions/runs/38817167081)和 [Mac 两种架构完整包](https://github.com/ffffhx/cliprelay/actions/runs/38817174091)均已通过，包括上述过期续期回归。三平台 43 项终端用例清单相同：Windows 全部通过，Mac/Linux 各仅跳过 Windows 专属 ConPTY 一项。下载的三个包均核对最终源码、原生组件和资源；Windows 包核验 739 个文件，在临时 CI 机器通过安装、独立进程存活和后台断管退出检查。包内实际服务与同版本桌面控制器再次通过真实双向 TLS / ConPTY 的实时移动、按住续期、暂停后松开，以及长粘贴和输入去重检查。完整记录见 `.tools/uu-parity/terminal-typed-mouse-artifacts.json`；实际桌面窗口、设备、公网与安装版 SYSTEM 路径仍待验收，开发包尚未正式发布。

桌面终端通过主进程的固定证书双向 TLS 访问同一后端；独立窗口启用 sandbox 和 contextIsolation，页面不能读取配对私钥、联网、打开链接或通过 OSC 52 操作本地剪贴板。旧会话按键、延迟粘贴和结束确认不能影响新会话；路由更换会丢弃未发送输入，未确认输入使用原序号核对。历史回放与新输出按准确字节边界分开，避免重复响应历史查询。输入只保存在内存，不记录命令或终端输出。输入确认仅代表后端接收或写入，不代表命令执行成功。

本地验证先运行 `windows/tests/terminal.ps1 -Native`，将生成程序绝对路径设为 `CLIPRELAY_TERMINAL_TEST_WORKER` 与 `CLIPRELAY_TERMINAL_MOUSE_FIXTURE`，再运行 `node --test windows/tests/desktop-terminal.test.cjs windows/tests/desktop-terminal-ui.test.cjs windows/tests/desktop-terminal-window.test.cjs windows/tests/desktop-terminal-mouse.test.cjs windows/tests/desktop-terminal-mouse-ui.test.cjs`，共 43 项。若使用完整服务验收，将 `CLIPRELAY_TERMINAL_TEST_WORKER` 改为该服务程序，鼠标 fixture 仍使用前述生成程序。非 Windows 平台跳过真实 Windows ConPTY 一项，其余测试仍执行。这些测试不替代真实 Chromium 窗口、输入法、物理鼠标、公网与安装版 SYSTEM 路径验收。

桌面终端的[三平台 CI](https://github.com/ffffhx/cliprelay/actions/runs/38727923410) 已通过：Windows 的 18 项终端测试全部通过，真实 ConPTY 验收在临时普通用户下执行；Mac 和 Linux 各通过 17 项，仅跳过 Windows 专属的 ConPTY 一项。三平台既有的 70 项桌面连接回归也全部通过。[Windows 完整包](https://github.com/ffffhx/cliprelay/actions/runs/38727924083) 已在临时测试机完成安装、独立桌面进程、SYSTEM 服务管道及后台断管退出验证；[Mac arm64 / x64 完整包](https://github.com/ffffhx/cliprelay/actions/runs/38727931092) 均已构建通过。安装包与最终应用源码、终端第三方资源哈希和许可的一致性另行记录于 `.tools/uu-parity/desktop-terminal-artifacts.json`；没有替换开发电脑的现有安装。

Windows / Mac 控制端已加入「实时码率」，支持在兼容编码器的远程会话中调整到 1–100 Mbps，无需重新连接。只有电脑确认调整且播放器呈现对应的新画面后，才显示生效；画面停滞、连接变化、同一身份有多个串流或编码器不支持时禁用调整。请求超时会继续查询结果，不自动重复提交；15 秒仍未确认则明确提示。已确认的码率会用于后续自动恢复。

隔离 Windows 实测在同一 HEVC 720p30 会话中依次调整至 12、2、6 Mbps，确认耗时分别为 328、265、282 毫秒，播放器没有重启，渲染约 29.89 帧/秒。这里测量的是本地确认时间，并非公网延迟或与 UU 的性能比较。[三平台回归](https://github.com/ffffhx/cliprelay/actions/runs/38735847276)通过既有的 86 项连接/播放器用例和新增的 11 项码率用例，本地 Node 与 Electron 运行时各通过 72 项检查。[Windows 完整包](https://github.com/ffffhx/cliprelay/actions/runs/38735855339)和 [Mac 两种架构完整包](https://github.com/ffffhx/cliprelay/actions/runs/38735862748)已包含新版播放器与码率控制；Windows 临时测试机安装、独立进程和后台清理检查通过。源码与下载包核验记录在 `.tools/uu-parity/desktop-bitrate-artifacts.json`。

Windows 和 Mac 控制端现已接入显示器选择：切换前先确认播放器和电脑都已暂停输入；电脑接受切换、编码新画面，且播放器实际呈现对应画面后，才恢复输入。连接、授权或画面无法确认时结束本次远控；丢失响应只查询状态，不自动重发切换。此能力需要配套的新主机和播放器组件，旧组件显示更新提示。隔离 Windows 单屏实测在同一 HEVC 会话内重建当前显示器并恢复输入耗时 703 毫秒，期间保留码率调整功能；该结果不代表物理多屏切换或公网性能。13 项控制协议用例、3 项界面状态用例以及包含输入、码率和窗口权限的 62 项 Electron 检查通过。主机和 Windows/Mac 播放器组件已构建、下载并核对对应源码；完整安装包验收进度见 `.tools/uu-parity/desktop-display-artifacts.json`。

[显示器切换版 Windows 完整包](https://github.com/ffffhx/cliprelay/actions/runs/38763184608)的 704 个文件及其中 148 个主机组件文件已核验，临时机器上的安装、独立启动和后台清理检查通过。[Mac arm64/x64 完整包](https://github.com/ffffhx/cliprelay/actions/runs/38763191710)均已核验对应应用源码、1,847 个播放器文件、4 个网络组件文件及 163 条包内链接。

桌面控制端新增「暂停输入 / 恢复输入」。暂停远控窗口的键盘、鼠标等输入后，画面继续播放；切换显示器和同一次远控的连接恢复都保留手动暂停状态。恢复前必须有新的已呈现画面及两端确认；恢复尚未完成时连接改变，也继续保留暂停。画面卡住时仍可请求暂停。主动结束后重新打开的远控属于新会话。71 项相关 Electron 检查及三平台回归通过，真实 Windows 播放器验证了暂停期间显示器重建、旧播放器退出和新播放器保持暂停，随后由显式请求恢复输入。连接替换测试使用本地线路标识变化，不代表真实断网或公网体验；验收记录见 `.tools/uu-parity/desktop-pause-artifacts.json`。

暂停输入版的 [Windows 完整包](https://github.com/ffffhx/cliprelay/actions/runs/38766024045)和 [Mac arm64/x64 完整包](https://github.com/ffffhx/cliprelay/actions/runs/38766031990)均已下载并核验对应源码。Windows 包含 706 个文件，临时机器上的安装、独立进程与退出清理检查通过。

桌面控制端新增「隐私屏」入口，可主动开启或恢复被控 Windows 电脑的本机显示。只有电脑确认开启后才显示为已开启；画面停滞、授权到期、会话或路由改变时请求恢复，重连后不会自动重新开启。连接中断后，电脑端和桌面遮罩进程还会各自检查到期并恢复。本机恢复快捷键和安全桌面限制与手机端相同。83 项相关 Electron 检查、桌面控制器与 Go 正式接口的双向 TLS 互操作测试，以及 8 项遮罩工作进程生命周期测试通过；互操作测试使用模拟显示器与遮罩，真实屏幕效果仍待验收。[三平台回归](https://github.com/ffffhx/cliprelay/actions/runs/38769236478)通过，[Windows 完整包](https://github.com/ffffhx/cliprelay/actions/runs/38769246502)的 712 个文件及 [Mac arm64/x64 完整包](https://github.com/ffffhx/cliprelay/actions/runs/38769254186)均已下载核验，Windows 临时机器安装、独立进程与退出清理检查通过。记录见 `.tools/uu-parity/desktop-privacy-artifacts.json`。

桌面控制端新增「电脑扬声器静音」，可与隐私屏独立开关。只有当前唯一串流已确认可保留远程声音时才能开启；音频采集重建、画面停滞或连接改变会结束旧静音，恢复后需要再次手动开启。界面区分“已静音”“恢复中”和“未启用”，恢复未完成时禁止重新开启；结束后恢复原静音状态，不调整音量。电脑端进程音频采集仍按现有默认保持关闭，未通过 SYSTEM/物理音频验收前不自动改变该设置。98 项相关 Electron 检查、19 组主机隐私/音频测试和 26 项音频工作进程恢复测试通过；真实双向 TLS 互操作验证了静音与隐私屏相互独立，但音频采集和设备使用模拟数据，未改变物理扬声器设置。

静音版的 [三平台回归](https://github.com/ffffhx/cliprelay/actions/runs/38772563670)、[Windows 完整包](https://github.com/ffffhx/cliprelay/actions/runs/38772572796)及 [Mac arm64/x64 完整包](https://github.com/ffffhx/cliprelay/actions/runs/38772579368)全部通过。下载后的 Windows 包含 720 个已核验文件，临时机器上的安装、独立进程和后台退出检查通过；两种 Mac 包已核验对应应用源码及原生组件。验收记录见 `.tools/uu-parity/desktop-audio-mute-artifacts.json`。

Windows / Mac 控制端新增「本次结束后锁屏」，默认关闭。开启需要当前唯一远控串流、已呈现的有效画面和新版被控端；电脑确认安排后，即使关闭远控窗口、配对窗口或控制端应用，仍由电脑判断本次串流结束并执行一次锁屏。电脑发现串流被替换、出现其他连接或引擎重启时取消旧安排。取消必须获得电脑确认；回包丢失时显示“取消尚未确认”，系统已接收锁屏请求后不再显示可取消。界面将“已安排”“系统已请求”和“系统曾确认锁屏”分开，手动解锁后不会再次锁屏。

结束锁屏接口保留两分钟的取消记录，防止延迟到达的旧开启请求重新生效；工作进程重启后也作废旧安排。113 项相关 Electron 检查、33 组主机测试（72 个通过事件）和 10 项 C# 模拟锁屏策略测试通过，本地没有失败或跳过。桌面控制器通过真实双向 TLS 连接正式 Go 接口，验证了取消等待、延迟请求拒绝、主机判断结束和一次性系统确认；测试使用模拟工作站，没有调用实际锁屏。安装包验证记录见 `.tools/uu-parity/desktop-session-lock-artifacts.json`。

结束锁屏版的 [三平台回归与并发检查](https://github.com/ffffhx/cliprelay/actions/runs/38777974356)、[Windows 完整包](https://github.com/ffffhx/cliprelay/actions/runs/38777981669)和 [Mac arm64/x64 完整包](https://github.com/ffffhx/cliprelay/actions/runs/38777376973)均通过。下载后的 Windows 包已核验 726 个文件、新主机程序的构建提交和应用源码，并通过临时机器安装、独立进程及后台退出检查；两种 Mac 包已核验应用源码、1,847 个播放器文件、4 个网络组件文件和 163 条包内链接。首次 Windows 构建暴露的是测试辅助请求误用默认地址的问题，修正后重新通过；Mac 包与最终提交的差异仅在该测试文件，产品源码一致。

Windows / Mac 控制端新增「远程唤醒」，不要求打开远程画面。先在目标 Windows 或 Mac 电脑在线时选择网卡和另一台已配对的在线 Windows 或 Mac 助手，并确认两台电脑确实位于同一局域网；保存前会重新检查网卡、网络和配对。目标离线后，助手可发送唤醒包。配置绑定两台电脑的配对身份，30 天后失效；不保存临时连接地址，配对删除或改变后不能沿用。网卡配置和成功发送唤醒包都不代表硬件一定能够唤醒。

Mac 被控端现已接入原生网卡检测；桌面和 Android 控制端均能识别这些信息。检测使用 SystemConfiguration 接口类型、BSD 网卡名、MAC 和当前 IPv4 地址，排除 VPN、回环、桥接及点对点接口。网卡身份变化后，旧选择不能沿用。Mac 的网卡电源、魔术包支持和唤醒武装状态均保留为“未知”，不会把在线网卡或全局电源偏好当作硬件唤醒证明。只读检测进程受主机进程监督，退出或管道断开后回收；辅助发送仍经过原有配对、撤销、限流、同网路由和回执检查。

Mac 的“唤醒以供网络访问”由系统管理：笔记本一般位于“系统设置 → 电池 → 选项”，台式机位于“能源”，具体选项取决于机型。可参考 [Apple 睡眠与唤醒设置说明](https://support.apple.com/en-gb/guide/mac-help/mchle41a6ccd/mac)。ClipRelay 不修改这些设置，也不把系统共享服务的网络唤醒选项等同于标准魔术包或关机唤醒支持；真实睡眠唤醒仍需单独验证。

[Mac 原生组件验收](https://github.com/ffffhx/cliprelay/actions/runs/38981696789)在 ARM 和 Intel 上分别通过 38 项集成检查（含 7 项新增唤醒检查）及 12 项终端进程检查，163 个打包源码文件逐一匹配。新增检查使用实际网卡、受监督的原生进程和双向 TLS，覆盖桌面、Android 协议解析、异网拒绝、已建立连接上的配对撤销及退出回收。UDP 检查使用测试进程持有的本机接收端，没有向真实局域网广播。

包含唤醒能力的 [Intel 完整开发包](https://github.com/ffffhx/cliprelay/actions/runs/38982214598)保留 6 项实际串流、6 项登录启动和 16 项原生剪贴板验收；[Windows 完整包](https://github.com/ffffhx/cliprelay/actions/runs/38982393019)通过安装及 SYSTEM 服务配对回归。[Android 构建](https://github.com/ffffhx/cliprelay/actions/runs/38981928061)通过 lint、APK 签名与 JVM 检查：310 项通过，4 项原有 Windows 跨进程测试跳过；Mac 原生互通另由前述组件检查覆盖，不等于 Android 界面或 NvHTTP 真机验收。下载包的源码、程序哈希和回执已核对，应用提交为 `28878ec`，Mac 组件提交为 `89910928`，记录见 `.tools/uu-parity/mac-wake-artifacts.json`。真实硬件唤醒、ARM 完整画面呈现及用户设备界面仍未验收。

界面分别显示“发送结果未知”“唤醒包已发送”和“目标已上线”，只有目标通过原配对身份回应后才显示上线。发送回包丢失时不会自动重发；手动重试使用原请求及原助手线路，助手进程未重启时可复用发送回执。助手重启可能丢失回执，不能保证跨重启只发送一次。停止等待会停止后续检查，已经发出的唤醒包无法撤回。

唤醒版通过 136 项相关 Electron 检查、47 组主机测试（96 个通过事件）和 15 项网卡检测测试，本地没有失败或跳过。真实双向 TLS 测试连接正式 Go 接口，验证目标离线、助手丢失回包、原请求重试和随后观察目标上线；测试使用模拟网卡与发送器，实际 UDP 用例仅发到本机回环地址，没有尝试唤醒真实电脑。证据见 `.tools/uu-parity/desktop-wake-artifacts.json`。

唤醒版的 [三平台回归](https://github.com/ffffhx/cliprelay/actions/runs/38781670040)、[Windows 完整包](https://github.com/ffffhx/cliprelay/actions/runs/38781676903)和 [Mac arm64/x64 完整包](https://github.com/ffffhx/cliprelay/actions/runs/38781683718)均通过。下载后已核验 Windows 的 734 个文件、主机程序构建提交及应用源码；Windows 临时机器安装、独立进程与退出清理检查通过。两种 Mac 包均核验应用源码、1,847 个播放器文件、4 个网络组件文件和 163 条包内链接。

源码交付核对发现，先前 Windows 开发包尚未包含本地已实现的配对接收设备编辑页和旧版兼容开关。提交 `e8174a9` 已补齐这 4 个界面/桥接文件及相关中继配置、验收脚本；[新的 Windows 完整包](https://github.com/ffffhx/cliprelay/actions/runs/38785791251)已通过临时安装、独立进程和后台退出检查，下载后的 734 个文件及主机程序提交版本全部核验一致。16 项相关 Electron 检查、7 组 Windows 协议/配置测试和 10 项中继配置测试通过。广播测试默认使用模拟剪贴板，真实剪贴板验收必须显式加 `-Clipboard`，且仅允许在临时 Windows CI 机器运行。Mac 应用源码、构建入口和组件版本均未改变，继续使用上方已验证的两种 Mac 包。中继配置仅补入源码，没有部署到线上。完整记录见 `.tools/uu-parity/source-publication-artifacts.json`。

实际界面操作、被控端批准到公网画面的完整流程、外网直连/中继视频、弱网和 Wi-Fi 切换、真实多屏/热插拔、输入与音频、实际锁屏/解锁、睡眠或关机唤醒、显卡兼容性仍待验收。Mac 被控和 iOS 控制能力仍未补齐；Mac 真机验收按当前约定暂不要求。开发电脑上正在运行的正式安装未被替换。

Windows 离线包由 `scripts/package_windows.ps1` 生成，包含引擎、服务及内置网络组件。
源码构建需要 Go 1.26.7：先运行 `python scripts/build_network.py windows`，再运行
`windows/remote-desktop/setup.ps1`；安装服务加 `-Install`（管理员）。
Android 构建前运行 `python scripts/build_network.py android`，需要 JDK 17、Android SDK 和 NDK 29.0.14206865；
默认包含四种 ABI，真机调试可加 `--android-arch android/arm64`。生成的 AAR 不提交到源码库。
Go 依赖与 gomobile 版本已锁定，构建脚本会同时收集开源许可，Android 与 Windows 发布流程均包含这一步。
服务端使用 Headscale 0.29.4 和 ClipRelay 配对服务，配置、systemd 服务与安装脚本位于 `network/deploy/`；
运行 `python scripts/build_network.py server` 可构建 Linux amd64 配对服务。

中继扩容配置位于 `network/deploy/relays.json`，默认没有额外节点，现有内置节点 901 保留。
可从 `network/deploy/relays.example.json` 复制候选配置并替换域名；示例域名不可直接部署。
新增节点应部署到另一台服务器、使用独立地域编号（如 902）和有效 TLS 证书；同一台服务器的两个端口不构成容灾。
Headscale 每分钟重新读取配置，客户端自行选择可达中继。更新安装会保留服务器上已配置的额外节点。
已有服务升级到这份配置后，需要重启一次 `cliprelay-headscale` 以启用地图文件读取；后续只更新地图无需重启服务。
部署前用 `python network/deploy/relays.py validate --map <候选配置>` 校验；
用 `probe --map <候选配置> --include-primary --require-redundancy` 验证至少两个地域的 TLS/DERP 握手可用。
保存 JSON 配置后，执行 `render --map /etc/cliprelay-network/relays.json --output /etc/cliprelay-network/relays.yaml` 原子生成发布地图，保持该文件可由 `cliprelay-network` 用户读取。
不要直接把 JSON 文件交给 Headscale 0.29.4 的 `derp.paths`：其 YAML 读取器要求地域编号为整数键。
探测分别记录 DERP 和 STUN 结果；STUN 失败不等于中继不可用，握手成功也不能替代配对后的真实传输验收。
安装后的 `cliprelay-relay-health.timer` 每分钟更新私有的 `relay-health.json`，不会擅自删改节点配置。

额外节点可使用固定依赖版本的 `tailscale.com/cmd/derper`，模板为 `network/deploy/cliprelay-derper.service` 和 `relay.env.example`。
先填写真实域名与准入地址，安装 `relay_preflight.py`，开放 TCP 80/443 和 UDP 3478，并核验构建产物 SHA-256。
主服务器需仅向该备用节点的固定出口 IP 放行 HTTPS `/verify` 到 Headscale；现有 Caddy 路由不会自动公开此接口。
备用节点使用 `-verify-client-url-fail-open=false`，准入服务不可达时拒绝新连接。
这提供中继扩容能力；仓库默认配置仍只有一个生产中继，协调服务也仍是单点。新增服务器、线上配置和真实停机切换须单独验收。
本地切换测试保持协调服务在线，只停止中继服务；它不能证明主服务器整机故障时可恢复，新节点的准入仍依赖协调服务。
配置规则参见 [Headscale DERP 文档](https://headscale.net/stable/ref/derp/)。
公网服务器需允许 HTTPS 8443/TCP 与 STUN 3478/UDP；Windows 安装程序会添加仅限内置网络程序的 UDP 入站规则，
默认优先使用 47633 作为加密直连端口。应用不会添加系统 VPN、修改系统路由或接管其他应用流量。

Android 0.10.20 起，「画质与操控 → 自动调节码率」默认全自动：隐藏手动码率滑块，忽略旧的手动上限，按所选分辨率和帧率生成起始预算与内部质量范围。系统允许在起始预算的两倍以内探升（最高 150 Mbps），这只是内部保护范围，不代表实测带宽。客户端根据持续丢帧或有视频负载时相对基线持续增长的延迟降低预算；只有视频实际使用了足够预算、延迟正常且稳定约 3 分钟，才小幅提高预算，用真实视频试探带宽。静止桌面、短暂大帧、过期统计或无数据不会触发提速；探升需在真实负载下验证，失败后回退并退避至少 10 分钟。默认可降到 1 Mbps（更低的起始预算保持更低），两次降低至少相隔 30 秒。关闭自动调节才显示原来的手动码率，保存值不会被自动调整覆盖。当前内置引擎只在建立连接时协商码率，因此调整会短暂重连；分辨率、帧率、电脑应用、游戏模式、触控方式及工具栏状态保留。退出或连接失败时不会循环自动重试。

「移动网络自动省流」也默认开启：根据 Android 当前默认网络识别移动数据或计费网络（包括被系统标为计费的热点），采用最高 6 Mbps 的省流预算；普通 Wi-Fi / 非计费网络恢复按分辨率和帧率生成的正常预算。手动模式下低于 6 Mbps 的设置仍有效，不修改保存的分辨率、帧率或码率偏好。省流限制独立于拥堵调节开关，自动探升也不会突破省流预算；两项均关闭时按手动码率串流。启动时暂时无法识别网络则先采用省流预算，切网期间未知状态不会解除已有的限制。VPN 按系统报告的底层传输类型及计费属性判断，内置外网通道本身不代表正在使用移动数据。自动模式下即使关闭省流也会监测网络类型变化、丢弃旧路径上的拥堵判断。切网后会重新探测已配对电脑的可用地址，并短暂重连；小窗串流同样受省流限制。

当前电脑端引擎包面向 Windows x64。手机可在远控设置中选择分辨率、帧率、自动码率和音频选项；
实际流畅度取决于硬件编码器、手机解码能力和网络。手机端「帮助 → 开源许可」可离线查看组件许可。
侧栏和游戏菜单中的「传输信息」每秒显示实际分辨率、编码、视频接收码率、接收/显示帧率、网络丢帧与往返延迟，同时列出目标帧率、自动/手动模式、当前编码预算及省流状态，不再并列展示目标码率和码率上限。实测码率仅统计收到的视频，不含音频和网络开销；编码预算无需用满，静止画面的实际传输量可以很低。超过三秒没有新统计时提示暂无实时数据，关闭面板停止界面刷新。
无人值守服务会跟随当前 Windows 控制台会话启动并恢复引擎，但电脑仍需开机且有可捕获的显示器；
锁屏、UAC 安全桌面、拔掉显示器及重启后的登录界面需要在目标设备上另行验证。

发布版真机冒烟检查使用平台原生测试入口，保留正式 APK 的 R8 裁剪：

```powershell
cd android-app
.\gradlew.bat :app:assembleRelease :app:assembleReleaseAndroidTest -PcliprelayTestBuildType=release
adb install -r app/build/outputs/apk/release/app-release.apk
adb install -r -t app/build/outputs/apk/androidTest/release/app-release-androidTest.apk
adb shell am instrument -w com.cliprelay.app.test/com.cliprelay.app.RemoteDesktopSmokeInstrumentation
```

加 `-e connectionUi true` 可检查地址校验、重复提交、取消连接和请求中离开页面。
游戏触控回归测试 `GameControlsTouchTest` 使用 `qa` 构建与模拟按键接收端，
覆盖多指、长按、中断松键及改键保存，不会向电脑发送输入。
`ApplicationControlsTest` 检查多行文字、Unicode、显式提交和游戏默认键位；`ApplicationControlsUiTest` 使用 `qa` 构建检查应用草稿隔离、断线保护、游戏设置隔离、模式切换松键和菜单触控防误触，同样不会向电脑发送输入。
`VirtualKeyboardTest` 检查组合键顺序、Win 修饰标志、用后松键和断线清理；`FloatingKeyboardGeometryTest` 覆盖手机和平板尺寸、拖动边界、旋转与安全区域；`ApplicationControlsUiTest` 同时覆盖虚拟键盘打开、拖动、位置记忆、取消拖动、面板外触控、翻页、组合键、关闭、游戏入口和断线保护。
手机触控测试 `PhoneTouchTest` 同样使用模拟接收端，覆盖多指捏合、触点顺序变化、取消手势、黑边误触、模式切换及偏好保存。
`NativeTouchStateTest` 检查传输失败、触点释放和取消后的残余事件。
`AdaptiveBitrateControllerTest` 覆盖静止画面不探升、持续负载探升、短暂抖动、持续拥堵、延迟基线与排队、最低码率、冷却、恢复及回升失败后的退避。`CellularDataPolicyTest` 也验证自动模式忽略历史手动值、不同画质的预算范围、手动模式恢复及省流范围。
`CellularDataPolicyTest` 覆盖省流上限、未知网络、恢复原设置、较低手动上限、拥堵调节的配合，以及移动数据、Wi-Fi、计费热点和 VPN 的网络属性分类。`CellularDataSaverLiveTest` 需通过 USB 调试并显式传入 `-e liveDataSaver true`，会切换真实 Wi-Fi / 移动数据，检查实际协商码率、局域网与内置通道路由切换、小窗恢复及保存设置未变，最后恢复测试前的 Wi-Fi 状态和偏好，不发送电脑输入。
`AdaptiveBitrateLiveTest` 使用 `qa` 构建，必须显式传入 `-e liveAdaptive true -e hostName "已配对的电脑名称"` 才执行；通过注入网络统计验证真实重连、码率变化、操控状态保留与退出取消，不发送电脑键鼠输入，也不修改实际网络。默认测试运行会跳过这项实机检查。
电脑触屏测试窗口 `windows/tests/remote-phone-touch.ps1` 为普通小窗口，默认 20 秒关闭；
用于检查点按、单指滚动和长按菜单，必须先获得焦点，失去焦点后中止操作。

`windows/tests/remote-desktop-live.ps1` 检查后台接口与安装权限；`-Recovery` 仅用于尚未配对的测试主机。
键鼠测试窗口 `windows/tests/remote-desktop-target.ps1` 为普通非置顶窗口，默认 60 秒退出；
获得前台焦点后如果失去焦点，会立即关闭并请求断开远控。真机输入测试时仍需短暂停止本机键鼠操作。
该脚本校验固定版本引擎的 SHA-256，不运行第三方安装程序。

锁屏、UAC、安全桌面和关闭显示器后的行为取决于 Windows 会话、显卡及显示输出；
需要在目标设备上专项验证。服务自启不等于能自动唤醒关机或休眠中的电脑。

## Windows 之间实时屏幕共享

两台 Windows 电脑更新后，在发送方控制中心顶部点击「屏幕共享」，或在托盘菜单选择「屏幕共享 · 实时视频」，
选择接收电脑并点击「开始共享」，直接共享 Windows 主显示器的完整画面，无需再选择屏幕或窗口。
接收方点击「接受并观看」后播放实时画面，支持全屏。多显示器时共享主显示器，不拼接所有显示器。
屏幕共享可以单独选择已添加的 Windows 电脑，不要求开启该设备的剪贴板广播开关。
发送方在后台共享，不弹出状态窗口、不占用任务栏；右键 ClipRelay 托盘图标可查看等待接收、正在共享等状态，并选择「停止所有屏幕共享」。
主界面顶部会显示「发送邀请中 → 待接收 → 正在连接 → 正在共享」，可直接取消邀请或结束共享；超时或失败时保留原因并提供重新共享入口。同一台电脑的未结束邀请不会重复发送。
接收方关闭观看窗口或点击结束，也会停止本次共享。拒绝邀请、连接超时和异常断线会自动结束采集。

视频使用 WebRTC，目标 30 fps、最高 8 Mbps，随网络和设备性能调整；不写入剪贴板或历史记录。
目前面向同一局域网的 Windows 电脑，不包含音频或远程键鼠控制。无需云端账号。
共享邀请沿用设备访问令牌，连接协商复用 ClipRelay 的 TCP 端口，视频通过 WebRTC 的动态端口传输。
对方旧版本会提示需要更新。断线后会结束会话，恢复网络后可重新发起。

安装脚本会安装固定版本的 Electron 视频引擎并核验下载校验值；离线包包含引擎时直接使用包内文件。
实现与开源调研见 [screen-share/RESEARCH.md](windows/screen-share/RESEARCH.md)。

## 电脑遥控手机翻页

手机进入历史记录的全屏预览后，点击 Windows 主窗口右上方的「手机翻页」，或在托盘图标右键菜单选择「手机翻页」，
选择手机，再点击「上一页 / 下一页」或在遥控窗口内按 `←` / `→`。手机的剪贴板广播开关不影响遥控。
遥控窗口显示手机实际的「当前页 / 总页数」和内容类型；手机手动滑动也会同步，每约 0.6 秒刷新一次。
电脑端按内容时间翻页：「上一页 / ←」查看更早内容（页码增大），「下一页 / →」查看更新内容（页码减小，例如第 2 页到第 1 页）。到最新内容时禁用「下一页」，到最早内容时禁用「上一页」；首尾不循环，文本和图片都支持。
手机切到后台或退出全屏后停止接收遥控，电脑清空页码并提示打开预览；重新打开不会补执行旧指令。
实时页码需要电脑端和手机端同时更新；旧版手机仍可翻页，窗口会提示更新手机端。请求只发送给所选设备，沿用设备的访问令牌。

协议为 `POST /preview/navigate`，JSON 为 `{"direction":"previous"}` 或 `{"direction":"next"}`。
协议方向沿用页码顺序：`previous` 减小页码，`next` 增大页码；Windows 将按时间定义的按钮方向映射到该协议。
`200` 表示指令已入队，`409` 表示手机不在前台全屏预览或队列已满；认证规则与 `/push` 相同。
`POST /preview/state`（JSON `{}`）返回实际阅读状态，例如 `{"active":true,"page":2,"pageCount":8,"contentType":"text","moving":false}`。
页码从 1 开始，类型为 `text` 或 `image`，`moving` 表示翻页动画进行中；未打开前台全屏预览时返回 `active:false`、页码及总数为 `0`、类型为 `null`。
状态接口同样需要设备认证，不返回剪贴板正文或图片内容；退出遥控窗口后停止查询。

## 旧版局域网兼容

新安装和升级均默认关闭旧版 HTTP 收发；原有设备地址、端口和密钥会保留。Windows 添加设备默认使用配对加密连接。仍需连接旧设备时，必须分别在发送端和接收端明确开启兼容：

- Windows：设备编辑中的「允许旧版未加密发送」只影响该目标；偏好设置中的「允许旧版未加密接收」只影响本机 HTTP 接收。设置自动保存。
- Android：接收设置中的「旧版局域网兼容（未加密）」保存后生效。关闭时不打开旧版监听端口，也不发布旧版 mDNS 地址；配对接收服务独立运行。
- Mac Electron：托盘菜单中的「旧版局域网收发（未加密）」控制收发。可设置本机接收密钥；设置后接收器会验证该密钥。配对加密连接独立运行；只有明确选择旧版目标时，发送快捷键才会使用该兼容路径。

兼容模式只允许回环、私有局域网和链路本地地址，不允许公网或共享地址段。发送端固定本次解析出的局域网 IP，拒绝 HTTP 重定向。访问密钥用于访问校验，文本、截图和密钥仍以明文传输。未开启兼容的目标会提示「兼容未开启」，不会自动降级发送。Windows 的屏幕邀请接口与配对远控服务独立于旧版剪贴板接收开关。

Mac 接收端新增请求大小、UTF-8、超时和连接数限制。相关 Windows/Android/Mac 协议与迁移测试通过；Mac App 构建和实际界面未在本机验证，用户暂不要求 Mac 真机验收。

## 注意

- 旧版兼容仅适用于可信内网，须在两端明确开启：HTTP 为明文。访问密钥可以阻止未授权的 ClipRelay 请求，但不能加密文本或截图；密钥留空时，同网段其他设备可以往你的剪贴板推入文本或图片，也可能看到传输中的截图。
- Windows 端每次用 `Ctrl+C` 复制的文本都会自动发给已开启且允许发送的对端。复制密码、令牌等敏感
  内容前，请先从系统托盘退出 ClipRelay；鼠标右键菜单复制和 `Ctrl+Shift+C` 不会触发发送。
- Mac 之间可以使用 `.local` 主机名，避免 DHCP 导致 IP 变化。
- 部分 Windows/Android 环境无法稳定解析 `.local`，此时请使用局域网 IP，并在路由器中配置 DHCP 静态租约。
- mDNS 标准使用 `224.0.0.251:5353`（IPv4）或 `ff02::fb:5353`（IPv6）组播，只在当前链路内工作；ClipRelay 当前从发现结果中选择 IPv4 作为发送地址。访客 Wi-Fi、AP 隔离、部分 VPN、防火墙或路由器的组播过滤会导致扫描不到；这不影响按 IP 手动配置。
- 首次使用如 macOS 防火墙弹窗询问 ClipRelay 是否接受传入连接，选择允许。
- Android 13 及以上版本可能显示系统自带的剪贴板浮层；应用无法可靠关闭这个系统提示。
- Windows 安装器创建的防火墙规则只允许“专用网络”；请勿为了使用本工具把公共网络改成专用网络。

## License

原有 ClipRelay 源码采用 [MIT](LICENSE)。新增远控组件使用 GPLv3：
[客户端许可](android-app/remote-engine/COPYING)、[组件说明](android-app/remote-engine/NOTICE.txt)、
[电脑引擎许可](windows/remote-desktop/COPYING)。内嵌 Moonlight 后的 Android 组合程序按 GPLv3
要求发布，并提供完整对应源码与构建说明。Windows 包中的第三方引擎同样需要履行其 GPLv3
义务；源码版本见 `windows/remote-desktop/engine.json`。其他依赖保留各自许可。
