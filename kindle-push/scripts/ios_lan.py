#!/usr/bin/env python3
"""Read Shortcuts' Base64 input over SSH and hand a PDF/photo to the LAN sender."""
import base64
from pathlib import Path
import sys
import tempfile
import uuid

import push


def main():
    if not push.TOKEN.is_file():
        sys.exit('请在接收 SSH 的电脑上先运行 setup.py')
    with tempfile.TemporaryDirectory() as directory:
        file = Path(directory) / 'upload'
        with file.open('wb') as output:
            base64.decode(sys.stdin.buffer, output)
        with file.open('rb') as source:
            header = source.read(8)
        types = {b'%PDF-': '.pdf', b'\xff\xd8\xff': '.jpg', b'\x89PNG\r\n\x1a\n': '.png'}
        extension = next((ext for magic, ext in types.items() if header.startswith(magic)), None)
        if extension is None:
            sys.exit('请传入单份 PDF、PNG 或 JPEG')
        ident = uuid.uuid4().hex
        try:
            receipt = push.upload(file, 'iOS-' + ident[:8] + extension, True, ident, allow_queue=False)
        except (OSError, ValueError) as error:
            sys.exit(str(error))
        print(receipt['name'], '已签收')


if __name__ == '__main__':
    main()
