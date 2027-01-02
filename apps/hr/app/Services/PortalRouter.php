<?php

namespace App\Services;

use App\Http\Middleware\RequireSharedSignIn;
use Illuminate\Http\RedirectResponse;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\Auth;

class PortalRouter
{
    /** Realm roles that open Finance & Billing. */
    public const FINANCE_ROLES = [
        'finance_officer',
        'cashier',
        'credit_controller',
        'finance_supervisor',
        'finance_manager',
        'auditor',
        'executive',
        'system_admin',
        'distributor',
        'sales_manager',
        'sales_officer',
        'secretary',
    ];

    /** Realm roles that open Plant Operations. */
    public const PLANT_ROLES = [
        'appointment_officer',
        'weighbridge_operator',
        'weighbridge_supervisor',
        'raw_material_officer',
        'warehouse_officer',
        'finished_goods_officer',
        'operations_supervisor',
        'operations_viewer',
        'driver',
        'hse_officer',
        'hse_manager',
        'lab_analyst',
        'quality_manager',
        'procurement_officer',
        'general_manager',
        'control_room',
    ];

    public const CORPORATE_ROLES = ['corporate_affairs_officer', 'corporate_affairs_head'];

    /** Realm roles that make a person HR department staff: HR is their main workspace. */
    public const HR_STAFF_ROLES = ['hr_admin', 'hr_officer', 'receptionist'];

    /** Every realm role that gives a session in HR & Payroll. */
    public const HR_ROLES = ['hr_admin', 'hr_officer', 'hr_manager', 'receptionist', 'employee'];

    /**
     * Where this person lands after signing in.
     *
     * HR staff go to HR; otherwise anyone with a finance, sales or plant role goes to the Finance app
     * (which opens Finance, Sales, Plant or the distributor portal as fits); otherwise managers and
     * employees go to HR. HR is only offered when the person has a usable HR session.
     *
     * @param  list<string>  $roles
     * @return array{key: string, url: string}|null
     */
    public static function destination(array $roles, bool $hasHrSession): ?array
    {
        $hr = ['key' => 'hr', 'url' => route('dashboard', absolute: false)];

        if ($hasHrSession && array_intersect($roles, self::HR_STAFF_ROLES) !== []) {
            return $hr;
        }

        if (array_intersect($roles, [...self::FINANCE_ROLES, ...self::PLANT_ROLES, ...self::CORPORATE_ROLES]) !== []) {
            return ['key' => 'finance', 'url' => self::financeUrl()];
        }

        if ($hasHrSession && array_intersect($roles, self::HR_ROLES) !== []) {
            return $hr;
        }

        return null;
    }

    /**
     * Send the person to their main workspace, or explain that none is set up for them.
     */
    public static function redirectFor(Request $request, ?string $refusal = null): RedirectResponse
    {
        $roles = (array) $request->session()->get('keycloak.roles', []);
        $user = $request->user();
        $hasHrSession = $user !== null && $user->status !== 'inactive';

        if ($refusal === null && $roles === [] && ! RequireSharedSignIn::enabled()) {
            return $user !== null ? redirect()->route('dashboard') : redirect()->route('login');
        }

        $destination = self::destination($roles, $hasHrSession);

        if ($destination !== null) {
            return redirect()->away($destination['url']);
        }

        if ($user === null && $roles === [] && $refusal === null) {
            return redirect()->route('portal.login');
        }

        Auth::guard('web')->logout();

        return redirect()->route('login')->withErrors([
            'email' => $refusal ?? __('This account is not set up for any workspace. Contact an administrator.'),
        ]);
    }

    /**
     * The other modules this person may open from the HR sidebar.
     *
     * @param  list<string>  $roles
     * @return list<array{key: string, label: string, url: string}>
     */
    public static function otherModules(array $roles): array
    {
        $modules = [];

        if (array_intersect($roles, self::FINANCE_ROLES) !== []) {
            $modules[] = ['key' => 'finance', 'label' => 'Finance & Billing', 'url' => self::financeUrl()];
        }

        if (array_intersect($roles, self::PLANT_ROLES) !== []) {
            $modules[] = ['key' => 'plant', 'label' => 'Plant Operations', 'url' => self::plantUrl()];
        }

        if (array_intersect($roles, self::CORPORATE_ROLES) !== []) {
            $modules[] = ['key' => 'corporate', 'label' => 'Corporate Affairs', 'url' => self::corporateUrl()];
        }

        return $modules;
    }

    public static function financeUrl(): string
    {
        $url = (string) config('services.finance.url', '/finance');

        if (app()->environment('local') && str_starts_with($url, '/')) {
            $url = (string) config('services.finance.local_url', $url);
        }

        return $url;
    }

    public static function corporateUrl(): string
    {
        $plant = self::plantUrl();

        return str_ends_with($plant, '/operations') ? substr($plant, 0, -strlen('/operations')).'/corporate' : '/corporate';
    }

    public static function plantUrl(): string
    {
        $url = (string) config('services.plant.url', '/operations');

        if (app()->environment('local') && str_starts_with($url, '/')) {
            $url = (string) config('services.plant.local_url', $url);
        }

        return $url;
    }
}
