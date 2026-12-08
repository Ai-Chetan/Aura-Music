"""Build a source ZIP from committed inputs, or check the recipient-facing APK texts."""
import argparse
import base64
import csv
import hashlib
from pathlib import Path
import shutil
import subprocess
import tempfile
from urllib.request import urlopen
from zipfile import ZIP_DEFLATED, ZIP_STORED, ZipFile, ZipInfo

ROOT = Path(__file__).resolve().parents[1]
NOTICES = ROOT / 'app/src/main/assets/notices'


def verify_apk(path):
    required = {'Read-me', 'Components', 'Aura-MIT', 'NewPipe-LICENSE', 'Rhino-LICENSE', 'Rhino-NOTICE',
                'AndroidX-LICENSE', 'Apache-2.0', 'Jakarta-NOTICE', 'Public-Suffix-List-NOTICE',
                'jsoup-LICENSE', 'protobuf-LICENSE', 'jsr305-JCIP-headers', 'nanojson-header', 'CC-BY-2.5',
                'Third-party-credits', 'libcxx-LICENSE', 'libcxxabi-LICENSE', 'compiler-rt-LICENSE',
                'libunwind-LICENSE'}
    files = sorted(NOTICES.glob('*.txt'))
    if required - {p.stem for p in files}:
        raise ValueError('Missing notice sources: ' + str(required - {p.stem for p in files}))
    with ZipFile(path) as apk:
        for p in files:
            entry = 'assets/notices/' + p.name
            if apk.namelist().count(entry) != 1 or apk.read(entry) != p.read_bytes():
                raise ValueError('Missing or changed APK notice: ' + entry)
    print(f'Checked {len(files)} APK notice documents')


def git(*args):
    return subprocess.check_output(['git', '-c', 'core.autocrlf=false', '-C', str(ROOT), *args])


def add_resources(result, aar_dir):
    with (ROOT / 'release/runtime.tsv').open(encoding='utf-8') as manifest:
        for row in csv.DictReader(manifest, delimiter='\t'):
            if row['type'] != 'aar':
                continue
            component = row['coordinate'].replace(':', '_')
            aar = aar_dir / (component + '.aar')
            with aar.open('rb') as src:
                if hashlib.file_digest(src, 'sha256').hexdigest() != row['artifact_sha256']:
                    raise ValueError('Incorrect Android resource input: ' + component)
            with ZipFile(aar) as archive:
                for name in sorted(archive.namelist()):
                    if not name.endswith('/') and (name.startswith(('res/', 'assets/', 'aidl/', 'prefab/'))
                            or name in {'AndroidManifest.xml', 'proguard.txt', 'R.txt', 'public.txt'}):
                        info = ZipInfo(f'third-party-resources/{component}/{name}')
                        result.writestr(info, archive.read(name), compress_type=ZIP_DEFLATED)


def bundle(cache, aar_dir, output, version):
    rev = git('rev-parse', 'HEAD').decode().strip()
    if subprocess.check_output(['git', '-C', str(ROOT), 'status', '--porcelain', '--untracked-files=no']):
        raise ValueError('Commit the reviewed build inputs before assembling their source')
    cache.mkdir(parents=True, exist_ok=True)
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output.parent) as temp:
        temp = Path(temp)
        # Copy only version-controlled build inputs, documentation and workflow scripts.
        # Never enumerate the operator workspace or archive a Gradle home.
        includes = ['app', 'gradle', 'gradle.properties', 'gradlew', 'gradlew.bat', 'settings.gradle.kts',
                    'build.gradle.kts', 'LICENSE', 'README.md', 'release', '.github', '.gitattributes']
        git('archive', '-o', str(temp / 'project.zip'), '--format=zip', rev, '--', *includes, ':(exclude)release/gitiles/**')
        with ZipFile(temp / 'project.zip') as project, ZipFile(temp / 'bundle.zip', 'w') as result:
            for info in project.infolist():
                result.writestr(info, project.read(info))
            result.writestr(ZipInfo('BUILD-REVISION.txt'), f'Aura commit: {rev}\nversionName: {version}\nSee release/BUILD.md\n')
            add_resources(result, aar_dir)
            with (ROOT / 'release/sources.tsv').open(encoding='utf-8') as manifest:
                for row in csv.DictReader(manifest, delimiter='\t'):
                    # Gitiles can regenerate tar streams for the same commit. Keep the
                    # reviewed archives for those inputs rather than weakening their pins.
                    bundled = ROOT / 'release/gitiles' / row['file']
                    path = bundled if bundled.is_file() else cache / row['file']
                    if not path.is_file():
                        with urlopen(row['url'], timeout=180) as src, (temp / 'download').open('wb') as dest:
                            shutil.copyfileobj(src, dest)
                        with (temp / 'download').open('rb') as f:
                            if hashlib.file_digest(f, 'sha256').hexdigest() != row['sha256']:
                                raise ValueError('Upstream source digest changed: ' + path.name)
                        shutil.copyfile(temp / 'download', path)
                    with path.open('rb') as src:
                        if hashlib.file_digest(src, 'sha256').hexdigest() != row['sha256']:
                            raise ValueError('Incorrect source in cache: ' + path.name)
                        src.seek(0)
                        if path.suffix == '.base64':  # Gitiles ?format=TEXT; ship readable inputs.
                            info = ZipInfo('third-party-sources/' + path.stem)
                            result.writestr(info, base64.b64decode(src.read().strip(), validate=True))
                            continue
                        info = ZipInfo('third-party-sources/' + path.name)
                        info.compress_type = ZIP_STORED  # The source archives are already compressed.
                        with result.open(info, 'w') as dest:
                            shutil.copyfileobj(src, dest)
        (temp / 'bundle.zip').replace(output)
    print('Prepared', output, 'for', rev)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='command', required=True)
    check = commands.add_parser('verify-apk')
    check.add_argument('apk', type=Path)
    create = commands.add_parser('bundle')
    create.add_argument('--cache', required=True, type=Path)
    create.add_argument('--aar-dir', required=True, type=Path)
    create.add_argument('--output', required=True, type=Path)
    create.add_argument('--version-name', default='1.0-dev')
    args = parser.parse_args()
    if args.command == 'verify-apk':
        verify_apk(args.apk)
    else:
        bundle(args.cache.resolve(), args.aar_dir.resolve(), args.output.resolve(), args.version_name)
