# 纸上收件箱 · Kindle Inbox

纸上收件箱和「发送到 Kindle」跟随 Android 系统语言，支持简体中文和英语。

Kindle Inbox and Send to Kindle follow your Android language preferences. English and Simplified Chinese are available. To pair, open Settings → Choose pairing file, import the file created by setup.py and tap Save settings.

在电脑或手机上分享网页、PDF 和图片，用装有 VeraDroid 的 Kindle 横向翻页、手写和标注。

[产品页面](https://puzhen.fun/kindle/) · [下载最新版](https://github.com/nitpicker55555/KindleInbox/releases/latest) · [Android 分享](docs/android.md) · [iPhone / iPad 快捷指令](docs/ios.md) · [自建中转](docs/relay.md)

<p><img src="site/reader.png" alt="左右翻页与手写工具" width="32%"> <img src="site/quote.png" alt="摘录原文与注释" width="32%"> <img src="site/settings.png" alt="收件设置" width="32%"></p>

阅读端需要能安装 Android APK 的环境，Kindle 上请先进入 VeraDroid。原生 Kindle 系统无法安装 APK。手写笔侧键、墨水屏刷新和 VeraHome 锁屏壁纸取决于设备支持。

<a id="quickstart"></a>

## 首次配对与试发

1. 在 Mac 或 Linux 上下载并解压 [KindleInbox-tools.zip](https://github.com/nitpicker55555/KindleInbox/releases/latest/download/KindleInbox-tools.zip)，打开其中含 `setup.py` 的目录。需要 Python 3.9+ 和 OpenSSL 命令行。Linux 还需要 iproute2。
2. 在该目录运行 `python3 setup.py`。首次运行会在 `~/.paper-inbox/` 生成一组私有配对文件。在 macOS 访达按 ⇧⌘G 输入这个目录即可找到文件。
3. 在 Kindle 的 Android 环境中安装 [KindleInbox.apk](https://github.com/nitpicker55555/KindleInbox/releases/latest/download/KindleInbox.apk)（Android 7+）。打开「纸上收件箱」，在旧系统上授予文件存储权限。把 `kindle-inbox.json` 复制到阅读器，在「设置 → 选择配对文件」导入，保留空的中转地址，点「保存设置」。旧系统没有文件选择器时，可把文件放在 `Download/`，点「从 Download 目录导入」。
4. 保持阅读器亮屏并解锁，让两台设备连接同一 Wi-Fi。在电脑工具目录运行下面的命令发送一张随包附带的示例图。发送结果包含 `received` 时间戳，阅读器会在允许时自动打开图片。

```sh
python3 kindle-push/scripts/push.py --progress site/reader.png
python3 kindle-push/scripts/push.py --status
```

安卓手机或平板安装 [KindleShare.apk](https://github.com/nitpicker55555/KindleInbox/releases/latest/download/KindleShare.apk)（Android 9+），打开「发送到 Kindle」，导入同一目录里的 `kindle-share.json`。配对后手机可独立发送。iPhone 和 iPad 可以 [下载已签名的共享菜单快捷指令](https://puzhen.fun/kindle/ios/)，通过同网电脑或自建 HTTPS 中转发送。也可以直接扫描 VeraDroid「传输与管理」二维码，上传到安卓 Books 目录，再在收件箱点「导入文件」。扫码导入只需要手机和 Kindle。详见 [Android](docs/android.md) 和 [iOS](docs/ios.md)。

## 传输与阅读

- 「最近在读」在文件、标注、收藏上方，横向滑动可浏览最近打开的 8 份文件。点卡片继续阅读。页码和总页数在渲染后更新，累计时长只计算阅读器在前台显示内容的时间。旧版本留下的页码仍可用，阅读时间从升级后开始记录。
- 默认只走局域网。发送端广播带验证信息的发现请求，阅读器验证后通过 TLS 回连。设备休眠、访客网络隔离或防火墙阻止回连时，直传会失败。唤醒设备后重新发送。
- 需要跨网或离线投递时，在电脑和设备上配置自己的 HTTPS 中转。电脑和安卓分享端优先直传，失败后才上传排队。阅读器亮屏时保持长轮询，唤醒后同步。签收成功会触发服务器删除文件正文。[部署和关闭步骤](docs/relay.md)
- 收件箱可按日期、设备、类型和网站来源筛选，支持收藏、长按多选删除和统一回看标注。收到多份文件时默认请求打开最后一份。阅读器可关闭「自动打开新收到的文档」，系统后台启动限制也可能要求先打开收件箱。
- PDF、HTML 和图片可直接阅读。长按文字并拖动选择范围，可添加文字注释。扫描件等缺少文字层的页面可保留截图摘录。手写、批注保存在阅读器本地，可从悬浮工具栏导出当前页。长按已打开的图片可编辑锁屏壁纸。

## PDF 文内跳转

在「翻页」模式下，用手指轻点 PDF 内带有跳转目标的目录、引用、图表编号或翻页按钮。点底栏「返回原页」或系统返回键可以逐次回到之前的位置。长按文字可标注，点已有标注可查看注释。阅读器只处理同一份 PDF 内的页面跳转，网页链接保持禁用。

In **Read** mode, tap an internal PDF link or navigation button with your finger. Use **Go back** or the system Back action to retrace jumps. Long-press to highlight text. External links are disabled.

## 阅读 arXiv 论文

把论文的 PDF、摘要或 HTML 链接交给电脑端发送脚本，也可以在 ClipEasy 1.5.1 面板里选中链接按 ⌘K。两种方式都需要 1.15.0 或更新的电脑工具包。

```bash
python3 kindle-push/scripts/push.py 'https://arxiv.org/pdf/2210.03629'
python3 kindle-push/scripts/push.py --raw 'https://arxiv.org/pdf/2210.03629'
```

第一条命令使用 arXiv 提供的 HTML 全文并嵌入配图。链接中的版本号会保留，缺少网页正文或图像时自动改发对应 PDF。第二条命令保留原版 PDF。旧版 WebView 会以 TeX 文本显示部分公式。需要核对原始页码或复杂排版时可打开原版 PDF，若旧版 Android 有缺字，可开启侧栏「兼容显示」。

打开 HTML 后，点侧栏「字号」选择 80% 到 200%。阅读器记住每份文件的字号，重新分页时尽量停在原文附近。翻页会提前准备相邻一页，长按选字时才计算文字位置。手写和标注与书写时的字号绑定。切回该字号即可看见，点「标注」列表中的条目也会恢复对应字号和页码。已有标注对应 100%。

Send an arXiv PDF, abstract or HTML link with the desktop tools to get a reflowable article with offline figures. Use `--raw` with a PDF link for the original layout. Change **Text size** in the sidebar. Ink and highlights stay with their original text size. Opening a saved highlight restores its layout. Use **Compat** if older Android versions omit embedded PDF text.

## 标注与 AI 对话

1. 长按选中文字，或点侧栏「框选」后在图片、扫描件或图表上拖出矩形。点「AI 解释」即可阅读中文详解。可以在「设置 → AI 设置」修改或恢复系统提示词。
2. 在页面底部输入问题，点「发送追问」。左右滑动或点「上一页 / 下一页」连续翻阅每轮问答，页码按屏幕大小计算。「首轮」和「最新」可直接跳转。标题、列表、代码、粗体和表格按 Markdown 排版。
3. 点「返回标注」继续编辑自己的注释，点「保存」。以后从原页或「标注」列表打开该标注，点「查看 AI 对话」即可离线回看。重新解释会开始一段新对话，旧记录仍可翻阅。删除标注或文件会一并删除关联对话。

需要结合全文时，在标注中勾选「将全文一并发给 DeepSeek」。此选项默认关闭，按文件记忆，适用于解释和后续追问。PDF 会上传整份原件，图片上传原图，网页发送所有分页的可读文字。解释网页中的图表时可另行框选图像。上传文件在 DeepSeek 一小时后过期，PDF 图文解析可能额外计费。

生成回复需要联网，并在自建中转上启用 DeepSeek。个人注释保存在本机。局域网直传和普通标注可独立使用。[中转配置说明](docs/relay.md#ai)

Highlight text or use **Select** to crop an image. Choose **Explain with AI**, then **Ask follow-up**. Swipe left or right through the whole conversation, including Markdown tables. Open a highlight and choose **View AI conversation** to read it offline. Edit the default Chinese instructions under **Settings → AI settings**. New replies require a paired HTTPS relay with a server-side DeepSeek key. Personal notes stay on your reader. Enable **Include the full document for DeepSeek** per file to attach the PDF, original image or complete readable HTML text to explanations and follow-ups. Crop a chart to include it with the text. Uploaded files expire after one hour. PDF parsing may cost extra.

## 命令行与 Agent

```sh
python3 kindle-push/scripts/push.py '文章.pdf' '照片.jpg'
python3 kindle-push/scripts/push.py --raw '文章.html'
python3 kindle-push/scripts/push.py 'https://example.org/'
python3 kindle-push/scripts/push.py --quiet '报告.pdf'
python3 kindle-push/scripts/push.py --status --id 任务ID
```

除 arXiv 论文外，默认把网页和本地 HTML 排版成 PDF，需要 Node.js 18+ 和 Chrome，可用 `CHROME_BIN` 指定浏览器。`--raw` 保留 HTML，适合内嵌样式和图片的独立网页。阅读器离线显示，外部资源、登录和动态加载的正文可能缺失。PDF 和图片链接按实际响应发送。其他文件可保存，打开时可能需要关联应用。

`--quiet` 关闭此次自动打开，`--progress` 在最终结果之前逐行输出 JSON 进度。`--queue` 强制使用已配置的中转。`--id` 接受 32 位小写十六进制任务 ID，重试相同内容时可以复用。接入说明见 [kindle-push/SKILL.md](kindle-push/SKILL.md)。

## 配对数据

每组配置供一台阅读器和可信发送设备使用。`PAPER_INBOX_HOME` 可以指定其他私有配置目录。导入成功后删除设备下载目录里的配对文件，备份电脑上的配置目录。它包含发送密钥、配对凭据和 iOS 令牌，请勿公开或提交到仓库。中转能读取排队中的文件和元数据，请选择自己信任的服务器。笔迹和注释仅在本机保存，清除应用数据、卸载或删除文件前请先导出需要的内容。

## 从源码构建

完整源码包含 `ios/build.py` 快捷指令生成器、`android/` 阅读端、`android/pad/` 分享端、`android/shared/` 配对界面、`server/` 自托管队列、`kindle-push/` 发送脚本和 `site/` 官网。电脑工具包可直接运行，构建 APK 请使用完整仓库。

安装 JDK 17、Android SDK Platform 35、Build Tools 35.0.0 和 curl。将 `JAVA_HOME` 指向 JDK，`ANDROID_HOME` 指向 SDK，运行以下命令。

```sh
python3 android/build.py
python3 android/build.py --pad
```

脚本会下载并校验 PdfBox-Android、Markwon 和 commonmark-java，生成 `build/KindleInbox.apk` 和 `build/KindleShare.apk`。首次构建会在 `~/.paper-inbox-signing/` 生成本地签名，可用 `PAPER_SIGNING_DIR` 指定其他目录。后续覆盖安装需要沿用同一签名。自行构建的 APK 和 Releases 签名不同。

## 许可

项目原创代码使用 [MIT 许可证](LICENSE)。阅读端内置 PdfBox-Android 2.0.27.0、Markwon 4.6.2 和 commonmark-java 0.13.0。第三方许可和声明随阅读端 APK 分发，详见 [PDFBox.txt](android/licenses/PDFBox.txt) 和 [Markdown.txt](android/licenses/Markdown.txt)。
