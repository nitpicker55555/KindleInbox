#!/usr/bin/env python3
"""Send private documents to the paired Kindle over LAN or an optional self-hosted queue."""
import argparse
import hashlib
import http.client
import json
import mimetypes
import re
import shutil
import os
import subprocess
import sys
import tempfile
import time
import uuid
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.parse import quote, unquote, urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener, urlopen

import arxiv_article
import local_send

CONFIG = Path(os.environ.get('PAPER_INBOX_HOME', Path.home() / '.paper-inbox')).expanduser()
TOKEN = CONFIG / 'sender'
ENDPOINT = ''
CHUNK = 4 * 1024 * 1024


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


def sending(data, report):
    view = memoryview(data)
    step = 32 * 1024
    last = 0
    for start in range(0, len(data), step):
        yield view[start:start + step]
        now = time.monotonic()
        if now - last >= 0.15 or start + step >= len(data):
            report(min(start + step, len(data)))
            last = now


def api(route, data=None, *, endpoint=None, report=None):
    endpoint = endpoint or ENDPOINT
    headers = {'Authorization': 'Bearer ' + TOKEN.read_text().strip(), 'User-Agent': 'KindlePush/1.0'}
    method = 'GET'
    if isinstance(data, dict):
        data = json.dumps(data, ensure_ascii=False).encode()
        headers['Content-Type'] = 'application/json'
        method = 'POST'
    elif isinstance(data, bytes):
        headers['Content-Type'] = 'application/octet-stream'
        method = 'PUT'
        if report:
            headers['Content-Length'] = str(len(data))
            data = sending(data, report)
    request = Request(endpoint + route, data=data, headers=headers, method=method)
    with build_opener(NoRedirect).open(request, timeout=90) as reply:
        return json.load(reply)


def retryable(error):
    return not isinstance(error, HTTPError) or error.code >= 500 or error.code in (408, 429)


def status(ident=None):
    if ident:
        local = local_send.receipt(TOKEN.parent, ident)
        if local:
            return local
    route = '/status/' + ident if ident else '/status'
    if ident and not ENDPOINT:
        raise ValueError('未找到此任务的局域网回执')
    result = api(route) if ENDPOINT else {'jobs': [], 'last_seen': None}
    if not ident:
        jobs = result['jobs'] + local_send.recent(TOKEN.parent)
        result['jobs'] = sorted(jobs, key=lambda row: row['created'], reverse=True)[:30]
    return result


def safe_name(name):
    name = re.sub(r'[\x00-\x1f/\\:\x7f]', ' ', name).strip(' .') or '文件'
    suffix = Path(name).suffix[:18]
    if len(name.encode()) > 210:
        return name.encode()[:180].decode('utf-8', 'ignore') + suffix
    return name


def render(url, folder):
    chrome = Path(__file__).with_name('webpdf.mjs')
    run = subprocess.run(['node', str(chrome), url, str(folder)], stdout=subprocess.PIPE, text=True)
    page = folder / 'page.pdf'
    if run.returncode or not page.exists() or page.stat().st_size < 200:
        raise ValueError('网页转 PDF 失败')
    return page, safe_name((run.stdout.strip() or urlsplit(url).hostname) + '.pdf'), urlsplit(url).hostname


def prepare(value, folder, raw):
    url = urlsplit(value)
    if url.scheme not in ('http', 'https'):
        file = Path(value).expanduser().resolve(strict=True)
        if not file.is_file():
            raise ValueError('请选择文件，文件夹可先压缩')
        if not raw and file.suffix.lower() in ('.html', '.htm'):
            return render(file.as_uri(), folder)
        return file, safe_name(file.name), None
    if not url.hostname or '@' in url.netloc:
        raise ValueError('请输入不含账号密码的 HTTP(S) URL')
    paper = arxiv_article.paper_id(url)
    if paper and not raw:
        file, name = arxiv_article.prepare(paper, folder)
        return file, safe_name(name), 'arxiv.org'
    # urllib expects ASCII request targets. Preserve escapes in already encoded links.
    host = url.hostname.encode('idna').decode('ascii')
    if ':' in host:
        host = '[' + host + ']'
    if url.port is not None:
        host += ':' + str(url.port)
    safe = "/%:@!$&'()*+,;="
    value = url._replace(netloc=host, path=quote(url.path, safe),
                         query=quote(url.query, safe + '?'), fragment=quote(url.fragment, safe + '?')).geturl()
    try:
        response = urlopen(Request(value, headers={'User-Agent': 'Mozilla/5.0 KindlePush/1.0'}), timeout=35)
    except (URLError, TimeoutError):
        if raw:
            raise
        return render(value, folder)
    with response:
        mime = response.headers.get_content_type()
        final_host = urlsplit(response.url).hostname
        if raw or mime not in ('text/html', 'application/xhtml+xml'):
            name = response.headers.get_filename() or Path(unquote(urlsplit(response.url).path)).name or '下载'
            if mime == 'application/pdf' and not name.lower().endswith('.pdf'):
                name += '.pdf'
            elif not Path(name).suffix:
                name += mimetypes.guess_extension(mime) or ''
            dest = folder / 'download'
            with dest.open('wb') as output:
                shutil.copyfileobj(response, output)
            length = response.headers.get('Content-Length')
            if length and dest.stat().st_size != int(length):
                raise ValueError('源文件下载中断')
            if mime in ('text/html', 'application/xhtml+xml'):
                if Path(name).suffix.lower() not in ('.htm', '.html'):
                    name += '.html'
                return dest, safe_name(name), final_host
            return dest, safe_name(name), None
    page, name, _ = render(value, folder)
    return page, name, final_host


def upload(file, name, auto, ident, progress=False, direct=True, source_host=None, allow_queue=True):
    sha = hashlib.sha256()
    with file.open('rb') as src:
        for block in iter(lambda: src.read(CHUNK), b''):
            sha.update(block)
        size = src.tell()
        meta = dict(id=ident, name=name, size=size, sha256=sha.hexdigest(), auto=auto,
                    **local_send.identity(TOKEN.parent))
        if source_host:
            host = source_host.lower().rstrip('.').encode('idna').decode('ascii')
            if re.fullmatch(r'[a-z0-9][a-z0-9.-]{0,252}', host):
                meta['source_host'] = host
        previous = local_send.receipt(TOKEN.parent, ident)
        if previous:
            if any(previous[k] != meta[k] for k in ('name', 'size', 'sha256', 'auto')):
                raise ValueError('该任务 ID 已用于其他文件')
            return previous
        if direct:
            try:
                delivered = local_send.send(TOKEN, src, meta, progress)
            except (OSError, subprocess.SubprocessError) as error:
                print('局域网直传中断：' + type(error).__name__, file=sys.stderr)
                delivered = None
            if delivered:
                try:
                    local_send.save(TOKEN.parent, delivered)
                except OSError:
                    print('Kindle 已签收，本机回执写入失败', file=sys.stderr)
                return delivered

        def report(sent):
            print(json.dumps({'id': ident, 'size': size, 'sent': offset + sent}), flush=True)

        if not allow_queue or not ENDPOINT:
            raise ValueError('仅局域网模式。请保持阅读器亮屏并在同一网络内，检查配对设置。')
        endpoint = ENDPOINT
        attempt = 0
        while True:
            try:
                row = api('/jobs', meta, endpoint=endpoint)
                if row['ready']:
                    return row
                offset = row['offset']
                src.seek(offset)
                if progress:
                    report(0)
                while src.tell() < size:
                    offset = src.tell()
                    data = src.read(CHUNK)
                    if not data:
                        raise ValueError('上传时源文件已改变')
                    result = api(f'/jobs/{ident}/{offset}', data, endpoint=endpoint, report=report if progress else None)
                    if result['offset'] != src.tell():
                        raise ValueError('服务器写入长度不一致')
                return api(f'/jobs/{ident}/finish', {}, endpoint=endpoint)
            except (OSError, http.client.HTTPException) as error:
                if not retryable(error):
                    raise
                if attempt == 3:
                    raise
                time.sleep(2 ** attempt)
                attempt += 1


def main():
    parser = argparse.ArgumentParser(description='推送文件或网页到 Kindle')
    parser.add_argument('items', nargs='*')
    parser.add_argument('--status', action='store_true')
    parser.add_argument('--progress', action='store_true', help='在上传结果前输出逐行 JSON 字节进度')
    parser.add_argument('--queue', action='store_true', help='跳过局域网直传，交给离线队列')
    parser.add_argument('--source-host', help='网页来源域名，例如 mp.weixin.qq.com')
    parser.add_argument('--quiet', action='store_true', help='只保存，收到后不自动打开')
    parser.add_argument('--raw', action='store_true', help='保留网址的原始内容')
    parser.add_argument('--name', help='指定文件名，含扩展名')
    parser.add_argument('--id', help='重复提交同一个文件时沿用上一次的任务 ID')
    global ENDPOINT
    args = parser.parse_args()
    if not TOKEN.is_file():
        parser.error('请先运行 python3 setup.py')
    ENDPOINT = json.loads((CONFIG / 'settings.json').read_text())['server']
    if ENDPOINT and not ENDPOINT.startswith('https://'):
        parser.error('中转地址必须使用 HTTPS')
    if args.queue and not ENDPOINT:
        parser.error('尚未配置中转服务器')
    if args.id and not re.fullmatch('[0-9a-f]{32}', args.id):
        parser.error('无效的任务 ID')
    if args.status:
        print(json.dumps(status(args.id), ensure_ascii=False, indent=None if args.id else 2))
        return
    if not args.items or ((args.name or args.id or args.source_host) and len(args.items) != 1):
        parser.error('请提供文件或网址，--name、--id 和 --source-host 仅适用于单项')
    for index, item in enumerate(args.items):
        with tempfile.TemporaryDirectory(prefix='kindle-push-') as temp:
            file, name, source_host = prepare(item, Path(temp), args.raw)
            ident = args.id or uuid.uuid4().hex
            print('任务 ID ' + ident, file=sys.stderr, flush=True)
            auto = not args.quiet and index == len(args.items) - 1
            target = args.name or name
            if file in (Path(temp) / 'paper.html', Path(temp) / 'paper.pdf'):
                target = str(Path(target).with_suffix(file.suffix))
            if file == Path(temp) / 'page.pdf' and Path(target).suffix.lower() in ('.html', '.htm'):
                target = str(Path(target).with_suffix('.pdf'))
            row = upload(file, safe_name(target), auto, ident, progress=args.progress, direct=not args.queue,
                         source_host=args.source_host or source_host)
            print(json.dumps(row, ensure_ascii=False), flush=True)


if __name__ == '__main__':
    try:
        main()
    except (OSError, ValueError, http.client.HTTPException) as error:
        sys.exit(f'推送服务错误：{error}')
