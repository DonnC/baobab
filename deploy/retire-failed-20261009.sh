#!/usr/bin/env bash
# Archive ONLY the recognizable, never-booted original installer failure.
set -Eeuo pipefail
umask 077
fail() { printf 'Retirement refused: %s\n' "$*" >&2; exit 1; }
[[ $EUID == 0 ]] || fail 'Run with sudo.'
for command in systemctl getent pgrep realpath mv mktemp userdel groupdel grep cut; do
  command -v "$command" >/dev/null || fail "Missing prerequisite $command; install it yourself first."
done
unit=/etc/systemd/system/baobab.service
runtime=/srv/baobab
cli=/opt/baobab-cli
entry=/usr/local/bin/baobab
rule=/etc/polkit-1/rules.d/49-baobab.rules
for path in "$unit" "$runtime" "$cli" "$entry"; do
  [[ -e "$path" && ! -L "$path" && $(realpath -- "$path") == "$path" ]] || fail "Missing, symlinked or unfamiliar target: $path"
done
grep -Fxq 'WorkingDirectory=/srv/baobab' "$unit" || fail 'Unknown working directory.'
grep -Fxq 'User=baobab' "$unit" || fail 'Unknown service user.'
grep -Fq ' -jar /srv/baobab/runtime/server/server.jar ' "$unit" || fail 'Not the original failed JAR-path release.'
[[ -f "$runtime/.baobab/production-runtime.json" ]] || fail 'Runtime marker missing.'
[[ ! -e "$runtime/.baobab/state/runtime-initialized.json" && ! -e "$runtime/.baobab/state/engine.json" && ! -e "$runtime/.baobab/logs/engine.out.log" ]] || fail 'Runtime may have booted. Use matched backup/recovery, not failure retirement.'
state=$(systemctl is-active baobab.service || true)
[[ "$state" == inactive || "$state" == failed ]] || fail 'Service is active or transitioning.'
account=$(getent passwd baobab) || fail 'Expected service account missing.'
[[ $(cut -d: -f6 <<< "$account") == "$runtime" && $(cut -d: -f7 <<< "$account") == /usr/sbin/nologin ]] || fail 'Unknown service account.'
! pgrep -u baobab >/dev/null || fail 'Service account still owns processes.'
grep -Fq '/opt/baobab-cli/' "$entry" || fail 'Unknown CLI launcher.'
[[ ! -L "$rule" ]] || fail 'Symlinked policy rule.'
if [[ -e "$rule" ]]; then grep -Fq 'subject.user === "baobab"' "$rule" || fail 'Unknown policy rule.'; fi
printf 'Known failed installation detected. No PostgreSQL data or Nginx configuration will be removed.\n'
printf 'Runtime, CLI, launcher, service unit and policy will be archived privately.\n'
read -r -p 'Type ARCHIVE FAILED INSTALL to continue: ' confirmation
[[ "$confirmation" == 'ARCHIVE FAILED INSTALL' ]] || fail 'Cancelled.'
archive=$(mktemp -d /var/tmp/baobab-retired-20261009.XXXXXX)
trap 'printf "Retirement interrupted. Recovery files: %s. Inspect before retrying.\n" "$archive" >&2' ERR
printf '%s\n' "$account" > "$archive/account.txt"
getent group baobab > "$archive/group.txt"
systemctl disable baobab.service
mv -- "$unit" "$archive/baobab.service"
mv -- "$runtime" "$archive/runtime"
mv -- "$cli" "$archive/cli"
mv -- "$entry" "$archive/baobab-command"
if [[ -e "$rule" ]]; then mv -- "$rule" "$archive/49-baobab.rules"; fi
systemctl daemon-reload
systemctl reset-failed baobab.service >/dev/null 2>&1 || true
userdel baobab
if getent group baobab >/dev/null; then groupdel baobab; fi
printf 'Retired failed local resources to %s. Data/configuration remain recoverable there.\n' "$archive"
printf 'PostgreSQL and Nginx were not touched. Now run the new fresh installer using an empty dedicated database.\n'
