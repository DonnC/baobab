#!/usr/bin/env bash
# Installs Baobab from the baobab-linux.zip beside this script. Nothing to unzip or stage by hand:
#   sudo bash install.sh --check                  check prerequisites, ports and checksums only
#   sudo bash install.sh                          install the first site
#   sudo bash install.sh --site acme --port 8082  add a separate site
# It only ever creates a fresh installation; existing ones are updated with `baobab release upgrade`.
set -Eeuo pipefail
umask 077
here=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd -P)
bundle="$here/baobab-linux.zip"
if [[ "${1:-}" == --bundle ]]; then bundle=$(realpath -- "$2"); shift 2; fi
case "${1:-}" in
  -h|--help)
    echo 'Usage: sudo bash install.sh [--bundle PATH] [--check] [--site NAME --port PORT] [--context-path /PATH] [--prefix DIR] [--user]'
    echo 'Keep baobab-linux.zip and baobab-linux.zip.sha256 next to this script, or name the ZIP with --bundle.'
    exit 0;;
esac
command -v python3 >/dev/null || { echo '[MISSING] Python 3.10+: install python3 first.'; exit 1; }
python3 -c 'import sys; assert sys.version_info >= (3,10)' 2>/dev/null || { echo '[MISSING] Python 3.10+'; exit 1; }
[[ -f "$bundle" ]] || { echo "No bundle at $bundle. Keep baobab-linux.zip next to install.sh, or pass --bundle PATH."; exit 1; }
stage=$(mktemp -d /var/tmp/baobab-release.XXXXXX)
cleanup_stage() {
  # Only our own extraction directory, never an installation or a path someone supplied.
  [[ "$stage" == /var/tmp/baobab-release.* && -d "$stage" && ! -L "$stage" ]] && rm -r -- "$stage"
}
trap cleanup_stage EXIT
python3 - "$bundle" "$stage" <<'PY'
import hashlib, pathlib, sys, zipfile
archive, stage = pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2])
sidecar = pathlib.Path(str(archive) + '.sha256')
if not sidecar.is_file():
    raise SystemExit(f'Missing {sidecar.name}: copy it with the bundle; it proves the ZIP arrived intact.')
if hashlib.sha256(archive.read_bytes()).hexdigest() != sidecar.read_text().split()[0]:
    raise SystemExit('The bundle does not match its checksum; nothing was installed. Copy it again.')
print('[OK] Bundle checksum')
with zipfile.ZipFile(archive) as package:
    names = package.namelist()
    if len(names) != len(set(names)) or sum(i.file_size for i in package.infolist()) > 2 * 1024**3:
        raise SystemExit('The bundle has duplicate paths or is too large.')
    for item in package.infolist():
        path = pathlib.PurePosixPath(item.filename)
        if path.is_absolute() or '..' in path.parts or '\\' in item.filename or ':' in item.filename \
                or (item.external_attr >> 16) & 0o170000 == 0o120000:
            raise SystemExit('The bundle contains an unsafe path.')
    checksums = {}
    for line in package.read('SHA256SUMS').decode().splitlines():
        digest, name = line.split('  ', 1)
        if name in checksums:
            raise SystemExit('The bundle lists a file twice.')
        checksums[name] = digest
    if set(names) != set(checksums) | {'SHA256SUMS'}:
        raise SystemExit('The bundle contents differ from its checksum list.')
    for name, digest in checksums.items():
        if hashlib.sha256(package.read(name)).hexdigest() != digest:
            raise SystemExit('A file in the bundle is damaged: ' + name)
    print('[OK] Every file in the bundle')
    package.extractall(stage)
PY
bash "$stage/deploy/install-runtime.sh" --release-dir "$stage" "$@"
