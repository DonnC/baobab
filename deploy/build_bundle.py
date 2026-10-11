"""Assemble verified compiled releases and an installable CLI wheel for transfer.

Run on the developer host, not the production server. Existing outputs are refused.
"""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import sys
import zipfile


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--server', type=Path, required=True)
    parser.add_argument('--app', type=Path, required=True)
    parser.add_argument('--wheel', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--notes', default='RELEASE-2026-10-09-R2.md')
    parser.add_argument('--contract', type=Path, help='Reviewed/tested exact-source upgrade contract to include.')
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[1]
    # Release runbooks are archived separately from the public docs.page site.
    release_docs = root / 'site-docs' / 'docs'
    sys.path.insert(0, str(root / 'baobab-cli/src'))
    from baobab_cli.services.release import read_bundle

    read_bundle(args.server, 'server')
    read_bundle(args.app, 'app')
    with zipfile.ZipFile(args.wheel) as wheel:
        if wheel.testzip():
            raise ValueError('CLI wheel checksum failure')
        if not any(name.endswith('/entry_points.txt') for name in wheel.namelist()):
            raise ValueError('CLI wheel has no executable entry points')
        if any('__editable__' in name for name in wheel.namelist()):
            raise ValueError('Production requires a non-editable wheel')

    files = {
        'server-release.zip': args.server.read_bytes(),
        'task-release.zip': args.app.read_bytes(),
        f'cli/{args.wheel.name}': args.wheel.read_bytes(),
        'README.md': (release_docs / args.notes).read_bytes().replace(b'](', b'](docs/'),
        'deploy/install.sh': (root / 'deploy/install.sh').read_bytes().replace(b'\r\n', b'\n'),
        'deploy/bootstrap.sh': (root / 'deploy/bootstrap.sh').read_bytes().replace(b'\r\n', b'\n'),
        'deploy/resume-20261009.sh': (root / 'deploy/resume-20261009.sh').read_bytes().replace(b'\r\n', b'\n'),
    }
    if args.contract:
        from baobab_cli.services.upgrade_safety import validate_contract
        contract = json.loads(args.contract.read_text())
        validate_contract(contract, {'fingerprint': contract['source'], 'epoch': contract['from_epoch']})
        available = {('server', hashlib.sha256(files['server-release.zip']).hexdigest()),
                     ('app', hashlib.sha256(files['task-release.zip']).hexdigest())}
        if not {(item['kind'], item['sha256']) for item in contract['targets']}.issubset(available):
            raise ValueError('Upgrade contract targets do not match the supplied compiled packages.')
        files['upgrade-contract.json'] = args.contract.read_bytes()
    for name in (
        'INSTALLER-AND-UPDATES.md', 'RELEASE-2026-10-09.md', args.notes,
        'INSTALLER-VERIFICATION-2026-10-05.md', 'WSL-UBUNTU-H2-LOCAL-TESTING.md',
        'LINUX-TEST-DEPLOYMENT.md', 'NGINX-PREFIX-DEPLOYMENT.md',
        'PRODUCTION-RELEASES.md', 'AUTHENTICATION.md', 'DATA-SAFE-UPGRADES.md',
        'DATA-SAFETY-VERIFICATION-2026-10-09.md',
    ):
        files[f'docs/{name}'] = (release_docs / name).read_bytes()
    files['SHA256SUMS'] = ''.join(
        f'{hashlib.sha256(data).hexdigest()}  {name}\n'
        for name, data in sorted(files.items())
    ).encode('utf-8')
    output = args.output.resolve()
    sidecar = Path(str(output) + '.sha256')
    bootstrap = output.with_name(output.stem.replace('baobab-linux-wizard', 'baobab-install') + '.sh')
    if any(path.exists() for path in (output, sidecar, bootstrap)):
        raise ValueError('Release or companion files already exist; choose a fresh output name.')
    output.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(output, 'x', compression=zipfile.ZIP_DEFLATED) as archive:
        for name, data in sorted(files.items()):
            archive.writestr(name, data)
    with zipfile.ZipFile(output) as archive:
        if archive.testzip():
            raise ValueError('Transfer ZIP checksum failure')
        for name, data in files.items():
            if archive.read(name) != data:
                raise ValueError(f'Transfer ZIP payload mismatch: {name}')
    digest = hashlib.sha256(output.read_bytes()).hexdigest()
    sidecar.write_text(f'{digest}  {output.name}\n', encoding='utf-8')
    bootstrap.write_bytes(files['deploy/bootstrap.sh'])
    print(f'{digest}  {output}')
    print(f'Companion installer: {bootstrap}')


if __name__ == '__main__':
    main()
