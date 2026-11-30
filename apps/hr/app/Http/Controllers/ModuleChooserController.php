<?php

namespace App\Http\Controllers;

use App\Services\PortalRouter;
use Illuminate\Http\Request;
use Inertia\Inertia;
use Inertia\Response;

class ModuleChooserController extends Controller
{
    public function index(Request $request): Response
    {
        $roles = (array) $request->session()->get('keycloak.roles', []);
        $modules = PortalRouter::matches($roles, $request->user());

        return Inertia::render('modules/index', [
            'hrAuthenticated' => $request->user() !== null,
            'hrUserName' => $request->user()?->name,
            'financeUrl' => PortalRouter::financeUrl(),
            'plantUrl' => PortalRouter::plantUrl(),
            'available' => array_column($modules, 'key'),
            'rolesKnown' => $request->session()->has('keycloak.roles'),
        ]);
    }
}
