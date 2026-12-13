<?php

namespace Database\Seeders;

use App\Models\Permission;
use App\Models\Role;
use App\Models\User;
use Illuminate\Database\Seeder;

class HrAccessControlSeeder extends Seeder
{
    public function run(): void
    {
        $permissions = [
            ['name' => 'manage-own-tickets', 'module' => 'tickets', 'label' => 'Manage Own Tickets', 'description' => 'Can view own submitted tickets'],
            ['name' => 'create-tickets', 'module' => 'tickets', 'label' => 'Create Tickets', 'description' => 'Can log complaints as tickets'],
            ['name' => 'manage-visitors', 'module' => 'visitors', 'label' => 'Manage Visitors', 'description' => 'Can manage visitor logs'],
            ['name' => 'manage-any-visitors', 'module' => 'visitors', 'label' => 'Manage All Visitors', 'description' => 'Can manage all visitor logs in the company'],
            ['name' => 'manage-own-visitors', 'module' => 'visitors', 'label' => 'Manage Own Visitors', 'description' => 'Can view visitor logs they are hosting'],
            ['name' => 'view-visitors', 'module' => 'visitors', 'label' => 'View Visitors', 'description' => 'Can view visitor logs'],
            ['name' => 'create-visitors', 'module' => 'visitors', 'label' => 'Create Visitors', 'description' => 'Can log visitors'],
            ['name' => 'edit-visitors', 'module' => 'visitors', 'label' => 'Edit Visitors', 'description' => 'Can edit visitor logs'],
            ['name' => 'delete-visitors', 'module' => 'visitors', 'label' => 'Delete Visitors', 'description' => 'Can delete visitor logs'],
            ['name' => 'checkout-visitors', 'module' => 'visitors', 'label' => 'Check Out Visitors', 'description' => 'Can check out visitors and record visit duration'],
            ['name' => 'manage-hr-types', 'module' => 'hr_types', 'label' => 'Manage HR Types', 'description' => 'Can manage configurable HR types'],
            ['name' => 'manage-any-hr-types', 'module' => 'hr_types', 'label' => 'Manage All HR Types', 'description' => 'Can manage all HR types in the company'],
            ['name' => 'manage-own-hr-types', 'module' => 'hr_types', 'label' => 'Manage Own HR Types', 'description' => 'Can manage HR types created by own'],
            ['name' => 'view-hr-types', 'module' => 'hr_types', 'label' => 'View HR Types', 'description' => 'Can view HR types'],
            ['name' => 'create-hr-types', 'module' => 'hr_types', 'label' => 'Create HR Types', 'description' => 'Can create HR types'],
            ['name' => 'edit-hr-types', 'module' => 'hr_types', 'label' => 'Edit HR Types', 'description' => 'Can edit HR types'],
            ['name' => 'delete-hr-types', 'module' => 'hr_types', 'label' => 'Delete HR Types', 'description' => 'Can delete HR types'],
            ['name' => 'reverse-payroll-runs', 'module' => 'payroll_runs', 'label' => 'Reverse Payroll Runs', 'description' => 'Can reverse completed payroll runs and reset them to draft'],
        ];

        foreach ($permissions as $permission) {
            Permission::updateOrCreate(
                ['name' => $permission['name'], 'guard_name' => 'web'],
                [
                    'module' => $permission['module'],
                    'label' => $permission['label'],
                    'description' => $permission['description'],
                ]
            );
        }

        $ticketPermissions = Permission::whereIn('name', [
            'manage-own-tickets', 'create-tickets',
        ])->get();

        $ownVisitorPermissions = Permission::whereIn('name', [
            'manage-own-visitors',
        ])->get();

        $allVisitorPermissions = Permission::whereIn('name', [
            'manage-visitors', 'manage-any-visitors', 'manage-own-visitors', 'view-visitors',
            'create-visitors', 'edit-visitors', 'delete-visitors', 'checkout-visitors',
        ])->get();

        $hrTypePermissions = Permission::whereIn('name', [
            'manage-hr-types', 'manage-any-hr-types', 'manage-own-hr-types', 'view-hr-types',
            'create-hr-types', 'edit-hr-types', 'delete-hr-types',
        ])->get();

        $reversePayrollPermission = Permission::where('name', 'reverse-payroll-runs')->get();

        $companyRole = Role::where('name', 'company')->where('guard_name', 'web')->first();
        if ($companyRole) {
            $companyRole->givePermissionTo($allVisitorPermissions);
            $companyRole->givePermissionTo($hrTypePermissions);
            $companyRole->givePermissionTo($reversePayrollPermission);
        }

        foreach (User::where('type', 'company')->get() as $company) {
            $employeeRole = Role::where('name', 'employee')->where('guard_name', 'web')->where('created_by', $company->id)->first();
            if ($employeeRole) {
                $employeeRole->givePermissionTo($ticketPermissions);
                $employeeRole->givePermissionTo($ownVisitorPermissions);
            }

            $managerRole = Role::where('name', 'manager')->where('guard_name', 'web')->where('created_by', $company->id)->first();
            if ($managerRole) {
                $managerRole->givePermissionTo($ticketPermissions);
                $managerRole->givePermissionTo($ownVisitorPermissions);
                $managerRole->givePermissionTo($hrTypePermissions);
                $managerRole->givePermissionTo($reversePayrollPermission);
            }

            $hrRole = Role::where('name', 'hr')->where('guard_name', 'web')->where('created_by', $company->id)->first();
            if ($hrRole) {
                $hrRole->givePermissionTo($ticketPermissions);
                $hrRole->givePermissionTo($allVisitorPermissions);
                $hrRole->givePermissionTo($hrTypePermissions);
                $hrRole->givePermissionTo($reversePayrollPermission);
            }

            $receptionistRole = Role::where('name', 'receptionist')->where('guard_name', 'web')->where('created_by', $company->id)->first();
            if ($receptionistRole) {
                $receptionistRole->givePermissionTo($ticketPermissions);
                $receptionistRole->givePermissionTo($allVisitorPermissions);
            }
        }
    }
}
