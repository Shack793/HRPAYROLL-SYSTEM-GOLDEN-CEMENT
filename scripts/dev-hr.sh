#!/usr/bin/env bash
# Runs HR & Payroll on http://localhost:8000 without Docker: PHP's built-in server on the shared local database
# (schema and login hr, from scripts/dev-postgres.sh), signing in through the local Keycloak (scripts/dev-keycloak.sh).
# The first run writes apps/hr/.env (git-ignored), installs the PHP and front-end packages, builds the front end
# and seeds the demo data; later runs only apply new migrations.
#   scripts/dev-hr.sh
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
HR="$ROOT/apps/hr"
PORT="${PGPORT_LOCAL:-55432}"
cd "$HR"

mkdir -p storage/framework/cache/data storage/framework/sessions storage/framework/views storage/logs bootstrap/cache

if [ ! -f .env ]; then
  # The hr-web client secret of the development realm (development only, like the realm itself).
  SECRET="$(node -e 'process.stdout.write(require(process.argv[1]).clients.find((c) => c.clientId === "hr-web").secret)' "$ROOT/infra/keycloak/realm-pms.json")"
  cat > .env <<EOF
APP_NAME="Golden Cement"
APP_ENV=local
APP_KEY=
APP_DEBUG=true
DEBUGBAR_ENABLED=false
APP_URL=http://localhost:8000
LOG_CHANNEL=single
DB_CONNECTION=pgsql
DB_HOST=127.0.0.1
DB_PORT=$PORT
DB_DATABASE=finance
DB_SCHEMA=hr
DB_USERNAME=hr
DB_PASSWORD=hr
SESSION_DRIVER=file
CACHE_STORE=file
QUEUE_CONNECTION=sync
FILESYSTEM_DISK=public
MAIL_MAILER=smtp
MAIL_HOST=127.0.0.1
MAIL_PORT=1025
MAIL_FROM_ADDRESS=hr@goldencement.local
MAIL_FROM_NAME="Golden Cement HR"
KEYCLOAK_BASE_URL=http://localhost:8180
KEYCLOAK_REALM=pms
KEYCLOAK_CLIENT_ID=hr-web
KEYCLOAK_CLIENT_SECRET=$SECRET
KEYCLOAK_REDIRECT_URI=http://localhost:8000/hr/sso/keycloak/callback
FINANCE_APP_URL=/finance
FINANCE_LOCAL_APP_URL=http://localhost:3000/finance
PLANT_APP_URL=/finance/plant
PLANT_LOCAL_APP_URL=http://localhost:3000/finance/plant
IS_SAAS=false
IS_DEMO=true
VITE_DEV_SERVER=false
WEBAUTHN_RP_ID=localhost
EOF
  php artisan key:generate --force --no-interaction
fi

[ -f vendor/autoload.php ] || composer install --no-interaction --no-progress
[ -f public/build/manifest.json ] || { npm ci --no-audit --no-fund; npm run build; }

php artisan migrate --force --no-interaction
if [ "$(php artisan tinker --execute='echo \App\Models\User::count();' 2>/dev/null | tail -n 1)" = "0" ]; then
  php artisan db:seed --force --no-interaction
fi
php artisan storage:link >/dev/null 2>&1 || true
touch storage/installed   # the web installer is not used here: the settings come from .env and the seeders

# PHP's built-in server, started from public/ like `artisan serve` (Laravel's router looks for files there), with
# OPcache and four workers so pages, their files and background requests are served side by side instead of one
# at a time. macOS crashes forked workers unless OBJC_DISABLE_INITIALIZE_FORK_SAFETY is set. Unlike `artisan
# serve`, this passes the environment through; dev-stack.py uses that (and HR_PORT) for the tunnel's copy of HR.
cd public
export OBJC_DISABLE_INITIALIZE_FORK_SAFETY=YES PHP_CLI_SERVER_WORKERS="${PHP_CLI_SERVER_WORKERS:-4}"
exec php -d opcache.enable_cli=1 -d opcache.validate_timestamps=1 -d opcache.revalidate_freq=2 \
  -d opcache.memory_consumption=256 -d opcache.max_accelerated_files=20000 \
  -S "127.0.0.1:${HR_PORT:-8000}" ../vendor/laravel/framework/src/Illuminate/Foundation/resources/server.php
