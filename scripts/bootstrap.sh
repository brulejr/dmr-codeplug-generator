#!/usr/bin/env bash
#
# Copyright (c) 2026 Jon Brule (KC1ZDJ) <brulejr@gmail.com>
#
# Permission is hereby granted, free of charge, to any person obtaining a copy
# of this software and associated documentation files (the "Software"), to deal
# in the Software without restriction, including without limitation the rights
# to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
# copies of the Software, and to permit persons to whom the Software is
# furnished to do so, subject to the following conditions:
#
# The above copyright notice and this permission notice shall be included in all
# copies or substantial portions of the Software.
#
# THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
# IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
# FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
# AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
# LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
# OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
# SOFTWARE.
#
# Provisions local settings and secrets into .env: the PostgreSQL database, its
# superuser password and the application's own role. It also points Docker Compose at
# the development compose file, so plain `docker compose` commands work from the
# repository root. Safe to re-run: each value is written only if it is missing.
set -euo pipefail

cd "$(dirname "$0")/.."

touch .env
chmod 600 .env

# Appends KEY=value to .env unless KEY is already set there.
ensure_env() {
  local key="$1" value="$2"
  if grep -q "^${key}=" .env; then
    echo "  $key already set, left alone"
  else
    echo "${key}=${value}" >> .env
    echo "  $key written"
  fi
}

# Letters and digits only, so a password needs no quoting in a URL, in .env or in SQL.
password() {
  openssl rand -base64 24 | tr -d '/+=' | head -c 24
}

echo "Docker Compose:"
# Compose reads COMPOSE_FILE from the .env in the directory it runs in, so
# `docker compose up -d` from the repository root starts the development services.
ensure_env COMPOSE_FILE docker/dev/compose.dev.yaml

echo "PostgreSQL:"
# The role and its schema are created from these on the container's first start with an
# empty volume; see docker/postgres/initdb. Changing them later needs ALTER ROLE too.
# Change POSTGRES_PORT if another PostgreSQL already listens on 5432.
ensure_env POSTGRES_PORT 5432
ensure_env POSTGRES_DB dmr_codeplug_generator
ensure_env POSTGRES_ADMIN_PASSWORD "$(password)"
ensure_env POSTGRES_APP_USERNAME dmr_codeplug_generator
ensure_env POSTGRES_APP_PASSWORD "$(password)"

echo "Local login (profile local-login: bootRun, docker/local):"
# Passwords of the two form-login users, operator and admin.
ensure_env LOCAL_OPERATOR_PASSWORD "$(password)"
ensure_env LOCAL_ADMIN_PASSWORD "$(password)"

echo "Bruno:"
# The collection reads the operator's password from its own .env (gitignored there).
bruno_env=bruno/dmr-codeplug-generator/.env
if [ -f "$bruno_env" ] && grep -q "^LOCAL_OPERATOR_PASSWORD=" "$bruno_env"; then
  echo "  $bruno_env already set, left alone"
else
  grep "^LOCAL_OPERATOR_PASSWORD=" .env >> "$bruno_env"
  chmod 600 "$bruno_env"
  echo "  $bruno_env written"
fi

echo
echo "Settings are in .env, which is gitignored. Keep it out of version control."
