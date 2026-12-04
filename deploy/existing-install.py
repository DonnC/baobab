"""Lists every Baobab installation on this server, for `baobab-install.sh --replace`.

Prints one tab-separated line per item: `unit NAME`, `account NAME` or `path PATH`. It only reads.
Paths come from the fixed installer layout, the site registry and the Baobab unit files, and a path
is listed only when it is clearly Baobab's, so a damaged unit file can never point removal at `/`.
"""
import argparse
import glob
import json
import os
import re
from pathlib import Path

LAYOUT = ('srv/baobab', 'srv/baobab-*', 'opt/baobab-cli', 'opt/baobab-cli-*',
          'usr/local/bin/baobab', 'usr/local/bin/baobab-*', 'etc/sudoers.d/baobab-*',
          'etc/polkit-1/rules.d/49-baobab.rules', 'etc/baobab', 'var/lib/baobab',
          'etc/systemd/system/baobab.service', 'etc/systemd/system/baobab-*.service')
PROTECTED = {'/', '/bin', '/boot', '/dev', '/etc', '/etc/baobab/sites', '/etc/polkit-1', '/etc/polkit-1/rules.d',
             '/etc/sudoers.d', '/etc/systemd', '/etc/systemd/system', '/home', '/lib', '/lib64', '/opt',
             '/proc', '/root', '/run', '/sbin', '/srv', '/sys', '/tmp', '/usr', '/usr/bin', '/usr/local',
             '/usr/local/bin', '/var', '/var/lib', '/var/tmp'}
ACCOUNT = re.compile(r'baobab(-[a-z][a-z0-9-]{1,30})?')


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--root', default='/', help='Filesystem root; tests point this at a fixture.')
    root = Path(parser.parse_args().root)

    def real(path):  # a path as it is on the server, from one under --root
        return '/' + Path(path).relative_to(root).as_posix()

    def under_root(server_path):
        return root / server_path.lstrip('/')

    units, accounts, candidates = set(), set(), set()
    for pattern in LAYOUT:
        candidates.update(real(p) for p in glob.glob(str(root / pattern)))
    for unit_file in glob.glob(str(root / 'etc/systemd/system/baobab*.service')):
        units.add(Path(unit_file).name)
        text = Path(unit_file).read_text(errors='replace')
        for pattern in (r'^WorkingDirectory=(/\S+)', r'^ExecStart=(/\S+)/venv/bin/python'):
            found = re.search(pattern, text, re.M)
            if found:
                candidates.add(found.group(1))
        user = re.search(r'^User=(\S+)', text, re.M)
        if user and ACCOUNT.fullmatch(user.group(1)):
            accounts.add(user.group(1))
    for registration in glob.glob(str(root / 'etc/baobab/sites/*.json')):
        try:
            site = json.loads(Path(registration).read_text())
        except (OSError, ValueError):
            continue
        candidates.update(site[key] for key in ('prefix', 'cli', 'command') if isinstance(site.get(key), str))
        if isinstance(site.get('unit'), str) and re.fullmatch(r'baobab[a-z0-9-]*\.service', site['unit']):
            units.add(site['unit'])
    passwd = under_root('/etc/passwd')
    if passwd.is_file():
        for line in passwd.read_text(errors='replace').splitlines():
            name = line.split(':', 1)[0]
            if ACCOUNT.fullmatch(name):
                accounts.add(name)

    def is_baobab(server_path):
        path = under_root(server_path)
        if 'baobab' in Path(server_path).name:
            return True
        return path.is_dir() and not path.is_symlink() and any(
            (path / marker).exists() for marker in ('.baobab', 'runtime/server.jar', 'venv/bin/baobab'))

    paths = set()
    for candidate in candidates:
        normal = os.path.normpath(candidate).replace(os.sep, '/')
        if not normal.startswith('/') or normal in PROTECTED or normal.count('/') < 2 and 'baobab' not in normal:
            continue
        if (under_root(normal).exists() or under_root(normal).is_symlink()) and is_baobab(normal):
            paths.add(normal)
    # Removing a directory removes what is inside it.
    paths = {p for p in paths if not any(p != other and p.startswith(other + '/') for other in paths)}
    for kind, values in (('unit', units), ('account', accounts), ('path', paths)):
        for value in sorted(values):
            print(f'{kind}\t{value}')


if __name__ == '__main__':
    main()
