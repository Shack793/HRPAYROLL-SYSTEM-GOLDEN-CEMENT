<?php

namespace App\Http\Middleware;

use Closure;
use Illuminate\Http\Request;
use Symfony\Component\HttpFoundation\Response;

/**
 * When Keycloak SSO is configured, the shared Golden Cement sign-in is the only way in:
 * HR's own login, registration and password pages hand over to it, and local passwords
 * are never checked. Without SSO configured (local development, tests) nothing changes.
 */
class RequireSharedSignIn
{
    public static function enabled(): bool
    {
        $clientId = config('services.keycloak.client_id');

        return is_string($clientId) && $clientId !== '';
    }

    /** The Keycloak account console, where the shared password and profile are managed. */
    public static function accountUrl(): ?string
    {
        $baseUrl = config('services.keycloak.base_url');

        if (! self::enabled() || ! is_string($baseUrl) || $baseUrl === '') {
            return null;
        }

        return rtrim($baseUrl, '/').'/realms/'.config('services.keycloak.realms').'/account';
    }

    public function handle(Request $request, Closure $next): Response
    {
        if (! self::enabled()) {
            return $next($request);
        }

        // The SSO callback sends a refused account back to the login page with a message. Let that page
        // show the message (it renders no form) instead of looping back into the shared sign-in.
        if ($request->isMethod('GET') && $request->routeIs('login') && $request->session()->has('errors')) {
            return $next($request);
        }

        // New distributors register on the Finance app's public sign-up page.
        if ($request->routeIs('register')) {
            return redirect()->away(\App\Services\PortalRouter::financeUrl() . '/register');
        }

        return redirect()->route('portal.login');
    }
}
