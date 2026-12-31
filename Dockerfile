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
# Tests belong to the project's checks, not to packaging; the build skips them. The layout is the server, Desk, the
# apps and their libraries beyond the framework's own, and runtime/launch.args, which starts them.
$baobab build --layout /opt/baobab
root=/opt/baobab
mkdir -p $root/image
# The list of apps belongs to the image, so the entrypoint copies it into the data volume at each start. .baobab is
# the data volume itself and is made in the final stage, owned by the server's user, so the layout's copy goes.
cp $root/.baobab/installed-apps.json $root/image/ 2>/dev/null || cp .baobab/installed-apps.json $root/image/ 2>/dev/null \
  || echo '{"version": 1, "apps": []}' > $root/image/installed-apps.json
rm -rf $root/.baobab
cp docker/entrypoint.sh docker/healthcheck.sh $root/image/
chmod -R a+rX $root && chmod a+x $root/image/*.sh
SH

FROM eclipse-temurin:25-jre
LABEL org.opencontainers.image.source="https://github.com/DonnC/baobab" \
      org.opencontainers.image.description="Baobab server and Desk" \
      org.opencontainers.image.licenses="MIT"
WORKDIR /opt/baobab
COPY --from=build /opt/baobab ./
# The data folder belongs to the server's user, so a new volume mounted here starts writable.
RUN install -d -o 10001 -g 10001 -m 0750 /opt/baobab/.baobab
USER 10001:10001
VOLUME /opt/baobab/.baobab
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=5s --start-period=180s --retries=4 CMD ["/opt/baobab/image/healthcheck.sh"]
ENTRYPOINT ["/opt/baobab/image/entrypoint.sh"]
