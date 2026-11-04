"""The Linux installation bundle: what an operator copies to a server to install Baobab.

Every bundle has the same three file names, so instructions never change between builds:

    baobab-linux.zip          server release, CLI wheel, installer, docs, SHA256SUMS
    baobab-linux.zip.sha256   checksum of the ZIP, checked before anything is extracted
    install.sh                verifies the ZIP beside it, then runs the installer inside it

Versions are recorded inside the ZIP (bundle.json), not in the file names.
"""
from __future__ import annotations

import hashlib
import json
import subprocess
import sys
import tempfile
import zipfile
from datetime import datetime, timezone
from pathlib import Path

BUNDLE = 'baobab-linux.zip'
INSTALLER = 'install.sh'
# Operator pages from the docs site travel with the bundle for servers without internet access.
DOCS = {
    'install.md': 'docs/operate/install.mdx',
    'apps.md': 'docs/operate/apps.mdx',
    'configuration.md': 'docs/operate/configuration.mdx',
    'updates.md': 'docs/operate/updates.mdx',
    'upgrade-policy.md': 'docs/reference/upgrade-policy.mdx',
    'security.md': 'docs/build/security.mdx',
}

README = """# Baobab for Linux

On a fresh server, with this folder's three files together:

```bash
sudo bash install.sh --check     # prerequisites, ports and checksums; changes nothing
sudo bash install.sh             # install the first site
sudo bash install.sh --site acme --port 8082    # add a separate site
```

The installer never changes an existing installation. Update one with `baobab release upgrade`;
see docs/updates.md. Versions of everything in this bundle are listed in bundle.json.
"""


def build_linux_bundle(workspace, output_dir: Path, *, build: bool = True, contract: Path | None = None) -> list[Path]:
    from baobab_cli.services import release
    output_dir = output_dir.expanduser().resolve()
    targets = [output_dir / BUNDLE, output_dir / (BUNDLE + '.sha256'), output_dir / INSTALLER]
    if any(path.exists() for path in targets):
        raise ValueError(f'{output_dir} already holds a bundle; choose an empty folder so releases never mix.')
    root = workspace.root
    with tempfile.TemporaryDirectory(prefix='baobab-bundle-') as temporary:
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
            'deploy/install-runtime.sh': _lf(root / 'deploy/install-runtime.sh'),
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
        output_dir.mkdir(parents=True, exist_ok=True)
        with zipfile.ZipFile(targets[0], 'x', compression=zipfile.ZIP_DEFLATED) as archive:
            for name, data in sorted(files.items()):
                archive.writestr(name, data)
        with zipfile.ZipFile(targets[0]) as archive:
            if archive.testzip() or any(archive.read(name) != data for name, data in files.items()):
                raise ValueError('The bundle did not read back identically')
    digest = hashlib.sha256(targets[0].read_bytes()).hexdigest()
    targets[1].write_text(f'{digest}  {BUNDLE}\n', encoding='utf-8')
    targets[2].write_bytes(_lf(root / 'deploy/install.sh'))
    return targets


def _lf(path: Path) -> bytes:
    """Shell scripts must reach Linux with Unix line endings, whatever the build host checked out."""
    return path.read_bytes().replace(b'\r\n', b'\n')


def _commit(root: Path) -> str | None:
    result = subprocess.run(['git', 'rev-parse', 'HEAD'], cwd=root, capture_output=True, text=True,
                            encoding='utf-8', errors='replace', check=False)
    return result.stdout.strip() or None if result.returncode == 0 else None


def _checked_contract(path: Path, server: bytes) -> bytes:
    from baobab_cli.services.upgrade_safety import validate_contract
    contract = json.loads(path.read_text(encoding='utf-8'))
    validate_contract(contract, {'fingerprint': contract['source'], 'epoch': contract['from_epoch']})
    available = {('server', hashlib.sha256(server).hexdigest())}
    if not {(item['kind'], item['sha256']) for item in contract['targets']}.issubset(available):
        raise ValueError('The upgrade contract targets a different server package than this bundle.')
    return path.read_bytes()
