#!/usr/bin/env bash
# Fresh, isolated Compose stack only; never target a running installation.
set -euo pipefail
command -v docker >/dev/null || { echo "Docker Compose v2 required" >&2; exit 1; }
docker compose version >/dev/null
cd "$(dirname "$0")/../../.."
export E2E_RUN_ID="cfe2e-$(python -c 'import uuid; print(uuid.uuid4().hex[:12])')"
export MYSQL_VOLUME_NAME="$E2E_RUN_ID-mysql" ARTIFACT_VOLUME_NAME="$E2E_RUN_ID-artifacts"
export APP_BIND_HOST=127.0.0.1 DB_USERNAME=root GF_ADMIN_USERNAME=admin
unset GF_CREDENTIAL_KEY_PREVIOUS
# Fresh per-run keys preserve encryption and signed-download checks without production secrets.
export GF_CREDENTIAL_KEY="$(python -c 'import secrets; print(secrets.token_hex(32))')"
export GF_EXPORT_SECRET="$(python -c 'import secrets; print(secrets.token_hex(32))')"
export GF_PRODUCTION=false GF_COOKIE_SECURE=false GF_PUBLIC_SCHEME=http
export DB_PASSWORD="$(python -c 'import secrets; print(secrets.token_hex(18))')"
export GF_ADMIN_PASSWORD="$(python -c 'import secrets; print(secrets.token_hex(18))')"
export APP_PORT="$(python -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1])')"
export MYSQL_PORT="$(python -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1])')"
export E2E_BASE="http://127.0.0.1:$APP_PORT"
export E2E_PASSWORD="$GF_ADMIN_PASSWORD"
# Ignore repository-local .env files and never use production data.
compose=(docker compose --env-file /dev/null -p "$E2E_RUN_ID" -f docker-compose.yml -f crawler-flow-frontend/tests/e2e/compose.override.yml)
cleanup() {
  rc=$?
  if [ "$rc" -ne 0 ]; then
    "${compose[@]}" ps || true
    "${compose[@]}" logs --tail=100 || true
  fi
  "${compose[@]}" down -v --remove-orphans || rc=1
  docker image rm "$E2E_RUN_ID-app:test" "$E2E_RUN_ID-frontend:test" >/dev/null 2>&1 || true
  exit "$rc"
}
trap cleanup EXIT
"${compose[@]}" up -d --build --wait --wait-timeout 420
python crawler-flow-frontend/tests/e2e/test_live.py
