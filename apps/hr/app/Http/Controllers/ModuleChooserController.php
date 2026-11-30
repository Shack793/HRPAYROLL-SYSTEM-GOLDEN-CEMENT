<?php

namespace App\Http\Controllers;

use App\Models\User;
use App\Services\PortalRouter;
use Illuminate\Http\Request;
use Illuminate\Support\Str;
use Inertia\Inertia;
use Inertia\Response;

class ModuleChooserController extends Controller
{
    public function index(Request $request): Response
    {
        $roles = (array) $request->session()->get('keycloak.roles', []);
        $user = $request->user();

        $modules = array_map(
            fn (array $module): array => $module + ['roles' => $this->rolesFor($module['key'], $roles, $user)],
            PortalRouter::matches($roles, $user),
        );

        return Inertia::render('modules/index', [
            'hrAuthenticated' => $user !== null,
            'hrUserName' => $user?->name,
            'signInUrl' => route('portal.login'),
            'modules' => $modules,
        ]);
    }

    /**
     * The person's roles in one module, as readable labels.
     *
     * @param  list<string>  $realmRoles
     * @return list<string>
     */
    private function rolesFor(string $module, array $realmRoles, ?User $user): array
    {
        $names = match ($module) {
            'finance' => array_values(array_intersect($realmRoles, PortalRouter::FINANCE_ROLES)),
            'plant' => array_values(array_intersect($realmRoles, PortalRouter::PLANT_ROLES)),
            default => $user !== null ? $user->getRoleNames()->all() : [],
        };

        return array_map(fn (string $name): string => Str::headline($name), $names);
    }
}
