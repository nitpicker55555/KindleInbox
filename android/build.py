#!/usr/bin/env python3
"""Build an unpaired APK. Signing files are kept outside the checkout."""
import argparse
import hashlib
import os
from pathlib import Path
import secrets
import shutil
import subprocess
import tempfile
import zipfile

os.umask(0o077)
parser = argparse.ArgumentParser()
parser.add_argument('--pad', action='store_true', help='build the Android share target')
args = parser.parse_args()
project = Path(__file__).resolve().parent
output = project.parent / 'build'
output.mkdir(exist_ok=True)
keys = Path(os.environ.get('PAPER_SIGNING_DIR', Path.home() / '.paper-inbox-signing'))
keys.mkdir(parents=True, exist_ok=True)
sdk = Path(os.environ.get('ANDROID_HOME') or os.environ.get('ANDROID_SDK_ROOT') or Path.home() / 'Android/Sdk')
tools = sdk / 'build-tools/35.0.0'
platform = sdk / 'platforms/android-35/android.jar'
java = Path(os.environ['JAVA_HOME']) / 'bin'
password = keys / 'signing-password'
store = keys / 'release.p12'
package = output / ('KindleShare.apk' if args.pad else 'KindleInbox.apk')


def run(*cmd):
    subprocess.run(list(map(str, cmd)), check=True)


def pdfbox(work, assets):
    # Android 7's PdfRenderer renders pages but has no text-coordinate API.
    cache = Path.home() / '.cache/paper-inbox'
    cache.mkdir(parents=True, exist_ok=True)
    archive = cache / 'pdfbox-android-2.0.27.0.aar'
    digest = '30277f879cfd571db2a137582c95516a0d4ea6778e945519bc58ca93d57d88c7'
    if not archive.is_file() or hashlib.sha256(archive.read_bytes()).hexdigest() != digest:
        with tempfile.TemporaryDirectory(dir=cache) as tmp:
            download = Path(tmp) / archive.name
            run('curl', '-fsSL', '--max-time', '90', '--retry', '2', '-o', download,
                'https://repo.maven.apache.org/maven2/com/tom-roush/pdfbox-android/2.0.27.0/' + archive.name)
            if hashlib.sha256(download.read_bytes()).hexdigest() != digest:
                raise ValueError('PdfBox-Android checksum mismatch')
            download.replace(archive)
    with zipfile.ZipFile(archive) as aar:
        jar = Path(aar.extract('classes.jar', work))
        for name in aar.namelist():
            if name.startswith('assets/com/tom_roush/'):
                aar.extract(name, work)
    (assets / 'PDFBox.txt').write_bytes((project / 'licenses/PDFBox.txt').read_bytes())
    return jar


if not store.exists() and not password.exists():
    password.write_text(secrets.token_hex(32))
if not store.exists():
    run(java / 'keytool', '-genkeypair', '-keystore', store, '-alias', 'inbox', '-storetype', 'PKCS12',
        '-keyalg', 'RSA', '-keysize', '3072', '-validity', '10000', '-storepass:file', password,
        '-dname', 'CN=Paper Inbox')

with tempfile.TemporaryDirectory() as tmp:
    work = Path(tmp)
    assets = work / 'assets'
    assets.mkdir()
    source = project / 'pad' if args.pad else project
    if (source / 'assets').is_dir():
        for resource in (source / 'assets').glob('*.js'):
            (assets / resource.name).write_bytes(resource.read_bytes())
    manifest = source / 'AndroidManifest.xml'
    classes = work / 'classes'
    classes.mkdir()
    libraries = [] if args.pad else [pdfbox(work, assets)]
    classpath = os.pathsep.join(map(str, [platform, *libraries]))
    resources = shutil.copytree(project / 'res', work / 'res')
    # Android treats Hans and Hant as different scripts. Use Chinese for both.
    shutil.copytree(resources / 'values-zh', resources / 'values-b+zh+Hant')
    unsigned = work / 'unsigned.apk'
    run(tools / 'aapt', 'package', '-f', '-m', '-M', manifest, '-I', platform, '-S', resources,
        '-A', assets, '-F', unsigned, '--extra-packages', 'fun.puzhen.paper', '-J', work)
    run(java / 'javac', '--release', '8', '-encoding', 'UTF-8', '-classpath', classpath,
        '-d', classes, *work.rglob('R.java'),
        *sorted((source / 'src').glob('*.java')), *sorted((project / 'shared').glob('*.java')))
    run(tools / 'd8', '--min-api', '24', '--lib', platform, '--output', work, *libraries, *classes.rglob('*.class'))
    with zipfile.ZipFile(unsigned, 'a', zipfile.ZIP_DEFLATED) as apk:
        for dex in work.glob('classes*.dex'):
            apk.write(dex, dex.name, compress_type=zipfile.ZIP_DEFLATED)
    run(tools / 'zipalign', '-f', '4', unsigned, work / 'aligned.apk')
    run(tools / 'apksigner', 'sign', '--ks', store, '--ks-pass', 'file:' + str(password),
        '--out', package, work / 'aligned.apk')
    run(tools / 'apksigner', 'verify', '--verbose', package)
    print(package)
