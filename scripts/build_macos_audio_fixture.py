"""Build bounded, owned-tone/Opus development fixtures, never shipping binaries."""
import hashlib
import json
import os
from pathlib import Path
import platform
import re
import shutil
import subprocess
import sys
import tarfile
import tempfile
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
SOURCES = ['scripts/privacy_fixture/decode.c', 'scripts/audio_fixture/opus.h',
           'scripts/audio_fixture/tone.mm', 'scripts/audio_fixture/CMakeLists.txt',
           'scripts/build_macos_audio_fixture.py', 'engine/desktop-client/upstream.json']
FFMPEG_PIN = {
    'url': 'https://github.com/FFmpeg/FFmpeg/archive/refs/tags/n7.1.1.tar.gz',
    'sha256': 'f117507dc501f2a6c11f9241d8d0c3213846cfad91764361af37befd6b6c523d',
}
OPUS_PIN = {
    'version': '1.6.1',
    'url': 'https://github.com/xiph/opus/archive/refs/tags/v1.6.1.tar.gz',
    'sha256': 'bf0b97ec7a65890b8db90ef94c4d6c18de12584c3085031953a10986f5917745',
}


def download_verified(url, sha256, destination):
    for attempt in range(3):
        try:
            with urllib.request.urlopen(url, timeout=60) as response, destination.open('wb') as out:
                shutil.copyfileobj(response, out)
            break
        except Exception:
            if attempt == 2:
                raise
    digest = hashlib.sha256(destination.read_bytes()).hexdigest()
    if digest != sha256:
        raise RuntimeError(f'SHA-256 mismatch for {url}: got {digest}, expected {sha256}')


def extract_tarball(archive_path, destination):
    kwargs = {'filter': 'data'} if sys.version_info >= (3, 12) else {}
    with tarfile.open(archive_path) as archive:
        archive.extractall(destination, **kwargs)
    children = [child for child in destination.iterdir() if child.is_dir()]
    assert len(children) == 1
    return children[0]


def ensure_fixture_deps(deps, env, run):
    pkgconfig = deps / 'lib' / 'pkgconfig'
    existing = env.get('PKG_CONFIG_PATH', '')
    existing_parts = [p for p in existing.split(os.pathsep) if p] if existing else []
    if str(pkgconfig) not in existing_parts:
        env['PKG_CONFIG_PATH'] = os.pathsep.join([str(pkgconfig)] + existing_parts)
    if not shutil.which('pkg-config', path=env.get('PATH')):
        brew_env = dict(env, HOMEBREW_NO_AUTO_UPDATE='1',
                        HOMEBREW_NO_INSTALL_UPGRADE='1',
                        HOMEBREW_NO_INSTALLED_DEPENDENTS_CHECK='1')
        subprocess.run(['brew', 'install', 'pkgconf'], env=brew_env, cwd=ROOT, check=True)
    if subprocess.run(['pkg-config', '--exists', 'libavcodec', 'libavutil'], env=env, capture_output=True).returncode != 0:
        work = Path(tempfile.mkdtemp(prefix='cliprelay-ffmpeg-', dir=deps.parent))
        try:
            archive = work / 'ffmpeg.tar.gz'
            download_verified(FFMPEG_PIN['url'], FFMPEG_PIN['sha256'], archive)
            src = extract_tarball(archive, work / 'src')
            subprocess.run([
                str(src / 'configure'),
                f'--prefix={deps}',
                '--cc=clang',
                '--disable-all',
                '--disable-autodetect',
                '--disable-network',
                '--disable-doc',
                '--disable-programs',
                '--disable-asm',
                '--enable-avcodec',
                '--enable-avutil',
                '--enable-decoder=h264,hevc',
                '--enable-static',
                '--disable-shared',
            ], env=env, cwd=src, check=True)
            subprocess.run(['make', '-j4', 'install'], env=env, cwd=src, check=True)
        finally:
            shutil.rmtree(work, ignore_errors=True)
    if subprocess.run(['pkg-config', '--exists', 'opus'], env=env, capture_output=True).returncode != 0:
        work = Path(tempfile.mkdtemp(prefix='cliprelay-opus-', dir=deps.parent))
        try:
            archive = work / 'opus.tar.gz'
            download_verified(OPUS_PIN['url'], OPUS_PIN['sha256'], archive)
            src = extract_tarball(archive, work / 'src')
            (src / 'package_version').write_text(f'PACKAGE_VERSION="{OPUS_PIN["version"]}"\n', encoding='utf-8')
            bdir = work / 'build'
            subprocess.run([
                'cmake', '-S', str(src), '-B', str(bdir),
                f'-DCMAKE_INSTALL_PREFIX={deps}',
                '-DCMAKE_INSTALL_LIBDIR=lib',
                '-DCMAKE_BUILD_TYPE=Release',
                '-DOPUS_BUILD_SHARED_LIBRARY=OFF',
                '-DOPUS_BUILD_TESTING=OFF',
                '-DOPUS_INSTALL_PKG_CONFIG_MODULE=ON',
            ], env=env, cwd=ROOT, check=True)
            subprocess.run(['cmake', '--build', str(bdir), '--parallel', '4'], env=env, cwd=ROOT, check=True)
            subprocess.run(['cmake', '--install', str(bdir)], env=env, cwd=ROOT, check=True)
        finally:
            shutil.rmtree(work, ignore_errors=True)
    run('pkg-config', '--exists', 'libavcodec', 'libavutil', 'opus')


def build():
    assert platform.system() == 'Darwin' and os.environ.get('GITHUB_ACTIONS') == 'true'
    commit = os.environ['GITHUB_SHA']
    assert re.fullmatch(r'[a-f0-9]{40}', commit)
    runner = Path(os.environ['RUNNER_TEMP']).resolve(strict=True)
    assert runner.is_dir() and runner != Path('/')
    target = Path(tempfile.mkdtemp(prefix='cliprelay-audio-fixture-', dir=runner))
    assert target.resolve().is_relative_to(runner)
    upstream = json.loads((ROOT/'engine/desktop-client/upstream.json').read_bytes())
    assert upstream['commonRepository'] == 'https://github.com/moonlight-stream/moonlight-common-c'
    assert re.fullmatch(r'[a-f0-9]{40}', upstream['commonCommit'])
    env = dict(os.environ, HOMEBREW_NO_AUTO_UPDATE='1')

    def run(*args):
        subprocess.run(args, env=env, cwd=ROOT, check=True)

    def output(*args):
        return subprocess.check_output(args, env=env, cwd=ROOT, text=True).strip()

    deps = runner / 'cliprelay-fixture-deps'
    deps.mkdir(parents=True, exist_ok=True)
    ensure_fixture_deps(deps, env, run)
    common = target/'common'
    run('git', 'clone', '--no-checkout', upstream['commonRepository'], str(common))
    run('git', '-C', str(common), 'checkout', '--detach', upstream['commonCommit'])
    assert output('git', '-C', str(common), 'rev-parse', 'HEAD') == upstream['commonCommit']
    run('git', '-C', str(common), 'submodule', 'update', '--init', '--recursive')
    assert all(line.startswith(' ') for line in subprocess.check_output(
        ['git', '-C', str(common), 'submodule', 'status', '--recursive'], text=True).splitlines())
    build_dir = target/'build'
    run('cmake', '-S', str(ROOT/'scripts/audio_fixture'), '-B', str(build_dir),
        '-DMOONLIGHT_COMMON='+str(common), '-DCMAKE_BUILD_TYPE=Release')
    run('cmake', '--build', str(build_dir), '--parallel', '3')
    tone = target/'cliprelay-audio-tone'
    run('clang++', '-std=c++17', '-fobjc-arc', '-Wall', '-Wextra', '-Werror', '-mmacosx-version-min=14.2',
        str(ROOT/'scripts/audio_fixture/tone.mm'), '-framework', 'Foundation',
        '-framework', 'AudioToolbox', '-framework', 'CoreAudio', '-framework', 'AppKit',
        '-framework', 'ApplicationServices', '-lproc', '-o', str(tone))
    decoder = build_dir/'cliprelay-audio-decode'
    receipt = {'protocol': 1, 'testCommit': commit,
               'architecture': {'x86_64': 'x64', 'arm64': 'arm64'}[platform.machine()],
               'commonCommit': upstream['commonCommit'],
               'libavcodecVersion': output('pkg-config', '--modversion', 'libavcodec'),
               'libopusVersion': output('pkg-config', '--modversion', 'opus'),
               'sources': {name: hashlib.sha256((ROOT/name).read_bytes()).hexdigest() for name in SOURCES},
               'files': {name: {'path': str(file), 'sha256': hashlib.sha256(file.read_bytes()).hexdigest()}
                         for name, file in [('decoder', decoder), ('tone', tone)]}}
    manifest = target/'fixture.json'
    manifest.write_text(json.dumps(receipt, indent=2)+'\n', encoding='utf-8')
    with open(os.environ['GITHUB_ENV'], 'a', encoding='utf-8') as output_file:
        for name, value in [('PKG_CONFIG_PATH', env['PKG_CONFIG_PATH']),
                            ('CLIPRELAY_AUDIO_DECODE_FIXTURE', decoder),
                            ('CLIPRELAY_AUDIO_TONE_FIXTURE', tone),
                            ('CLIPRELAY_AUDIO_FIXTURE_RECEIPT', manifest)]:
            assert '\n' not in str(value) and '\r' not in str(value)
            output_file.write(name+'='+str(value)+'\n')
    print(json.dumps({'built': True, 'architecture': receipt['architecture'],
                      'commonCommit': receipt['commonCommit'], 'manifest': str(manifest)}))


if __name__ == '__main__':
    build()
