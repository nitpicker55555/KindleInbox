# 在 iPhone 和 iPad 的共享菜单加入「发送到 Kindle」

## 只有 iPhone 和 Kindle，直接用 Wi-Fi

1. 在 VeraDroid 安装 [纸上收件箱 1.13 或新版](https://github.com/nitpicker55555/KindleInbox/releases/latest/download/KindleInbox.apk)，允许访问文件。两台设备连上同一个可信 Wi-Fi。
2. 在 VeraDroid 打开「传输与管理」，用相机扫描屏幕上的二维码，按提示输入 PIN。也可以在 Safari 输入屏幕上显示的局域网地址。
3. 打开网页的文件管理，进入安卓存储的 `Books` 目录，在最外层上传 PDF、JPEG 或 PNG。Safari 页面可以先在共享选项里选 PDF，再存到「文件」。
4. 传完回到纸上收件箱，点「导入文件」选中该文件。Android 7–9 列出 Books 下支持的文件，新系统使用文件选择器。收件箱保存副本，原件留在 Books。勾选「自动打开新收到的文档」后，导入成功就会打开。

## 给共享菜单添加快捷指令

在 iPhone 或 iPad 上打开 [快捷指令安装页](https://puzhen.fun/kindle/ios/)，选一份已签名的模板。也可以从 GitHub 下载下列文件。用 Safari 下载后在「文件 → 下载项」打开，按提示填写设置并点「添加快捷指令」。系统可能会要求允许本地网络、运行脚本或访问你的域名。

- [Kindle-LAN.shortcut](https://github.com/nitpicker55555/KindleInbox/releases/latest/download/Kindle-LAN.shortcut) 通过同网 Mac 或 Linux 电脑发送。将 [工具包](https://github.com/nitpicker55555/KindleInbox/releases/latest/download/KindleInbox-tools.zip) 解压到用户主目录，保留 `~/KindleInbox-tools/`，按 [配对指南](../README.md#quickstart) 操作。开启电脑的 SSH 服务，导入时填电脑内网地址和用户名。再编辑「通过 SSH 运行脚本」，将它的 SSH 公钥追加到电脑上该用户的 `~/.ssh/authorized_keys`。默认端口 22，工具另放时改下方固定命令。保持电脑在线、阅读器亮屏。这条路径仅限局域网，设备离线时请等设备连通后重发。
- [Kindle-Relay.shortcut](https://github.com/nitpicker55555/KindleInbox/releases/latest/download/Kindle-Relay.shortcut) 适合 [已自建中转](relay.md) 的用户。导入时先填完整地址 `https://你的域名/v1/share`，再粘贴配对电脑 `~/.paper-inbox/ios-token` 的内容。模板会自动补上 Bearer 前缀。每份上限 32 MiB。出现 `"queued": true` 代表已排队，Kindle 下次联网收取。含令牌的快捷指令请仅供自己使用。

在「文件」「照片」或 Safari 里每次分享一项，选择添加的快捷指令。PDF、JPEG、PNG 按原格式发送，HEIC 转成 JPEG，Safari 网页转成 PDF。也可以把快捷指令改名为「发送到 Kindle」。如果 Safari 没有给出正文，在共享选项里先选 PDF。单独的 URL 文本先在浏览器打开。

已校验两个签名文件的动作与导入问题，验证了模拟阅读器签收和中转接口。iOS 共享菜单及 VeraDroid 扫码传输仍待真机验证。要从源码生成模板，在 Mac 上运行 `python3 ios/build.py`。脚本通过 macOS 的 `shortcuts sign --mode anyone` 签名，输出到 `build/`。模板只含空配置。

## 手动搭建（可选）

1. 先在电脑和阅读器完成 [配对](../README.md#quickstart)。在 iPhone 或 iPad 上打开「快捷指令」，点右上角「+」，命名为「发送到 Kindle」。
2. 在快捷指令的「详细信息」中开启「在共享表单中显示」。点顶部「接收」一行中的输入类型，先选「PDF」或「文件」。后面的文件变量选择「快捷指令输入」。
3. 按下面任一方案添加操作。在「文件」App 中选一个小 PDF，点「共享」，从操作列表选「发送到 Kindle」。可在「编辑操作」中将它加到个人收藏。

### 图片和网页

- JPEG 和 PNG 可以直接分享。相册常用 HEIC，建议复制一份快捷指令，接收类型改为「图像」，在发送前插入「转换图像」并选 JPEG，后续文件变量用转换后的图像。
- Safari 文章可以复制一份快捷指令，接收「Safari 浏览器网页」，先添加「制作 PDF」，把生成的 PDF 作为后续文件变量。也可以在 Safari 共享表单的「选项」中先选 PDF。单独的 URL 文本需要先在浏览器打开。

### 通过自建 HTTPS 中转

完成 [中转配置](relay.md)。这条快捷指令总是直接发给你的中转，可以离线排队。每份文件上限 32 MiB。

1. 添加「URL」操作，填入 `https://relay.example.com/v1/share`，域名换成自己的。
2. 添加「获取 URL 内容」，指向上一步 URL，展开更多选项。方法选 `POST`。
3. 在「标头」添加 `Authorization`，值为 `Bearer ` 后接电脑上 `~/.paper-inbox/ios-token` 的完整内容。两者之间有一个空格。令牌仅能写入共享接口。另加 `Content-Type`，值为 `application/octet-stream`。
4. 「请求体」选「文件」，点变量并选择前面的文件或转换结果。这里直接传文件字节。可选标头 `X-File-Name` 接收 URL 编码后的文件名，省略时自动生成 `iOS-xxxxxxxx` 加扩展名。
5. 添加「显示结果」，显示「获取 URL 内容」返回的数据。出现 `"queued": true` 表示已进入中转队列。唤醒阅读器检查是否收到。403 通常是令牌不匹配，415 表示文件需先转成 PDF、JPEG 或 PNG。

含令牌的快捷指令请仅供自己使用。换令牌后要同步更新服务端 `auth.json` 和快捷指令中的标头。

### 仅局域网，借助同网 Mac 或 Linux 电脑

这条快捷指令把文件送给局域网电脑，由电脑执行直传。三台设备需要同时在线，Kindle 保持亮屏。电脑脚本仅使用局域网，即使电脑已经配置了中转也如此。

1. 在这台电脑上用将要登录的账号完成配对，先用命令行试发一张图。Mac 在「系统设置 → 通用 → 共享 → 远程登录」启用 SSH，限定有权登录的用户。Linux 可使用已配置的 SSH 服务。记下电脑的内网地址、用户名和工具路径。
2. 在快捷指令中加入「Base64 编码」，输入用前一步的文件，选择编码，换行设为无。添加「通过 SSH 运行脚本」，填入电脑的局域网地址、SSH 端口和用户名。使用 SSH 密钥认证时，把该操作提供的公钥添加到电脑登录用户的 `~/.ssh/authorized_keys`。
3. 将 SSH 操作的「输入」设为 Base64 编码的结果，作为标准输入传给脚本。脚本栏只放下面这行固定命令。将文件路径改成电脑上的绝对路径，必要时将 `python3` 换为 Python 的绝对路径。保持编码结果在输入变量中。

```sh
python3 '/实际工具目录/kindle-push/scripts/ios_lan.py'
```

4. 添加「显示结果」显示 SSH 的输出。首次运行按系统提示授权本地网络、SSH 连接或运行脚本。看到文件名和「已签收」后检查阅读器。文件在收件箱中按这台电脑的设备名归类。

苹果使用手册 · [从其他 App 启动快捷指令](https://support.apple.com/zh-cn/guide/shortcuts/apd163eb9f95/ios) · [在快捷指令中使用 API](https://support.apple.com/zh-cn/guide/shortcuts/apd58d46713f/ios)
