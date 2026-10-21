#!/usr/bin/env bash
# Companion to the transfer ZIP: no unzip, staging commands, or apt installs needed.
set -Eeuo pipefail
umask 077
[[ $# -ge 1 ]] || { echo 'Usage: sudo bash baobab-install.sh RELEASE.zip [--check | --retire-failed-20261009 | installer options]'; exit 2; }
command -v python3 >/dev/null || { echo '[MISSING] Python 3.10+: install python3 yourself first.'; exit 1; }
python3 -c 'import sys; assert sys.version_info >= (3,10)' || { echo '[MISSING] Python 3.10+'; exit 1; }
echo '[OK] Python 3.10+; ZIP extraction uses the standard library (unzip not required).'
archive=$1; shift
stage=$(mktemp -d /var/tmp/baobab-release.XXXXXX)
cleanup_stage() {
  # Only our unique extraction directory, never an installation or user-supplied path.
  [[ "$stage" == /var/tmp/baobab-release.* && -d "$stage" && ! -L "$stage" ]] && rm -r -- "$stage"
}
trap cleanup_stage EXIT
python3 - "$archive" "$stage" <<'PY'
import hashlib, pathlib, sys, zipfile
archive, stage = pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2])
sidecar = pathlib.Path(str(archive) + '.sha256')
if not sidecar.is_file():
    raise SystemExit('Missing trusted outer digest: receive RELEASE.zip.sha256 with your release ZIP.')
expected = sidecar.read_text().split()[0]
actual = hashlib.sha256(archive.read_bytes()).hexdigest()
if actual != expected:
    raise SystemExit('Outer ZIP checksum mismatch; nothing installed.')
print('[OK] Outer ZIP SHA-256')
with zipfile.ZipFile(archive) as package:
    names = package.namelist()
    if len(names) != len(set(names)) or sum(i.file_size for i in package.infolist()) > 2 * 1024**3:
        raise SystemExit('Duplicate paths or oversized ZIP.')
    for item in package.infolist():
        path = pathlib.PurePosixPath(item.filename)
        if path.is_absolute() or '..' in path.parts or '\\' in item.filename or ':' in item.filename or (item.external_attr >> 16) & 0o170000 == 0o120000:
            raise SystemExit('Unsafe ZIP entry.')
    checksums = {}
    for line in package.read('SHA256SUMS').decode().splitlines():
        digest, name = line.split('  ', 1)
        if name in checksums:
            raise SystemExit('Duplicate checksum entry.')
        checksums[name] = digest
    if set(names) != set(checksums) | {'SHA256SUMS'}:
        raise SystemExit('ZIP file inventory differs from checksum manifest.')
    for name, digest in checksums.items():
        if hashlib.sha256(package.read(name)).hexdigest() != digest:
            raise SystemExit('Payload checksum mismatch: ' + name)
    print('[OK] Every release payload checksum; extracting private staging directory')
    package.extractall(stage)
PY
if [[ ${1:-} == --retire-failed-20261009 ]]; then
  shift
  [[ $# == 0 ]] || { echo 'Retirement does not accept fresh-install options.'; exit 2; }
  bash "$stage/deploy/retire-failed-20261009.sh"
elif [[ ${1:-} == --resume-20261009 ]]; then
  shift
  [[ $# == 0 ]] || { echo 'Resume does not accept fresh-install options.'; exit 2; }
  echo 'In-place resume of the old installer is no longer supported. Use --retire-failed-20261009 only for the recognized never-booted failure, then install fresh. Existing data was not changed.' >&2
  exit 2
else
  bash "$stage/deploy/install.sh" "$@"
fi
