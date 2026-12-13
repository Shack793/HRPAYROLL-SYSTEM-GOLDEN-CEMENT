<?php

namespace App\Http\Controllers;

use App\Http\Middleware\RequireSharedSignIn;
use App\Services\PortalRouter;
use Illuminate\Http\RedirectResponse;
use Illuminate\Http\Request;

class HomeController extends Controller
{
    /**
     * Straight to the person's work: no module chooser.
     */
    public function __invoke(Request $request): RedirectResponse
    {
        // Roles kept from an earlier sign-in are trusted only together with the HR session they came with. Without
        // one they may belong to someone who has since signed in as another person on this browser (through Finance,
        // say), and routing on them would bounce the browser between the apps. A fresh sign-in reads the current
        // person's roles, and passes straight through when a Keycloak session is already open.
        if ($request->user() === null && RequireSharedSignIn::enabled()) {
            $request->session()->forget('keycloak.roles');

            return redirect()->route('portal.login');
        }

        return PortalRouter::redirectFor($request);
    }
}
