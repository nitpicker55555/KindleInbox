#!/usr/bin/env python3
"""Create private pairing profiles once. Re-running changes only the relay URL."""
import argparse
import base64
import hashlib
import hmac
import json
import os
from pathlib import Path
import secrets
import subprocess
import tempfile
from urllib.parse import urlsplit


def endpoint(value):
    if not value:
        return ''
    url = urlsplit(value)
    if (url.scheme != 'https' or not url.hostname or url.username is not None or
            url.query or url.fragment or url.path.rstrip('/') not in ('', '/v1') or
            any(c.isspace() or c == '\\' for c in value)):
        raise ValueError('请输入 https://你的域名 或留空')
    if url.port == 0:
        raise ValueError('端口无效')
    return 'https://' + url.netloc + '/v1'


def write_json(dest, data):
    with tempfile.NamedTemporaryFile(dir=dest.parent, mode='w', delete=False) as tmp:
        json.dump(data, tmp, indent=2)
    os.replace(tmp.name, dest)


def generate(folder):
    for name in ['sender', 'pair', 'ios-token']:
        (folder / name).write_text(secrets.token_hex(32))
    for name in ['lan', 'android']:
        subprocess.run(['openssl', 'req', '-newkey', 'rsa:3072', '-x509', '-nodes', '-days', '3650',
                        '-subj', '/CN=Paper Inbox ' + name, '-keyout', folder / (name + '.key'),
                        '-out', folder / (name + '.crt')], check=True, stderr=subprocess.PIPE)


def main():
    parser = argparse.ArgumentParser(description='创建收件箱配对文件，默认仅局域网')
    parser.add_argument('--relay', help='自托管 HTTPS 地址。传空字符串可关闭中转')
    args = parser.parse_args()
    os.umask(0o077)
    root = Path(os.environ.get('PAPER_INBOX_HOME', Path.home() / '.paper-inbox')).expanduser()
    if args.relay is None and (root / 'settings.json').exists():
        args.relay = json.loads((root / 'settings.json').read_text())['server']
    server = endpoint(args.relay)
    if not root.exists() or (root.is_dir() and not any(root.iterdir())):
        root.parent.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(dir=root.parent) as tmp:
            generate(Path(tmp))
            Path(tmp).rename(root)
    sender = (root / 'sender').read_bytes().strip()
    pair = (root / 'pair').read_bytes().strip()
    ios = (root / 'ios-token').read_bytes().strip()
    private = subprocess.check_output(['openssl', 'pkcs8', '-topk8', '-nocrypt', '-outform', 'DER',
                                       '-in', root / 'android.key'])
    key = hmac.digest(sender, b'KindlePush local v1', 'sha256')
    android = (root / 'android.crt').read_text()
    write_json(root / 'kindle-inbox.json', dict(role='reader', server=server, pair=pair.decode(),
               lan=(root / 'lan.crt').read_text(), android=android, key=base64.b64encode(key).decode()))
    write_json(root / 'kindle-share.json', dict(role='sender', server=server, sender=sender.decode(),
               certificate=android, privateKey=base64.b64encode(private).decode()))
    write_json(root / 'auth.json', {name: hashlib.sha256(token).hexdigest()
               for name, token in [('sender', sender), ('pair', pair), ('ios', ios)]})
    write_json(root / 'settings.json', {'server': server})
    print('配对目录', root)
    print('传输方式', server or '仅局域网')
    print('阅读器导入 kindle-inbox.json，安卓发送端导入 kindle-share.json。请妥善保管该目录。')


if __name__ == '__main__':
    main()
