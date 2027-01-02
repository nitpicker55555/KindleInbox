---
name: kindle-push
description: 把用户指定的文件、图片、PDF 或网页发到已配对的纸上收件箱，或查询 Kindle 签收状态。
---

从本文件所在目录运行 `python3 scripts/push.py`。使用已有的 `~/.paper-inbox/` 或 `PAPER_INBOX_HOME`，缺少配对时请先按发行包 README 在电脑上执行 `python3 setup.py` 并完成阅读器导入。不要显示或复制私有配置内容给其他人。

- 把明确指定的本地文件绝对路径或 HTTP(S) 网页作为独立参数传入。使用参数数组传值。支持多项，默认在 Kindle 打开最后一项。仅保存加 `--quiet`。
- arXiv 论文直接传 /pdf/、/abs/ 或 /html/ 链接（可含版本号）。默认提取官方 HTML 全文并内嵌图表，支持离线翻页和调整字号。缺少正文或图表时自动改发 PDF。明确要原版 PDF 时用 --raw 加 /pdf/ 地址。
- 默认网页转 PDF，需 Chrome 和 Node.js。传独立 HTML 加 `--raw`。给单项指定显示名称用 `--name`，保留扩展名。已下载的网页可用 `--source-host` 指定域名。
- 默认优先直传。只有用户要求直接排队且配置了服务器时才指定 `--queue`。
- `--progress` 开启逐行 JSON 进度。以最终行和退出码判断结果，标准错误会打印任务 ID。`received` 有时间戳表示 Kindle 已签收，只有 `ready` 表示中转已排队。查询最近任务用 `--status`，查单个任务用 `--status --id 任务ID`。
- 如果传输中断，先查任务状态。对相同的文件、显示名称和打开方式可用原 `--id` 重试。网页重新渲染可能改变内容，先核实回执。仅局域网模式失败时请用户唤醒 Kindle，并确认同网和配对。
