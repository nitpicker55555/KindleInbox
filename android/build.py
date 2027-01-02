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


def artifact(path, digest):
    cache = Path.home() / '.cache/paper-inbox'
    cache.mkdir(parents=True, exist_ok=True)
    archive = cache / Path(path).name
    if not archive.is_file() or hashlib.sha256(archive.read_bytes()).hexdigest() != digest:
        with tempfile.TemporaryDirectory(dir=cache) as tmp:
            download = Path(tmp) / archive.name
            run('curl', '-fsSL', '--max-time', '90', '--retry', '2', '-o', download,
                'https://repo.maven.apache.org/maven2/' + path)
            if hashlib.sha256(download.read_bytes()).hexdigest() != digest:
                raise ValueError('Checksum mismatch for ' + archive.name)
            download.replace(archive)
    return archive


def markdown(work, assets, resources):
    libraries = []
    artifacts = {
        'io/noties/markwon/core/4.6.2/core-4.6.2.aar':
            '29e4c1de9aefa3d3c7f8a7948ba24c3696adc34b29e3d7d106eb35e8fa2c85fd',
        'io/noties/markwon/ext-tables/4.6.2/ext-tables-4.6.2.aar':
            '8ae267e82d66026b815cfc00a53f8262e775b585377825dca651912edbcf5759',
        'io/noties/markwon/ext-strikethrough/4.6.2/ext-strikethrough-4.6.2.aar':
            '222b87862dae20706ca8c5c853c831440d9062088ed27d4eccb0ed80f8df1d38',
        'com/atlassian/commonmark/commonmark/0.13.0/commonmark-0.13.0.jar':
            'fd38aecef680649894ffd7b434e10081fc609e260c63e16c4323a3eaa2a9f096',
        'com/atlassian/commonmark/commonmark-ext-gfm-tables/0.13.0/commonmark-ext-gfm-tables-0.13.0.jar':
            'b4709a5149cd3cbfb9762216955ba0576abc88b52973b30dd6f697a7a6290d15',
        'com/atlassian/commonmark/commonmark-ext-gfm-strikethrough/0.13.0/commonmark-ext-gfm-strikethrough-0.13.0.jar':
            '5f3ad6d147eeab88f99b4f0f7be42969e1e876d4d3b851abd57a71b4af80ea6f',
    }
    for path, digest in artifacts.items():
        archive = artifact(path, digest)
        if archive.suffix == '.jar':
            libraries.append(archive)
            continue
        with zipfile.ZipFile(archive) as aar:
            jar = work / (archive.stem + '.jar')
            jar.write_bytes(aar.read('classes.jar'))
            libraries.append(jar)
            if 'res/values/values.xml' in aar.namelist():
                filename = 'markwon_' + archive.stem.rsplit('-', 1)[0].replace('-', '_') + '.xml'
                (resources / 'values' / filename).write_bytes(aar.read('res/values/values.xml'))
    shutil.copy(project / 'licenses' / 'Markdown.txt', assets)
    return libraries


def pdfbox(work, assets):
    # Android 7's PdfRenderer renders pages but has no text-coordinate API.
    archive = artifact('com/tom-roush/pdfbox-android/2.0.27.0/pdfbox-android-2.0.27.0.aar',
                       '30277f879cfd571db2a137582c95516a0d4ea6778e945519bc58ca93d57d88c7')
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
    resources = shutil.copytree(project / 'res', work / 'res')
    libraries = [] if args.pad else [pdfbox(work, assets), *markdown(work, assets, resources)]
    classpath = os.pathsep.join(map(str, [platform, *libraries]))
    # Android treats Hans and Hant as different scripts. Use Chinese for both.
    shutil.copytree(resources / 'values-zh', resources / 'values-b+zh+Hant')
    unsigned = work / 'unsigned.apk'
    run(tools / 'aapt', 'package', '-f', '-m', '-M', manifest, '-I', platform, '-S', resources,
        '-A', assets, '-F', unsigned, '--extra-packages', 'fun.puzhen.paper:io.noties.markwon:io.noties.markwon.ext.tables', '-J', work)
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
