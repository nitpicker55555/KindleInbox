# 用安卓手机或平板分享到 Kindle

首次配置需要一台能运行 Python 3.9+ 和 OpenSSL 的 Mac 或 Linux 电脑。配对完成后，手机可独立发送文件。

## 安装和配对

1. 在电脑解压 [电脑工具包](https://github.com/nitpicker55555/KindleInbox/releases/latest/download/KindleInbox-tools.zip)，在含 `setup.py` 的目录运行 `python3 setup.py`。已经执行过的用户直接使用原来的 `~/.paper-inbox/`。两个设备必须用同一组配对文件。
2. 进入 Kindle 的 VeraDroid（Android 7+），复制 [KindleInbox.apk](https://github.com/nitpicker55555/KindleInbox/releases/latest/download/KindleInbox.apk) 和 `kindle-inbox.json` 到设备的 `Download/`。从文件管理器点 APK 安装，按系统提示允许该来源安装。首次打开「纸上收件箱」时，旧系统需允许访问存储。
3. 点收件箱标题栏的「设置 → 选择配对文件」，打开 `kindle-inbox.json`。若旧版 Android 缺少文件选择器，点「从 Download 目录导入」，文件名需完全一致。确认中转地址留空，点「保存设置」。
4. 在 Android 9 或更高版本的手机或平板安装 [KindleShare.apk](https://github.com/nitpicker55555/KindleInbox/releases/latest/download/KindleShare.apk)，把 `kindle-share.json` 单独复制到这台发送设备。打开桌面图标「发送到 Kindle」，点「选择配对文件」，选择该 JSON，点「保存设置」。该文件含发送私钥。两台设备导入完成后，可删除各自下载目录里的 JSON。
5. 把两台设备连到同一局域网，保持 Kindle 解锁并打开收件箱。在手机相册选一张图，点「分享 → 发送到 Kindle」。部分应用要先点「更多」或「系统分享」。看到「Kindle 已签收」后，在阅读器中确认图片。

如果使用 ADB 安装，可用 `adb -s 设备序列号 install -r KindleInbox.apk` 安装阅读端。手机端替换为它自己的序列号和 `KindleShare.apk`。

## 日常使用

- 在相册、文件管理器或 PDF 阅读器选一个或多个文件后分享。发送端显示发送和接收进度，最后一项会请求自动打开。
- 在浏览器点「分享」。知乎和微信如只出现应用内联系人，先在浏览器打开链接再用系统分享。发送端会尝试提取网页正文。遇到登录要求或页面缺失，可从浏览器打印为 PDF 再分享。
- 在支持文本分享的应用中选中文字再分享，可把文本存成 HTML。包含网址的分享文本会尝试打开链接。
- 想在外面发送或在设备休眠时排队，请按 [自建中转](relay.md) 配置。回到仅局域网时，两端分别点「仅使用局域网 → 保存设置」，电脑执行 `python3 setup.py --relay ''`。

## 常见问题

| 现象 | 检查方法 |
| --- | --- |
| 找不到分享入口 | 确认发送设备安装了 KindleShare，打开过一次「发送到 Kindle」。用系统相册分享一张 JPEG 验证。 |
| 找不到阅读器 | 先打开收件箱并亮屏。确认配对文件来自相同目录。访客 Wi-Fi、热点隔离或 VPN 可能阻断 UDP 18644 广播和阅读器的 TCP 回连。 |
| 传完没弹出阅读页 | 检查「自动打开新收到的文档」、锁屏状态以及系统后台拉起限制。查看收件箱最近文件。 |
| 已排队 | 文件已到自建服务器。唤醒 Kindle，检查网络和收件设置后点「立即同步」。 |
| 不能覆盖安装 | 同包名升级需要相同签名。清除数据或卸载前请先导出要保留的笔迹与标注。 |

[回到快速开始](../README.md#quickstart)
