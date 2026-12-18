# syntax=docker/dockerfile:1
# Baobab with Desk and, optionally, apps from baobab-apps/:
#   docker build -t baobab --build-arg APPS="task" .
# docs/operate/docker.mdx explains how to run it.

FROM node:22-bookworm-slim AS node

# What this stage produces runs on any processor, so it is built once, on the builder's own.
FROM --platform=$BUILDPLATFORM eclipse-temurin:25-jdk AS build
COPY --from=node /usr/local/bin /usr/local/bin
COPY --from=node /usr/local/lib/node_modules /usr/local/lib/node_modules
WORKDIR /src
COPY . .
ARG APPS=""
ENV NG_CLI_ANALYTICS=false
RUN --mount=type=cache,target=/root/.m2 --mount=type=cache,target=/root/.npm <<'SH'
set -eu
baobab=baobab-cli/bin/baobab
for app in $APPS; do $baobab app install "$app" --no-sample-data; done
# Tests belong to the project's checks, not to packaging; the build skips them.
$baobab build
root=/opt/baobab
mkdir -p $root/baobab-server $root/baobab-apps $root/image $root/runtime /out/data
cp "$(ls baobab-server/target/baobab-server-*.jar | grep -v -e '-plain' -e '-sources' | head -1)" $root/baobab-server/server.jar
cp -r .baobab/desk $root/desk
# Each app: its resources as files, which the server reads, and its code and libraries, which Java loads.
loader=""
for app in $APPS; do
  module=$(dirname "$(dirname "$(dirname "$(dirname "$(grep -l "\"app_id\" *: *\"$app\"" baobab-apps/*/src/main/resources/baobab-app.json | head -1)")")")")
  target=$root/baobab-apps/$(basename "$module")
  mkdir -p "$target/lib"
  cp -r "$module/target/classes/." "$target/"
  cp "$(ls "$module"/target/*.jar | grep -v -e '-sources' | head -1)" "$target/lib/app.jar"
  cp -r "$module/target/runtime-lib/." "$target/lib/"
  loader="$loader,$target/lib"
done
{
  echo "-Dbaobab.bootstrap.workspaceRoot=$root"
  if [ -n "$loader" ]; then
    echo "-Dloader.path=${loader#,}"; echo "-cp"; echo "$root/baobab-server/server.jar"; echo "org.springframework.boot.loader.launch.PropertiesLauncher"
  else
    echo "-jar"; echo "$root/baobab-server/server.jar"
  fi
  echo "--baobab.runtime.desk-path=$root/desk/browser"
} > $root/runtime/launch.args
# .baobab is the data volume, copied separately so that the server's user owns it. The list of apps belongs to the
# image, so the entrypoint copies it in at each start.
cp .baobab/installed-apps.json $root/image/ 2>/dev/null || echo '{"version": 1, "apps": []}' > $root/image/installed-apps.json
cp docker/entrypoint.sh docker/healthcheck.sh docker/container.properties $root/image/
chmod -R a+rX $root && chmod a+x $root/image/*.sh
SH

FROM eclipse-temurin:25-jre
LABEL org.opencontainers.image.source="https://github.com/DonnC/baobab" \
      org.opencontainers.image.description="Baobab server and Desk" \
      org.opencontainers.image.licenses="MIT"
WORKDIR /opt/baobab
COPY --from=build /opt/baobab ./
COPY --from=build --chown=10001:10001 /out/data ./.baobab
USER 10001:10001
VOLUME /opt/baobab/.baobab
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=5s --start-period=180s --retries=4 CMD ["/opt/baobab/image/healthcheck.sh"]
ENTRYPOINT ["/opt/baobab/image/entrypoint.sh"]
