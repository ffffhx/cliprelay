"""Resolve successful, nonexpired main component artifacts for desktop releases.

Manual builds retain explicit component selection. Automatic publication never
silently falls back to a clipboard-only package when a component is unavailable.
"""
import json
import os
import subprocess
import time
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone

COMPONENTS = {
    'viewer': ('VIEWER', 'desktop-client.yml', 'ClipRelay-Stream-macOS'),
    'network': ('NETWORK', 'desktop-network.yml', 'ClipRelay-Desktop-Network-macOS'),
    'host': ('HOST', 'sunshine-macos.yml', None),
    'companion': ('COMPANION', 'host-companion-macos.yml', None),
}
SOURCES = {
    'viewer': [
        'engine/desktop-client',
        'scripts/build_desktop_client.py',
        'scripts/prepare_desktop_client.py',
        'scripts/test_desktop_input.py',
        'scripts/test_desktop_audio.py',
        'windows/electron/mac/input-protocol.cjs',
        'windows/tests/desktop-input.test.cjs',
        'windows/tests/desktop-input-session.test.cjs',
        'windows/tests/stream-viewer-input.test.cjs',
        'windows/tests/stream-statistics.test.cjs',
        'windows/tests/stream-viewer.test.cjs',
        'windows/tests/desktop-connection.test.cjs',
    ],
    'network': [
        'network',
        'scripts/build_desktop_network.py',
        'scripts/network_notices.py',
        'windows/tests',
    ],
    'host': [
        'engine/sunshine',
        'scripts/prepare_sunshine.py',
        'scripts/package_sunshine_macos.py',
        'scripts/build_sunshine_macos_dependencies.py',
        'scripts/test_sunshine_macos_permissions.py',
        'scripts/test_sunshine_macos_state.py',
        'scripts/test_sunshine_macos_owner.py',
        'scripts/test_macos_capture.py',
        'scripts/test_macos_capture.mm',
        'scripts/test_macos_privacy_filter.py',
        'scripts/test_macos_privacy_filter.mm',
        'scripts/privacy_fixture/main.go',
        'network/hostprivacy',
        'network/go.mod',
        'network/go.sum',
    ],
    'companion': [
        'network',
        'scripts/build_host_companion.py',
        'scripts/test_host_companion.py',
        'scripts/test_host_clipboard.py',
        'scripts/test_host_clipboard_client.cjs',
        'scripts/test_host_files.py',
        'scripts/test_host_files_client.cjs',
        'scripts/test_host_terminal.py',
        'scripts/test_host_terminal_android.py',
        'scripts/test_host_terminal_client.cjs',
        'scripts/test_host_terminal_process.py',
        'scripts/test_host_wake.py',
        'scripts/test_host_wake_client.cjs',
        'scripts/test_macos_privacy_worker.py',
        'scripts/test_host_audio_process.py',
        'scripts/privacy_fixture/main.go',
        'scripts/WakeMacInterop.java',
        'scripts/TerminalMacInterop.java',
        'android-app/remote-engine',
    ],
}


def gh(*args):
    return json.loads(subprocess.check_output(['gh', *args], text=True))


def live_artifacts(run, artifact_name):
    artifacts = gh('api', f"repos/{os.environ['GITHUB_REPOSITORY']}/actions/runs/{run}/artifacts")['artifacts']
    return any(not item['expired'] and (not artifact_name or item['name'] == artifact_name) for item in artifacts)


def runner_acquisition_failure(run_id):
    jobs = gh('api', f"repos/{os.environ['GITHUB_REPOSITORY']}/actions/runs/{run_id}/jobs").get('jobs', [])
    failed = [job for job in jobs if job.get('conclusion') in ('failure', 'cancelled')]
    return bool(failed) and all(len(job.get('steps') or []) == 0 for job in failed)


def resolve_one(item):
    key, (variable, workflow, artifact_name) = item
    selected = os.environ.get(variable, '')
    if not selected and os.environ.get('GITHUB_EVENT_NAME') == 'push':
        runs = gh('run', 'list', '--workflow', workflow, '--branch', 'main', '--status', 'success',
                  '--limit', '20', '--json', 'databaseId,headSha')
        for run in runs:
            if not live_artifacts(run['databaseId'], artifact_name):
                continue
            changed = subprocess.run(['git', 'diff', '--quiet', run['headSha'], os.environ['GITHUB_SHA'], '--', *SOURCES[key]], check=False)
            if changed.returncode == 0:
                selected = str(run['databaseId'])
                break
        if not selected:
            # Missing/stale binaries are rebuilt with their existing full acceptance
            # workflows. A different main commit must never be relabelled as this release.
            started = datetime.now(timezone.utc).replace(microsecond=0)
            subprocess.run(['gh', 'workflow', 'run', workflow, '--ref', 'main'], check=True)
            deadline = time.monotonic() + 140 * 60
            retries = 0
            while time.monotonic() < deadline:
                runs = gh('run', 'list', '--workflow', workflow, '--branch', 'main', '--event', 'workflow_dispatch',
                          '--limit', '20', '--json', 'databaseId,headSha,createdAt,status,conclusion')
                candidates = [run for run in runs if datetime.fromisoformat(run['createdAt'].replace('Z', '+00:00')) >= started]
                if candidates:
                    run = min(candidates, key=lambda value: value['createdAt'])
                    if run['headSha'] != os.environ['GITHUB_SHA']:
                        raise RuntimeError(f'{workflow}: main advanced; the newer desktop release will publish instead')
                    if run['status'] == 'completed':
                        if run['conclusion'] == 'success' and live_artifacts(run['databaseId'], artifact_name):
                            selected = str(run['databaseId'])
                            break
                        if retries < 2 and runner_acquisition_failure(run['databaseId']):
                            retries += 1
                            time.sleep(30)
                            subprocess.run(['gh', 'run', 'rerun', str(run['databaseId']), '--failed'], check=True)
                            time.sleep(30)
                            continue
                        raise RuntimeError(f'{workflow}: component build or acceptance failed')
                time.sleep(30)
            if not selected:
                raise RuntimeError(f'{workflow}: component build timed out')
    if selected and not selected.isdigit():
        raise ValueError(f'Invalid {key} run ID')
    return key, selected


def resolve():
    # Resolve sequentially so macOS arm64 component builds never contend for the
    # same hosted runner pool simultaneously.
    with ThreadPoolExecutor(max_workers=1) as executor:
        values = dict(executor.map(resolve_one, COMPONENTS.items()))
    with open(os.environ['GITHUB_OUTPUT'], 'a', encoding='utf-8') as output:
        for key, value in values.items():
            output.write(f'{key}={value}\n')


if __name__ == '__main__':
    resolve()
