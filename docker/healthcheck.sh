#!/bin/bash
# Ready means the server answers and reaches its database.
exec 3<>"/dev/tcp/127.0.0.1/${SERVER_PORT:-8080}" || exit 1
printf 'GET %s/actuator/health/readiness HTTP/1.0\r\nHost: localhost\r\n\r\n' "${SERVER_SERVLET_CONTEXT_PATH:-}" >&3
grep -q '"status":"UP"' <&3
