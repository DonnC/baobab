#!/bin/sh
# Starts Baobab. Extra arguments go to the server, for example --logging.level.com.baobab=debug.
set -eu
cd /opt/baobab
umask 027
if [ -n "${BAOBAB_DB_PASSWORD_FILE:-}" ]; then
  BAOBAB_DB_PASSWORD=$(cat "$BAOBAB_DB_PASSWORD_FILE")
  export BAOBAB_DB_PASSWORD
fi
for name in BAOBAB_DB_URL BAOBAB_DB_USER BAOBAB_DB_PASSWORD; do
  eval "value=\${$name:-}"
  [ -n "$value" ] || { echo "Set $name. See docs/operate/docker.mdx." >&2; exit 1; }
done
# The image decides which apps are installed; the volume keeps the data.
cp image/installed-apps.json image/production-runtime.json .baobab/
exec java -XX:MaxRAMPercentage=75 @runtime/launch.args \
  --spring.config.additional-location=file:/opt/baobab/image/container.properties "$@"
