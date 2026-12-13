<?php

namespace App\Http\Middleware;

use App\Services\PortalRouter;
use Closure;
use Illuminate\Http\Request;
use Symfony\Component\HttpFoundation\Response;

/**
 * With the shared sign-in, people and roles are managed once, in the Finance app's Manage Staff page.
 */
class RedirectToSharedStaff
{
    public function handle(Request $request, Closure $next): Response
    {
        if (RequireSharedSignIn::enabled()) {
            return redirect()->away(PortalRouter::financeUrl().'/staff');
        }

        return $next($request);
    }
}
