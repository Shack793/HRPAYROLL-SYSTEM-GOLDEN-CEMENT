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
     * Send a signed-in person to their only workspace, or to the chooser when there are several.
     */
    public function route(Request $request): RedirectResponse
    {
        $roles = (array) $request->session()->get('keycloak.roles', []);
        $matches = PortalRouter::matches($roles, $request->user());

        if (count($matches) === 1) {
            return redirect()->away($matches[0]['url']);
        }

        return redirect()->route('home');
    }
}
