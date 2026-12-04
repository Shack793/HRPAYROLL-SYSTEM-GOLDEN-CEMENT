<?php

namespace App\Http\Controllers\Auth;

use App\Http\Controllers\Controller;
use App\Services\PortalRouter;
use Illuminate\Http\RedirectResponse;
use Illuminate\Http\Request;

class PortalAuthController extends Controller
{
    /**
     * Start the shared sign-in and come back through the HR callback, then route by role.
     */
    public function login(Request $request): RedirectResponse
    {
        if ($request->user() !== null) {
            return redirect()->route('portal.route');
        }

        $request->session()->put('sso.intent', 'portal');

        return redirect()->route('sso.keycloak.redirect', ['portal' => 1]);
    }

    /**
     * Send a signed-in person to their main workspace.
     */
    public function route(Request $request): RedirectResponse
    {
        return PortalRouter::redirectFor($request);
    }
}
