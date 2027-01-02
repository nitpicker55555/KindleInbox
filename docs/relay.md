# 自建 HTTPS 中转

默认的局域网直传只需 [首次配对](../README.md#quickstart)。希望跨网发送或在 Kindle 休眠时暂存文件，可在可信服务器部署以下服务。一份数据目录对应一台阅读器和一组发送端。需要 Python 3.9+、域名和阅读器信任的 HTTPS 证书。

## 生成配置

在原先配对的电脑上，从解压后的工具目录运行下列命令。用你的域名替换 `relay.example.com`。重复运行会沿用原有配对密钥。

```sh
python3 setup.py --relay https://relay.example.com
```

服务端只需要 `server/relay.py` 和 `~/.paper-inbox/auth.json`。后者包含配对、发送与 iOS 上传令牌的摘要。将这两个文件通过 SSH 拷到服务器上同一个专用用户可读的目录。原始令牌、客户端配对 JSON 和 TLS 直传私钥留在配对设备。

## 启动服务

以下示例使用 Linux 系统的普通用户和 Caddy。假设当前用户目录中有 `relay.py` 和 `auth.json`。

```sh
install -d -m 700 "$HOME/paper-inbox/data"
install -m 600 auth.json "$HOME/paper-inbox/data/auth.json"
install -m 600 relay.py "$HOME/paper-inbox/relay.py"
python3 "$HOME/paper-inbox/relay.py"
```

默认监听 `127.0.0.1:18642`，数据在脚本同目录的 `data/` 中，可用 `KINDLE_PORT` 和 `KINDLE_DATA` 修改。另开终端执行 `curl -fsS http://127.0.0.1:18642/health`，预期返回 `{"ok": true}` 或等价 JSON。

要随系统自动运行，可结束前台测试进程，把下面内容保存到 `~/.config/systemd/user/paper-inbox.service`。按实际环境调整 Python 路径。

```ini
[Unit]
Description=Paper Inbox relay

[Service]
ExecStart=/usr/bin/python3 %h/paper-inbox/relay.py
Restart=on-failure
UMask=0077

[Install]
WantedBy=default.target
```

```sh
systemctl --user daemon-reload
systemctl --user enable --now paper-inbox
loginctl enable-linger "$USER"
```

## 接入 HTTPS

将域名指向服务器，允许 Caddy 使用 80/443。在 Caddyfile 中加入以下站点块并重载 Caddy。保留完整的 `/v1/` 路径和 Authorization 标头。使用其他反代时，长轮询读取超时建议至少 40 秒，允许 32 MiB 的 iOS 文件请求和 4 MiB 的分片上传。

```caddyfile
relay.example.com {
    reverse_proxy 127.0.0.1:18642
}
```

在电脑执行 `curl -fsS https://relay.example.com/health`。使用完整且受信任的证书链，尤其注意老版本 Android 的根证书兼容性。

## 连接、验证与关闭

1. 阅读器打开「纸上收件箱 → 设置」，安卓手机打开「发送到 Kindle」。两端分别填相同的 `https://relay.example.com` 并保存。也可重新导入各自更新后的配对 JSON。首次同步时阅读器自动注册。
2. 在工具包目录用下面的命令强制走一次中转。`ready` 有值表示已入队，`received` 有值表示阅读器已签收。日常发送省略 `--queue` 即恢复局域网优先。

```sh
python3 kindle-push/scripts/push.py --queue site/reader.png
python3 kindle-push/scripts/push.py --status
```

3. 关闭中转前先确认待收文件已签收。在电脑执行 `python3 setup.py --relay ''`，并在两端分别点「仅使用局域网 → 保存设置」。已创建的 [iOS 中转快捷指令](ios.md) 仍会使用其中填写的地址，可切换到局域网 SSH 方案。

<a id="ai"></a>

## 可选的 DeepSeek 标注解释

1. 将服务器上的 `relay.py` 更新到 1.15.0 或更高版本，沿用已有的数据目录和 `auth.json`，然后重启中转。确认服务器可通过 HTTPS 连接 `api.deepseek.com`。反向代理需允许 `POST /v1/explain`，读取超时建议至少 100 秒。
2. 用运行中转的用户在 `KINDLE_DATA` 目录新建 `deepseek-key`，权限设为 600。文件只写一行自己的 DeepSeek API 密钥。默认示例路径为 `~/paper-inbox/data/deepseek-key`。服务每次请求时读取，更新密钥即时生效，移走文件即可停用。只在服务器保存该文件。
3. 阅读端保存中转配置并成功同步一次后，打开标注点「AI 解释」。模型使用 `deepseek-flash`，费用由中转所用的 DeepSeek 账户承担。若提示配置密钥，请核对服务版本、阅读器配对状态和密钥文件位置。

接口只接受已配对阅读器的设备令牌。点解释时，阅读器把提示词和选中的文字或框选图片通过中转发送给 DeepSeek。追问时会附带问题、当前解释和最近最多 12 轮追问（按长度裁剪）。对话保存在阅读器本地。个人注释始终保存在阅读器中。

To enable AI, update and restart the relay, then save one DeepSeek API key in `deepseek-key` inside the relay data directory (mode 600, owned by the service account). Allow outbound HTTPS to `api.deepseek.com`. Sync the paired reader and choose **Explain with AI**. The relay sends the prompt, selected text or cropped image, and recent conversation for follow-ups to DeepSeek. Removing the key disables new requests. Saved conversations remain readable offline.

## 存储与重新配对

- 服务端通过 HTTPS 接收明文文件，保存在私有数据目录中。签收后删除对应正文，SQLite 保留任务状态、时间、文件名、摘要和来源等元数据。未完成上传和未签收的文件会持续占用空间。按可用磁盘设置容量限制并保管好备份。
- 清除阅读器数据或更换设备后，原服务器可能提示「已配对其他设备」。确认旧设备已停用，停止服务并备份整个数据目录。只清除阅读器绑定可在服务器运行 `sqlite3 "$HOME/paper-inbox/data/inbox.db" 'DELETE FROM device WHERE n=1'`，再启动服务，让新设备导入原阅读端配置并同步。已排队文件会交给新绑定的设备。
- 如果配对材料泄露，在电脑上用全新的私有目录重新执行 `setup.py`，服务端更换 `auth.json` 并清除旧阅读器绑定，重新启动服务，在所有设备重新配对。

### 整份文档上下文（1.15.0）

阅读器勾选全文后，对 PDF 发送原件，图片发送原图，HTML 发送所有分页的可读正文。框选会额外发送选中的 JPEG。将反向代理配置为允许下列接口及对应大小的请求体。

- 仅已配对的阅读器可访问 GET 和 PUT /v1/context/{sha256}，摘要为上传内容的小写 SHA-256。GET 返回 state，取值为 missing、processing、ready 或 failed。失败时 error 为 HTTP 状态码。
- 缺少文件或手动重试时用 PUT 发送原始字节，并给出 Content-Length、X-Document-Type。格式和上限分别为 pdf 100 MiB、txt 8 MiB（UTF-8）、jpg/png/webp/bmp/gif 64 MiB。中转边接收边校验，使用临时文件异步上传 DeepSeek，完成后关闭临时文件。仅在内存中短期保留处理状态、摘要和文件引用。
- 阅读器在处理期间轮询 GET。ready 后，在每次 POST /v1/explain 的 JSON 中附上 document（摘要）和 page（阅读器的当前页，从 1 开始）。409 表示引用已过期，重新检查文件后再试。上传到 DeepSeek 的文件设置 3600 秒有效期，后续提问可复用。PDF 图文解析可能额外计费，实际可用篇幅还受模型上下文限制。

Allow authenticated GET and PUT on /v1/context/{sha256} for full-document requests. The reader uploads the PDF, original image or UTF-8 article text. The relay verifies the digest and uses a temporary file for processing. Only a short-lived reference is cached in memory. Attachments expire on DeepSeek after one hour. Parsing may incur an additional charge. [DeepSeek document parsing](https://api-docs.deepseek.com/guides/document_parsing/)
