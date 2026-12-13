<?php

namespace Database\Seeders;

use App\Models\Permission;
use App\Models\Role;
use App\Models\User;
use App\Models\VisitorLog;
use Illuminate\Database\Seeder;
use Illuminate\Support\Carbon;

class VisitorModuleSeeder extends Seeder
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

        $ticketPermissions = Permission::whereIn('name', ['manage-own-tickets', 'create-tickets'])->get();
        $ownVisitorPermissions = Permission::whereIn('name', ['manage-own-visitors'])->get();
        $visitorPermissions = Permission::whereIn('name', [
            'manage-visitors', 'manage-any-visitors', 'manage-own-visitors', 'view-visitors',
            'create-visitors', 'edit-visitors', 'delete-visitors', 'checkout-visitors',
        ])->get();
        $receptionistPermissions = Permission::whereIn('name', [
            'manage-dashboard', 'manage-calendar', 'view-calendar',
            'manage-own-employees', 'view-employees',
            'manage-visitors', 'manage-any-visitors', 'manage-own-visitors', 'view-visitors',
            'create-visitors', 'edit-visitors', 'delete-visitors', 'checkout-visitors',
            'manage-own-tickets', 'create-tickets',
        ])->get();

        $companyRole = Role::where('name', 'company')->where('guard_name', 'web')->first();
        if ($companyRole) {
            $companyRole->givePermissionTo($visitorPermissions);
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
            }

            $hrRole = Role::where('name', 'hr')->where('guard_name', 'web')->where('created_by', $company->id)->first();
            if ($hrRole) {
                $hrRole->givePermissionTo($visitorPermissions);
                $hrRole->givePermissionTo($ticketPermissions);
            }

            $receptionistRole = Role::firstOrCreate(
                ['name' => 'receptionist', 'guard_name' => 'web', 'created_by' => $company->id],
                ['label' => 'Receptionist', 'description' => 'Receptionist Role', 'created_by' => $company->id]
            );
            $receptionistRole->syncPermissions($receptionistPermissions);
        }

        $employee = User::where('email', 'employee@example.com')->where('type', 'employee')->first();
        if ($employee) {
            $receptionistRole = Role::where('name', 'receptionist')
                ->where('guard_name', 'web')
                ->where('created_by', $employee->created_by)
                ->first();

            if ($receptionistRole) {
                $employee->assignRole($receptionistRole);
            }
        }

        if (VisitorLog::count() === 0 && $employee) {
            $host = User::whereIn('type', ['hr', 'manager'])
                ->where('created_by', $employee->created_by)
                ->where('status', 'active')
                ->orderBy('id')
                ->first() ?? $employee;

            $now = Carbon::now();

            VisitorLog::create([
                'host_user_id' => $host->id,
                'logged_by' => $employee->id,
                'visitor_name' => 'Kwame Mensah',
                'visitor_phone' => '+233 24 000 1001',
                'visitor_company' => 'Ashanti Supplies Ltd',
                'purpose' => 'Meeting',
                'purpose_details' => 'Discuss cement supply contract',
                'check_in_at' => $now->copy()->subHours(2),
                'check_out_at' => $now->copy()->subHour(),
                'duration_minutes' => 60,
                'status' => 'checked_out',
                'badge_number' => 'V-001',
                'vehicle_number' => 'GT 1234-23',
                'number_of_visitors' => 2,
                'notes' => 'Visited the procurement office.',
                'created_by' => $employee->id,
            ]);

            VisitorLog::create([
                'host_user_id' => $host->id,
                'logged_by' => $employee->id,
                'visitor_name' => 'Ama Serwaa',
                'visitor_phone' => '+233 20 000 2002',
                'visitor_company' => 'GreenLeaf Catering',
                'purpose' => 'Delivery',
                'purpose_details' => 'Delivered office supplies',
                'check_in_at' => $now->copy()->subMinutes(30),
                'status' => 'checked_in',
                'badge_number' => 'V-002',
                'number_of_visitors' => 1,
                'created_by' => $employee->id,
            ]);

            VisitorLog::create([
                'host_user_id' => $host->id,
                'logged_by' => $employee->id,
                'visitor_name' => 'Kofi Boateng',
                'visitor_phone' => '+233 27 000 3003',
                'purpose' => 'Interview',
                'purpose_details' => 'Sales representative interview',
                'check_in_at' => $now->copy()->subHours(4),
                'check_out_at' => $now->copy()->subHours(3),
                'duration_minutes' => 60,
                'status' => 'checked_out',
                'badge_number' => 'V-003',
                'number_of_visitors' => 1,
                'created_by' => $employee->id,
            ]);

            VisitorLog::create([
                'host_user_id' => $host->id,
                'logged_by' => $employee->id,
                'visitor_name' => 'Akosua Adjei',
                'visitor_phone' => '+233 55 000 4004',
                'visitor_company' => 'TechFix Services',
                'purpose' => 'Maintenance',
                'purpose_details' => 'Printer maintenance',
                'check_in_at' => $now->copy()->subHours(6),
                'status' => 'cancelled',
                'notes' => 'Visit cancelled by host.',
                'number_of_visitors' => 1,
                'created_by' => $employee->id,
            ]);
        }
    }
}
