"""One-file LAN delivery to the paired reader, with the computer serving pinned TLS."""
import hmac
import ipaddress
import json
import os
import re
import secrets
import socket
import ssl
import subprocess
import tempfile
import time
from functools import lru_cache

PORT = 18644
BLOCK = 256 * 1024


@lru_cache(maxsize=None)
def identity(directory):
    # Store a random ID per sender installation, independent of computer names.
    path = directory / 'device-id'
    if not path.exists():
        with tempfile.NamedTemporaryFile(dir=directory, delete=False) as temp:
            temp.write(secrets.token_hex(16).encode())
        try:
            os.link(temp.name, path)
        except FileExistsError:
            pass
        finally:
            os.unlink(temp.name)
    ident = path.read_text().strip()
    if not re.fullmatch('[0-9a-f]{32}', ident):
        raise ValueError('无效的发送设备 ID')
    try:
        name = subprocess.check_output(['/usr/sbin/scutil', '--get', 'ComputerName'], text=True, timeout=2)
    except (OSError, subprocess.SubprocessError):
        name = socket.gethostname()
    name = ''.join(c for c in name.strip() if c.isprintable())[:80]
    return dict(device_id=ident, device_name=name or 'Mac')


def networks():
    # Use the directed broadcast of each active local Ethernet or Wi-Fi adapter.
    if os.uname().sysname == 'Linux':
        output = subprocess.check_output(['ip', '-j', '-4', 'addr', 'show', 'up'], text=True, timeout=3)
        networks = set()
        for adapter in json.loads(output):
            for info in adapter.get('addr_info', []):
                if 'broadcast' in info and info['prefixlen'] <= 30:
                    subnet = ipaddress.ip_network((info['local'], info['prefixlen']), strict=False)
                    if subnet.is_private:
                        networks.add(subnet)
        return networks
    output = subprocess.check_output(['/sbin/ifconfig', '-a'], text=True, timeout=2)
    result = set()
    for adapter in re.split(r'\n(?=\S)', output):
        if not re.match(r'en\d+:', adapter) or 'BROADCAST' not in adapter or 'status: inactive' in adapter:
            continue
        for host, mask in re.findall(r'inet ([.\d]+) netmask (0x[\da-f]+) broadcast ', adapter):
            subnet = ipaddress.IPv4Network((host, bin(int(mask, 16)).count('1')), strict=False)
            if subnet.is_private and subnet.prefixlen <= 30:
                result.add(subnet)
    return result


def line(stream):
    value = stream.readline(256)
    if not value.endswith(b'\n'):
        raise ConnectionError('未收到直传确认')
    return value[:-1]


def deliver(connection, src, meta, progress):
    size = meta['size']
    ident = meta['id']
    sent = downloaded = 0

    def update():
        if progress:
            print(json.dumps(dict(id=ident, size=size, sent=sent, downloaded=downloaded,
                                  transport='lan')), flush=True)

    src.seek(0)
    update()
    connection.settimeout(20)
    with connection.makefile('rb') as replies:
        connection.sendall(json.dumps(meta, ensure_ascii=False).encode() + b'\n')
        state = line(replies)
        if state not in (b'ready', b'exists'):
            raise ConnectionError('直传未就绪')
        while state == b'ready' and sent < size:
            data = src.read(min(size - sent, BLOCK))
            if not data:
                raise IOError('源文件发生变化')
            connection.sendall(data)
            sent += len(data)
            update()
            if line(replies) != str(sent).encode():
                raise ConnectionError('直传偏移不匹配')
            downloaded = sent
            update()
        connection.settimeout(90)
        if line(replies) != b'saved ' + ident.encode():
            raise ConnectionError('直传签收失败')
    now = int(time.time())
    return dict(meta, auto=int(meta['auto']), ready=now, received=now, transport='lan')


def send(token, src, meta, progress):
    directory = token.parent
    if not (directory / 'lan.key').is_file():
        return None
    subnets = networks()
    if not subnets:
        return None
    tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    tls.minimum_version = ssl.TLSVersion.TLSv1_2
    tls.load_cert_chain(directory / 'lan.crt', directory / 'lan.key')
    key = hmac.digest(token.read_bytes().strip(), b'KindlePush local v1', 'sha256')
    with socket.create_server(('', 0)) as listener, socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as udp:
        udp.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
        port = listener.getsockname()[1]
        challenge = f'KP1 {port} {secrets.token_hex(16)}'.encode()
        offer = challenge + b' ' + hmac.digest(key, challenge, 'sha256').hex().encode()
        expected = hmac.digest(key, b'receive ' + challenge, 'sha256').hex().encode()
        for wait in (0.25, 0.55):
            for subnet in subnets:
                try:
                    udp.sendto(offer, (str(subnet.broadcast_address), PORT))
                except OSError:
                    continue
            deadline = time.monotonic() + wait
            while time.monotonic() < deadline:
                listener.settimeout(max(0.001, deadline - time.monotonic()))
                try:
                    client, (address, _) = listener.accept()
                except socket.timeout:
                    break
                with client:
                    if not any(ipaddress.ip_address(address) in net for net in subnets):
                        continue
                    client.settimeout(3)
                    client.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
                    with tls.wrap_socket(client, server_side=True) as connection:
                        with connection.makefile('rb') as proof:
                            if not hmac.compare_digest(line(proof), expected):
                                continue
                        return deliver(connection, src, dict(meta, created=int(time.time())), progress)
    return None


def receipt(directory, ident):
    if not re.fullmatch('[0-9a-f]{32}', ident):
        raise ValueError('无效的任务 ID')
    path = directory / 'receipts' / (ident + '.json')
    if path.is_file():
        return json.loads(path.read_text())
    return None


def save(directory, row):
    folder = directory / 'receipts'
    folder.mkdir(mode=0o700, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=folder, delete=False) as temp:
        temp.write(json.dumps(row).encode())
    os.replace(temp.name, folder / (row['id'] + '.json'))


def recent(directory):
    paths = (directory / 'receipts').glob('*.json')
    newest = sorted(paths, key=lambda path: path.stat().st_mtime, reverse=True)[:30]
    return [json.loads(path.read_text()) for path in newest]
