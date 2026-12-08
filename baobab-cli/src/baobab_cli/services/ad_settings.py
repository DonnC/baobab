"""Private deployment configuration shared with Desk; never tests user passwords."""
from pathlib import Path
import os
import re
import tempfile
from urllib.parse import urlsplit

PREFIX = 'baobab.security.authentication.ad.'
FILE = 'authentication-ad.properties'


def read(path: Path) -> dict[str, str]:
    if not path.exists():
        return {}
    def decode(value):
        decoded = re.sub(r'\\u([0-9a-fA-F]{4})|\\(.)', lambda m: chr(int(m[1], 16)) if m[1] else {'n': '\n', 'r': '\r', 't': '\t', 'f': '\f'}.get(m[2], m[2]), value)
        return decoded.encode('utf-16', errors='surrogatepass').decode('utf-16')
    result = {}
    for line in path.read_text(encoding='iso-8859-1').splitlines():
        if line.startswith(PREFIX) and '=' in line:
            key, value = line.split('=', 1)
            result[key[len(PREFIX):]] = decode(value)
    return result


def save(path: Path, values: dict[str, str]) -> None:
    if values.get('enabled') == 'true':
        url = urlsplit(values.get('url', ''))
        if url.scheme != 'ldaps' or not url.hostname or url.username or url.password or url.path or url.query or url.fragment:
            raise ValueError('Use an ldaps:// certificate DNS endpoint without credentials or a path.')
        if any(not values.get(key, '').strip() for key in ('bind-user', 'bind-password', 'tenant', 'source', 'user-filter')):
            raise ValueError('Enabled AD settings need a lookup account/password, workspace, source and filter.')
    def encode(value):
        # Java Properties.store uses escapes; UTF-16 escapes preserve non-ASCII secrets exactly.
        result = ''
        for char in value:
            if char in '\\=:#! ': result += '\\' + char
            elif char == '\n': result += '\\n'
            elif char == '\r': result += '\\r'
            elif char == '\t': result += '\\t'
            elif ord(char) < 32 or ord(char) > 126:
                encoded = char.encode('utf-16-be')
                result += ''.join('\\u' + encoded[i:i+2].hex() for i in range(0, len(encoded), 2))
            else: result += char
        return result
    path.parent.mkdir(parents=True, exist_ok=True)
    descriptor, temporary = tempfile.mkstemp(prefix='.ad-settings-', dir=path.parent)
    try:
        with os.fdopen(descriptor, 'w', encoding='ascii') as output:
            output.write('# Private Baobab AD configuration; restart to apply\n')
            for key, value in values.items():
                if not re.fullmatch('[a-z-]+', key): raise ValueError('Invalid AD setting name')
                output.write(PREFIX + key + '=' + encode(value) + '\n')
        os.replace(temporary, path)
    finally:
        Path(temporary).unlink(missing_ok=True)
