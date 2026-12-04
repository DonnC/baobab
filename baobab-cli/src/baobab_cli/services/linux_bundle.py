"""The Linux installer: the one file an operator copies to a server for the first deployment.

`baobab-install.sh` is the installer script with the release ZIP appended. The script checks every
file in the ZIP against its SHA256SUMS before installing. The first installation keeps the verified
release on the server, so everything afterwards is a baobab command:

    sudo bash baobab-install.sh                 first deployment
    sudo baobab site add acme --port 8082       a further, separate site
    sudo baobab release import baobab-install.sh   a newer release, for new sites and every site's CLI

Versions are recorded inside the ZIP (bundle.json), never in the file name.
"""
from __future__ import annotations

import hashlib
import io
import json
import os
import shutil
import subprocess
import sys
import tempfile
import zipfile
from datetime import datetime, timezone
from pathlib import Path, PurePosixPath

INSTALLER = 'baobab-install.sh'
# Where the first installation keeps the release that later sites and CLI updates come from.
SYSTEM_RELEASE = Path('/var/lib/baobab/release')
# Operator pages from the docs site travel with the release for servers without internet access.
DOCS = {
    'install.md': 'docs/operate/install.mdx',
    'apps.md': 'docs/operate/apps.mdx',
    'configuration.md': 'docs/operate/configuration.mdx',
    'updates.md': 'docs/operate/updates.mdx',
    'upgrade-policy.md': 'docs/reference/upgrade-policy.mdx',
    'security.md': 'docs/build/security.mdx',
}

README = """# Baobab release

This release came inside baobab-install.sh. On a fresh server:

    sudo bash baobab-install.sh --check     prerequisites, port and contents; changes nothing
    sudo bash baobab-install.sh             install Baobab
    sudo bash baobab-install.sh --replace   remove any old installation and its data, then install

Afterwards, use the baobab command:

    sudo baobab site add acme --port 8082   a further, separate site
    sudo baobab release import FILE         take a newer baobab-install.sh

Versions are in bundle.json; operator guides are in docs/.
"""


def build_installer(workspace, output_dir: Path, *, build: bool = True, contract: Path | None = None) -> Path:
    """Build dist/baobab-install.sh: the installer script followed by the release ZIP."""
    from baobab_cli.services import release
    output_dir = output_dir.expanduser().resolve()
    target = output_dir / INSTALLER
    if target.exists():
        raise ValueError(f'{target} already exists; remove it or choose another folder so releases never mix.')
    root = workspace.root
    with tempfile.TemporaryDirectory(prefix='baobab-bundle-', dir=workspace.config_dir) as temporary:
        temporary = Path(temporary)
        server = release.package_server(workspace, temporary / 'server-release.zip', build=build)
        server_manifest, _ = release.read_bundle(server, 'server')
        subprocess.run([sys.executable, '-m', 'pip', 'wheel', '--no-deps', '--quiet', '--wheel-dir',
                        str(temporary / 'cli'), str(root / 'baobab-cli')], check=True)
        wheels = sorted((temporary / 'cli').glob('baobab_cli-*.whl'))
        if len(wheels) != 1:
            raise ValueError('Expected exactly one CLI wheel')
        wheel = wheels[0]
        with zipfile.ZipFile(wheel) as package:
            if package.testzip() or not any(name.endswith('/entry_points.txt') for name in package.namelist()):
                raise ValueError('The CLI wheel is damaged or has no command')
        files = {
            'server-release.zip': server.read_bytes(),
            f'cli/{wheel.name}': wheel.read_bytes(),
            # Inside the bundle the scripts keep their deploy/ names: installed servers look for them there.
            'deploy/install-runtime.sh': _lf(root / 'scripts/install/install-runtime.sh'),
            'deploy/existing-install.py': _lf(root / 'scripts/install/existing-install.py'),
            'README.md': README.encode('utf-8'),
            'CHANGELOG.md': (root / 'CHANGELOG.md').read_bytes(),
            'bundle.json': json.dumps({
                'framework': server_manifest.get('version'),
                'cli': wheel.name.split('-')[1],
                'built_at': datetime.now(timezone.utc).isoformat(timespec='seconds'),
                'source': _commit(root),
            }, indent=2).encode('utf-8'),
        }
        for name, source in DOCS.items():
            files[f'docs/{name}'] = (root / source).read_bytes()
        if contract:
            files['upgrade-contract.json'] = _checked_contract(contract, files['server-release.zip'])
        files['SHA256SUMS'] = ''.join(f'{hashlib.sha256(data).hexdigest()}  {name}\n'
                                      for name, data in sorted(files.items())).encode('utf-8')
        payload = io.BytesIO()
        with zipfile.ZipFile(payload, 'w', compression=zipfile.ZIP_DEFLATED) as archive:
            for name, data in sorted(files.items()):
                archive.writestr(name, data)
        output_dir.mkdir(parents=True, exist_ok=True)
        pending = target.with_suffix('.pending')
        pending.write_bytes(_lf(root / 'scripts/install/install.sh') + payload.getvalue())
        verify(pending)
        pending.replace(target)
    try:
        target.chmod(0o755)
    except OSError:
        pass
    return target


def verify(installer: Path) -> dict:
    """Check every file of the release inside an installer; return its bundle.json."""
    try:
        package = zipfile.ZipFile(installer)
    except (zipfile.BadZipFile, OSError) as error:
        raise ValueError(f'{installer} is not a Baobab installer, or it is damaged.') from error
    with package:
        names = package.namelist()
        if len(names) != len(set(names)):
            raise ValueError('The release lists a path twice.')
        for item in package.infolist():
            path = PurePosixPath(item.filename)
            if path.is_absolute() or '..' in path.parts or '\\' in item.filename or ':' in item.filename \
                    or (item.external_attr >> 16) & 0o170000 == 0o120000:
                raise ValueError('The release contains an unsafe path.')
        if 'SHA256SUMS' not in names:
            raise ValueError('The release has no checksum list.')
        checksums = dict(reversed(line.split('  ', 1)) for line in package.read('SHA256SUMS').decode().splitlines())
        if set(names) != set(checksums) | {'SHA256SUMS'}:
            raise ValueError('The release contents differ from its checksum list.')
        for name, digest in checksums.items():
            try:
                content = package.read(name)
            except zipfile.BadZipFile as error:  # its CRC no longer matches
                raise ValueError(f'A file in the release is damaged: {name}') from error
            if hashlib.sha256(content).hexdigest() != digest:
                raise ValueError(f'A file in the release is damaged: {name}')
        return json.loads(package.read('bundle.json'))


def import_release(installer: Path, store: Path = SYSTEM_RELEASE) -> dict:
    """Verify an installer and make its release the one new sites and CLI updates use."""
    bundle = verify(installer)
    staging = store.with_name(store.name + '.pending')
    if staging.exists():
        shutil.rmtree(staging)
    staging.mkdir(parents=True)
    with zipfile.ZipFile(installer) as package:
        package.extractall(staging)
    for path in [staging, *staging.rglob('*')]:
        path.chmod(0o755 if path.is_dir() else 0o644)
    previous = store.with_name(store.name + '.previous')
    if previous.exists():
        shutil.rmtree(previous)
    if store.exists():
        store.rename(previous)
    staging.rename(store)
    if previous.exists():
        shutil.rmtree(previous)
    return bundle


def update_site_clis(store: Path, sites: list[dict]) -> list[str]:
    """Install the stored release's CLI wheel into every registered site's CLI."""
    wheels = sorted((store / 'cli').glob('baobab_cli-*.whl'))
    if len(wheels) != 1:
        raise ValueError(f'{store} holds no single CLI wheel; import a release first.')
    updated = []
    for site in sites:
        cli = Path(site.get('cli') or '')
        python = cli / 'venv/bin/python'
        if not python.is_file():
            continue
        subprocess.run([str(python), '-m', 'pip', 'install', '--quiet', str(wheels[0])], check=True)
        subprocess.run(['chmod', '-R', 'a+rX', str(cli)], check=True)
        updated.append(site['name'])
    return updated


def is_root() -> bool:
    return hasattr(os, 'geteuid') and os.geteuid() == 0


def _lf(path: Path) -> bytes:
    """Shell scripts must reach Linux with Unix line endings, whatever the build host checked out."""
    return path.read_bytes().replace(b'\r\n', b'\n')


def _commit(root: Path) -> str | None:
    result = subprocess.run(['git', 'rev-parse', 'HEAD'], cwd=root, capture_output=True, text=True,
                            encoding='utf-8', errors='replace', check=False)
    return (result.stdout.strip() or None) if result.returncode == 0 else None


def _checked_contract(path: Path, server: bytes) -> bytes:
    from baobab_cli.services.upgrade_safety import validate_contract
    contract = json.loads(path.read_text(encoding='utf-8'))
    validate_contract(contract, {'fingerprint': contract['source'], 'epoch': contract['from_epoch']})
    available = {('server', hashlib.sha256(server).hexdigest())}
    if not {(item['kind'], item['sha256']) for item in contract['targets']}.issubset(available):
        raise ValueError('The upgrade contract targets a different server package than this release.')
    return path.read_bytes()
