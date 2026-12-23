#!/bin/sh
set -e
cd /var/www/html

php artisan package:discover --ansi

# A corrupt or self-referential storage link must never crash-loop the app.
if [ -L storage/app/public ]; then
    rm -f storage/app/public
fi
mkdir -p storage/app/public
rm -f public/storage 2>/dev/null || true
php artisan storage:link || true

php artisan migrate --force

if [ "${IS_DEMO:-false}" = "true" ]; then
    php /opt/3in1/bootstrap-demo-users.php
    php artisan db:seed --class='Database\Seeders\PlatformAdminSeeder' --force
    php artisan db:seed --class='Database\Seeders\ChefSignInSeeder' --force
fi

touch storage/installed

# Ensure runtime-writable dirs are owned by the web user (root may have created
# storage/app/public and media subdirs during boot/seed).
mkdir -p storage/app/public storage/framework/cache storage/framework/sessions storage/framework/views storage/logs bootstrap/cache
chown -R www-data:www-data storage bootstrap/cache
chmod -R ug+rwX storage bootstrap/cache

exec "$@"
