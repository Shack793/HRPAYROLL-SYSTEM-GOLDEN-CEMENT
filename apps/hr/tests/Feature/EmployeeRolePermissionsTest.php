<?php

use App\Models\User;
use Database\Seeders\DefaultCompanyUserSeeder;
use Database\Seeders\PermissionSeeder;
use Spatie\Permission\Models\Role;

test('employee roles exclude HR administration menus but retain self-service permissions', function () {
    app(PermissionSeeder::class)->run();
    $company = User::factory()->create(['type' => 'company']);

    $assertEmployeePermissions = function () use ($company): void {
        $role = Role::query()
            ->where('name', 'employee')
            ->where('created_by', $company->id)
            ->firstOrFail();
        $permissions = $role->permissions()->pluck('name')->all();

        expect(array_intersect($permissions, [
            'manage-employee-salaries',
            'manage-any-employee-salaries',
            'manage-own-employee-salaries',
            'view-employee-salaries',
            'manage-hr-documents',
            'manage-own-hr-documents',
            'manage-employee-contracts',
            'manage-own-employee-contracts',
            'manage-career-page',
            'manage-resignations',
            'edit-resignations',
            'delete-resignations',
        ]))->toBe([])
            ->and(array_intersect([
                'view-resignations',
                'manage-own-resignations',
                'create-resignations',
            ], $permissions))->toBe([
                'view-resignations',
                'manage-own-resignations',
                'create-resignations',
            ])
            ->and(array_intersect([
                'manage-own-attendance-records',
                'manage-own-leave-applications',
                'manage-own-payslips',
            ], $permissions))->toBe([
                'manage-own-attendance-records',
                'manage-own-leave-applications',
                'manage-own-payslips',
            ]);
    };

    $company->companyDefaultData($company);
    $assertEmployeePermissions();

    (new DefaultCompanyUserSeeder)->run();
    $assertEmployeePermissions();
});
