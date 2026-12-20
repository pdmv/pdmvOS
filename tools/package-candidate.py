#!/usr/bin/env python3
"""Package an unpublished, content-addressed snapshot without changing Git state."""
from pathlib import Path, PurePosixPath
import gzip
import hashlib
import io
import json
import re
import subprocess
import sys
import tarfile
import tempfile

ROOT = Path(__file__).resolve().parents[1]
PRIVATE_PARTS = {'.git', '.local', '.gradle', '.idea', '.codex', '.agents', '__pycache__'}


def source_name(name):
    path = PurePosixPath(name)
    if path.is_absolute() or '..' in path.parts or any(p in PRIVATE_PARTS for p in path.parts):
        raise ValueError('Private/unsafe source path: ' + name)
    if path.parts[0] in {'dist', 'build'} or str(path).startswith(('app/build/', 'app/src/main/jniLibs/', 'rust/target/')):
        raise ValueError('Generated source path: ' + name)
    if path.name == '.env' or path.name.startswith('.env.'):
        raise ValueError('Environment file: ' + name)
    if path.suffix.lower() in {'.p12', '.keystore', '.jks', '.key', '.pem', '.apk', '.pyc'} and name != 'rust/third_party/shairplay/airport.key':
        raise ValueError('Review source file before packaging: ' + name)
    return path


def digest(data):
    return hashlib.sha256(data).hexdigest()


def run(*args, **kwargs):
    return subprocess.check_output(list(args), text=True, **kwargs).strip()


def snapshot(output):
    version = dict(line.split('=', 1) for line in (ROOT / 'version.properties').read_text().splitlines() if '=' in line)
    name = 'pdmvOS-' + version['versionName']
    commit = run('git', 'rev-parse', 'HEAD', cwd=ROOT)
    epoch = int(run('git', 'show', '-s', '--format=%ct', 'HEAD', cwd=ROOT))
    files = run('git', 'ls-files', '--cached', '--others', '--exclude-standard', '--deduplicate', '-z', cwd=ROOT).split('\0')
    source = []
    for item in sorted(set(filter(None, files))):
        source_name(item)
        path = ROOT / item
        if path.is_symlink():
            raise ValueError('Source symlink: ' + item)
        if path.is_file():
            source.append((item, path))
    archive = output / (name + '-source.tar.gz')
    manifest = {}
    with tempfile.TemporaryDirectory(prefix='pdmvos-candidate-') as temporary:
        stage = Path(temporary)
        try:
            config = run('cargo', 'vendor', '--locked', '--offline', '--versioned-dirs', '--manifest-path', str(ROOT / 'rust/Cargo.toml'), 'vendor', cwd=stage)
        except subprocess.CalledProcessError:
            raise SystemExit('Populate the locked source cache first: cargo fetch --locked --manifest-path rust/Cargo.toml') from None
        with archive.open('wb') as raw, gzip.GzipFile(fileobj=raw, mode='wb', filename='', mtime=epoch) as compressed, tarfile.open(fileobj=compressed, mode='w') as tar:
            def add(relative, data, executable=False):
                if relative in manifest:
                    raise ValueError('Duplicate archive member: ' + relative)
                info = tarfile.TarInfo(name + '-source/' + relative)
                info.size = len(data)
                info.mode = 0o755 if executable else 0o644
                info.mtime = epoch
                tar.addfile(info, io.BytesIO(data))
                manifest[relative] = digest(data)
            for relative, path in source:
                add(relative, path.read_bytes(), bool(path.stat().st_mode & 0o111))
            add('.cargo/config.toml', (config + '\n').encode())
            for path in sorted((stage / 'vendor').rglob('*')):
                if path.is_symlink():
                    raise ValueError('Vendored dependency symlink: ' + str(path.relative_to(stage)))
                if path.is_file():
                    add(str(path.relative_to(stage)), path.read_bytes(), bool(path.stat().st_mode & 0o111))
            codec = ROOT / 'rust/target/airplay-aac/ffmpeg-7.1.5.tar.xz'
            # The build script remains the authority for the pinned FFmpeg archive.
            match = re.search(r'^digest=([a-f0-9]{64})$', (ROOT / 'tools/build-airplay-aac.sh').read_text(), re.MULTILINE)
            if not match or digest(codec.read_bytes()) != match.group(1):
                raise ValueError('FFmpeg archive differs from the build pin')
            add('third_party/' + codec.name, codec.read_bytes())
            for item in json.loads((ROOT / 'gradle/media3-artifacts.lock.json').read_text()):
                if Path(item['file']).name != item['file']:
                    raise ValueError('Unsafe dependency filename')
                path = ROOT / '.local/media3/artifacts' / item['file']
                data = path.read_bytes()
                if digest(data) != item['sha256']:
                    raise ValueError('Media cache differs from lock: ' + item['file'])
                add('.local/media3/artifacts/' + item['file'], data)
            state = {'version': version, 'baseCommit': commit, 'unpublished': True,
                     'workingTreeDirty': bool(run('git', 'status', '--porcelain', cwd=ROOT)),
                     'files': manifest.copy()}
            add('SOURCE-STATE.json', (json.dumps(state, indent=2, sort_keys=True) + '\n').encode())
    checksum = digest(archive.read_bytes())
    archive.with_name(archive.name + '.sha256').write_text(checksum + '  ' + archive.name + '\n')
    candidate = {'version': version, 'baseCommit': commit, 'unpublished': True,
                 'workingTreeDirty': state['workingTreeDirty'], 'sourceSha256': checksum,
                 'sourceFiles': len(manifest),
                 'compatibilityNotes': 'docs/testing.md and docs/release-notes.md'}
    inputs = {k:v for k,v in manifest.items() if k.startswith(('app/', 'rust/', 'gradle/', 'tools/build', 'tools/prepare-media')) or k in {'build.gradle','settings.gradle','version.properties'}}
    candidate['runtimeInputsSha256'] = digest(json.dumps(inputs, sort_keys=True).encode())
    (output / 'CANDIDATE.json').write_text(json.dumps(candidate, indent=2) + '\n')
    print('Candidate source:', archive, 'files:', len(manifest))


def main():
    output = Path(sys.argv[1]).resolve()
    output.mkdir(parents=True, exist_ok=True)
    subprocess.run([sys.executable, str(ROOT / 'tools/check-public.py')], cwd=ROOT, check=True)
    snapshot(output)


if __name__ == '__main__':
    main()
