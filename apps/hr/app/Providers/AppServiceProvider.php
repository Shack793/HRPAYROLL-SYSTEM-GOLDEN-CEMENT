<?php

namespace App\Providers;

use App\Database\CaseInsensitivePostgresConnection;
use App\Models\User;
use Illuminate\Database\Connection;
use App\Models\Plan;
use App\Observers\UserObserver;
use App\Observers\PlanObserver;
use App\Providers\AssetServiceProvider;
use Illuminate\Support\Facades\Event;
use Illuminate\Support\ServiceProvider;
use SocialiteProviders\Manager\SocialiteWasCalled;
use SocialiteProviders\Keycloak\Provider as KeycloakProvider;

class AppServiceProvider extends ServiceProvider
{
    /**
     * Register any application services.
     */
    public function register(): void
    {
        // PostgreSQL only: make like / not like case-insensitive, as they are on MySQL
        Connection::resolverFor('pgsql', function ($connection, $database, $prefix, $config) {
            return new CaseInsensitivePostgresConnection($connection, $database, $prefix, $config);
        });

        $this->app->singleton(\App\Services\WebhookService::class);
        
        // Register our AssetServiceProvider
        $this->app->register(AssetServiceProvider::class);
    }

    /**
     * Bootstrap any application services.
     */
    public function boot(): void
    {
        // The product is Golden Cement wherever the app name is shown, unless APP_NAME says otherwise.
        if (config('app.name') === 'Laravel') {
            config(['app.name' => 'Golden Cement']);
        }

        Event::listen(function (SocialiteWasCalled $event): void {
            $event->extendSocialite('keycloak', KeycloakProvider::class);
        });

        // Register the UserObserver
        User::observe(UserObserver::class);
        
        // Register the PlanObserver
        Plan::observe(PlanObserver::class);

        // Configure dynamic storage disks
        try {
            // \App\Services\DynamicStorageService::configureDynamicDisks();
        } catch (\Exception $e) {
            // Silently fail during migrations or when database is not ready
        }
    }
}