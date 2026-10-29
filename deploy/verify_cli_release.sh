#!/usr/bin/env bash
# Developer-host Linux smoke check; does not install a service or change a runtime.
set -Eeuo pipefail
[[ $# -ge 1 && $# -le 2 ]] || { echo 'Usage: bash verify_cli_release.sh WHEEL [EXISTING_RUNTIME]'; exit 2; }
wheel=$(realpath -- "$1")
probe_dir=$(mktemp -d /tmp/baobab-cli-release.XXXXXX)
printf 'Isolated CLI verification environment: %s\n' "$probe_dir"
python3 -m venv "$probe_dir/venv"
"$probe_dir/venv/bin/python" -m pip install "$wheel"
"$probe_dir/venv/bin/baobab" --version
JAVA_TOOL_OPTIONS=-Djava.net.preferIPv4Stack=true "$probe_dir/venv/bin/python" -c 'from baobab_cli.services.java_runtime import resolve_java, java_major_version; runtime=resolve_java(); print(runtime, java_major_version(runtime)); assert java_major_version(runtime) >= 17'
if [[ $# == 2 ]]; then
  "$probe_dir/venv/bin/baobab" status --check --target "$2"
fi
