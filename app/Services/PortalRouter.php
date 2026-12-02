<?php

namespace App\Services;

use App\Models\User;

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
    ];

    /** Realm roles that open Plant Operations. */
    public const PLANT_ROLES = [
        'appointment_officer',
        'weighbridge_operator',
        'raw_material_officer',
        'finished_goods_officer',
        'operations_supervisor',
        'operations_viewer',
    ];

    /**
     * The workspaces this person may open.
     *
     * @param  list<string>  $roles
     * @return list<array{key: string, label: string, url: string}>
     */
    public static function matches(array $roles, ?User $user): array
    {
        $modules = [];

        if ($user !== null && $user->status !== 'inactive') {
            $modules[] = ['key' => 'hr', 'label' => 'HR & Payroll', 'url' => route('dashboard')];
        }

        if (array_intersect($roles, self::FINANCE_ROLES) !== []) {
            $modules[] = ['key' => 'finance', 'label' => 'Finance & Billing', 'url' => self::financeUrl()];
        }

        if (array_intersect($roles, self::PLANT_ROLES) !== []) {
            $modules[] = ['key' => 'plant', 'label' => 'Plant Operations', 'url' => self::plantUrl()];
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

    public static function plantUrl(): string
    {
        $url = (string) config('services.plant.url', '/finance/plant');

        if (app()->environment('local') && str_starts_with($url, '/')) {
            $url = (string) config('services.plant.local_url', $url);
        }

        return $url;
    }
}
