#!/bin/sh
set -e
cd /var/www/html

php artisan package:discover --ansi
php artisan storage:link
php artisan migrate --force

if [ "${IS_DEMO:-false}" = "true" ]; then
    php /opt/3in1/bootstrap-demo-users.php
fi

touch storage/installed

exec "$@"
