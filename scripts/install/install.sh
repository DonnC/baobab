#!/usr/bin/env bash
# The first Baobab deployment on a Linux server: one file, with the release appended after this script.
#   sudo bash baobab-install.sh --check   check prerequisites, port and contents; changes nothing
#   sudo bash baobab-install.sh           install Baobab
#   sudo bash baobab-install.sh --replace remove every existing Baobab installation and its data, then install
# Everything afterwards is a baobab command: `sudo baobab site add`, `sudo baobab release import`, ...
set -Eeuo pipefail
umask 077
self=$(realpath -- "${BASH_SOURCE[0]}")
case "${1:-}" in
  -h|--help)
    echo 'Usage: sudo bash baobab-install.sh [--check] [--replace] [--port PORT] [--context-path /PATH] [--user --prefix DIR]'
    echo 'Installs Baobab from the release inside this file. Add further sites later with: sudo baobab site add NAME --port PORT'
    echo '--replace removes every Baobab installation on this server first, with its data, and empties the chosen database.'
    exit 0;;
esac
command -v python3 >/dev/null || { echo '[MISSING] Python 3.10+: install python3 first.'; exit 1; }
python3 -c 'import sys; assert sys.version_info >= (3,10)' 2>/dev/null || { echo '[MISSING] Python 3.10+'; exit 1; }
stage=$(mktemp -d /var/tmp/baobab-release.XXXXXX)
cleanup_stage() {
  # Only our own extraction directory, never an installation or a path someone supplied.
  [[ "$stage" == /var/tmp/baobab-release.* && -d "$stage" && ! -L "$stage" ]] && rm -r -- "$stage"
}
trap cleanup_stage EXIT
python3 - "$self" "$stage" <<'PY'
import hashlib, pathlib, sys, zipfile
installer, stage = pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2])
try:
    package = zipfile.ZipFile(installer)  # the release ZIP is appended to this script
except zipfile.BadZipFile:
    raise SystemExit('This installer is incomplete or damaged; copy baobab-install.sh again.')
with package:
    names = package.namelist()
    if len(names) != len(set(names)) or sum(i.file_size for i in package.infolist()) > 2 * 1024**3:
        raise SystemExit('The release has duplicate paths or is too large.')
    for item in package.infolist():
        path = pathlib.PurePosixPath(item.filename)
        if path.is_absolute() or '..' in path.parts or '\\' in item.filename or ':' in item.filename \
                or (item.external_attr >> 16) & 0o170000 == 0o120000:
            raise SystemExit('The release contains an unsafe path.')
    checksums = {}
    for line in package.read('SHA256SUMS').decode().splitlines():
        digest, name = line.split('  ', 1)
        if name in checksums:
            raise SystemExit('The release lists a file twice.')
        checksums[name] = digest
    if set(names) != set(checksums) | {'SHA256SUMS'}:
        raise SystemExit('The release contents differ from its checksum list.')
    for name, digest in checksums.items():
        try:
            content = package.read(name)
        except zipfile.BadZipFile:  # its CRC no longer matches
            content = b''
        if hashlib.sha256(content).hexdigest() != digest:
            raise SystemExit('A file in the release is damaged: ' + name + '. Copy baobab-install.sh again.')
    print('[OK] Every file in the release')
    package.extractall(stage)
PY
bash "$stage/deploy/install-runtime.sh" --release-dir "$stage" "$@"
exit
