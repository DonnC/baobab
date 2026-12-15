# syntax=docker/dockerfile:1
# Baobab with Desk and, optionally, apps from baobab-apps/:
#   docker build -t baobab --build-arg APPS="task" .
# docs/operate/docker.mdx explains how to run it.

FROM node:22-bookworm-slim AS node

# What this stage produces runs on any processor, so it is built once, on the builder's own.
FROM --platform=$BUILDPLATFORM eclipse-temurin:25-jdk AS build
RUN apt-get update \
 && apt-get install -y --no-install-recommends ca-certificates curl libatomic1 libstdc++6 python3 python3-venv unzip \
 && rm -rf /var/lib/apt/lists/*
COPY --from=node /usr/local/bin /usr/local/bin
COPY --from=node /usr/local/lib/node_modules /usr/local/lib/node_modules
WORKDIR /src
COPY . .
ARG APPS=""
# Tests belong to the project's checks, not to packaging.
ENV MAVEN_ARGS="-Dmaven.test.skip=true" NG_CLI_ANALYTICS=false
RUN --mount=type=cache,target=/root/.m2 --mount=type=cache,target=/root/.npm <<'SH'
set -eu
python3 -m venv /cli
/cli/bin/pip install --quiet ./baobab-cli
baobab=/cli/bin/baobab
mkdir -p /out
$baobab release server --output /out/server.zip
set --
for app in $APPS; do
  $baobab release app "$app" --output "/out/$app.zip"
  set -- "$@" --app "/out/$app.zip"
done
$baobab release setup /out/server.zip --target /opt/baobab --launch-file /out/launch.args "$@"
cd /opt/baobab
mv /out/launch.args runtime/
# .baobab is the data volume, copied separately so that the server's user owns it. The list of apps belongs to the image, so the entrypoint copies it in at each start.
mkdir image
mv .baobab/installed-apps.json .baobab/production-runtime.json image/
rm -rf .baobab
mkdir /out/data
cp /src/docker/entrypoint.sh /src/docker/healthcheck.sh /src/docker/container.properties image/
chmod -R a+rX . && chmod a+x image/*.sh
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
