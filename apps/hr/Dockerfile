# Golden Cement HR & Payroll (Laravel + Inertia). Build context: apps/hr.
# It runs on PostgreSQL (schema hr in the shared database); MySQL still works.
FROM node:22-alpine AS assets
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .
RUN npm run build

FROM composer:2 AS composer-bin

FROM php:8.3-apache AS php-base
RUN apt-get update && apt-get install -y --no-install-recommends \
        libfreetype6-dev libjpeg62-turbo-dev libpng-dev libzip-dev libicu-dev libonig-dev libsqlite3-dev libpq-dev unzip \
    && docker-php-ext-configure gd --with-freetype --with-jpeg \
    && docker-php-ext-install -j"$(nproc)" pdo_pgsql pdo_mysql pdo_sqlite bcmath gd intl zip exif opcache \
    && a2enmod rewrite headers \
    && printf 'ServerTokens Prod\nServerSignature Off\n' > /etc/apache2/conf-available/zz-hide-version.conf \
    && a2enconf zz-hide-version \
    && printf 'expose_php = Off\n' > /usr/local/etc/php/conf.d/zz-hide-version.ini \
    && rm -rf /var/lib/apt/lists/*

FROM php-base AS vendor
COPY --from=composer-bin /usr/bin/composer /usr/bin/composer
WORKDIR /app
COPY composer.json composer.lock ./
RUN composer install --no-dev --no-interaction --prefer-dist --no-scripts --no-autoloader
COPY . .
RUN composer dump-autoload --optimize --no-dev --no-scripts

FROM php-base
WORKDIR /var/www/html
COPY --from=vendor /app/vendor ./vendor
COPY --from=assets /app/public/build ./public/build
COPY . .
RUN cp docker/apache-vhost.conf /etc/apache2/sites-available/000-default.conf \
    && mkdir -p storage/framework/cache/data storage/framework/sessions storage/framework/views storage/logs bootstrap/cache \
    && find /var/www/html -path /var/www/html/storage -prune -o -type d -exec chmod 755 {} + \
    && find /var/www/html -path /var/www/html/storage -prune -o -type f -exec chmod 644 {} + \
    && chown -R www-data:www-data storage bootstrap/cache \
    && chmod -R ug+rwX storage bootstrap/cache
COPY docker/entrypoint.sh /usr/local/bin/hr-entrypoint.sh
RUN chmod +x /usr/local/bin/hr-entrypoint.sh

EXPOSE 80
ENTRYPOINT ["/usr/local/bin/hr-entrypoint.sh"]
CMD ["apache2-foreground"]
