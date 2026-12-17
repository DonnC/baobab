"""The site's key folder, as backups see it.

The server owns the keys: it creates ``.baobab/keys/site.key`` on first start, and every other ``*.key`` file there is
an earlier key that still opens what it encrypted. ``BAOBAB_SECRET_KEY``, when set, is the current key instead and is
managed by the deployment. Backups carry the folder so a restore can always read its Secret values.
"""
from __future__ import annotations

import base64
import hashlib
import os
import stat
from pathlib import Path
from typing import Callable, Mapping

ENVIRONMENT_VARIABLE = 'BAOBAB_SECRET_KEY'
CURRENT = 'site.key'


def key_dir(root: Path) -> Path:
    return root / '.baobab' / 'keys'


def key_id(material: str) -> str:
    """Matches the server: the first 16 hex digits of SHA-256 over the raw key."""
    return hashlib.sha256(_decode(material)).hexdigest()[:16]


def environment_key(environment: Mapping[str, str] | None = None) -> str | None:
    value = (os.environ if environment is None else environment).get(ENVIRONMENT_VARIABLE, '').strip()
    if not value:
        return None
    _decode(value)
    return value


def keyring(root: Path) -> dict[str, str]:
    """Every key in the folder, by id. The current one (``site.key``) comes first."""
    folder = key_dir(root)
    if not folder.is_dir():
        return {}
    files = sorted(folder.glob('*.key'), key=lambda path: (path.name != CURRENT, path.name))
    return {key_id(material): material for material in (_read(path) for path in files)}


def current_id(root: Path, environment: Mapping[str, str] | None = None) -> str | None:
    """The id of the key the server encrypts new values with, or None before its first start."""
    inline = environment_key(environment)
    if inline:
        return key_id(inline)
    current = key_dir(root) / CURRENT
    return key_id(_read(current)) if current.is_file() else None


def available(root: Path, wanted: str, environment: Mapping[str, str] | None = None) -> bool:
    inline = environment_key(environment)
    return (inline is not None and key_id(inline) == wanted) or wanted in keyring(root)


def check(root: Path, keys: Mapping[str, str], current: str | None, environment: Mapping[str, str] | None = None) -> None:
    """Refuses, before anything changes, data whose Secret values this site could not read after ``install``."""
    for wanted, material in keys.items():
        if key_id(material) != wanted:
            raise ValueError(f'Key {wanted} in the backup does not match its contents.')
    inline = environment_key(environment)
    if inline and current and key_id(inline) != current:
        raise ValueError(f'{ENVIRONMENT_VARIABLE} holds key {key_id(inline)}, but this data was written with key {current}. '
                         f'Set {ENVIRONMENT_VARIABLE} to that key; nothing was changed.')
    if current and not inline and current not in keys and current not in keyring(root):
        raise ValueError(f'This data was written with site key {current}, which neither the backup nor this site holds. '
                         f'Set {ENVIRONMENT_VARIABLE} to it; nothing was changed.')


def install(root: Path, keys: Mapping[str, str], current: str | None, environment: Mapping[str, str] | None = None) -> None:
    """Adds ``keys`` to the site's folder and makes ``current`` the key for new values. No key is ever deleted: a
    replaced ``site.key`` stays in the folder under its id."""
    check(root, keys, current, environment)
    inline = environment_key(environment)
    folder = key_dir(root)
    folder.mkdir(parents=True, exist_ok=True)
    if os.name != 'nt':
        os.chmod(folder, stat.S_IRWXU)
    present = keyring(root)
    for wanted, material in keys.items():
        if wanted not in present:
            _write(folder / f'{wanted}.key', material)
    if inline or not current:
        return
    site = folder / CURRENT
    if site.is_file():
        existing = key_id(_read(site))
        if existing == current:
            return
        retired = folder / f'{existing}.key'
        if retired.exists():
            site.unlink()
        else:
            site.replace(retired)
    (folder / f'{current}.key').replace(site)


def remember(root: Path) -> Callable[[], None]:
    """The key folder as it is now; calling the result puts it back, for a restore that did not finish."""
    folder = key_dir(root)
    before = {path.name: path.read_bytes() for path in folder.glob('*.key')} if folder.is_dir() else {}

    def put_back() -> None:
        for path in folder.glob('*.key'):
            if path.name not in before or path.read_bytes() != before[path.name]:
                path.unlink()
        for name, content in before.items():
            if not (folder / name).exists():
                _write(folder / name, content.decode('ascii').rstrip('\n'))
    return put_back


def copy(source_root: Path, target_root: Path) -> list[str]:
    """Copies the key folder as it is, owner-only, into another runtime folder (snapshots, rehearsals)."""
    keys = keyring(source_root)
    if not keys:
        return []
    folder = key_dir(target_root)
    folder.mkdir(parents=True, exist_ok=True)
    if os.name != 'nt':
        os.chmod(folder, stat.S_IRWXU)
    for path in key_dir(source_root).glob('*.key'):
        _write(folder / path.name, _read(path))
    return sorted(keys)


def _write(path: Path, material: str) -> None:
    descriptor = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(descriptor, 'w', encoding='ascii') as handle:
        handle.write(material + '\n')


def _read(path: Path) -> str:
    if os.name != 'nt' and path.stat().st_mode & (stat.S_IRWXG | stat.S_IRWXO):
        raise ValueError(f'{path} must be readable by its owner only. Run: chmod 600 {path}')
    material = path.read_text(encoding='ascii').strip()
    _decode(material)
    return material


def _decode(material: str) -> bytes:
    try:
        raw = base64.b64decode(material, validate=True)
    except ValueError as error:
        raise ValueError('A site key must be base64 of 32 bytes.') from error
    if len(raw) != 32:
        raise ValueError('A site key must be base64 of 32 bytes.')
    return raw
