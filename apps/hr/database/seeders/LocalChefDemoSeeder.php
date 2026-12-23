<?php

namespace Database\Seeders;

use App\Models\Employee;
use App\Models\Permission;
use App\Models\Role;
use App\Models\User;
use Illuminate\Database\Seeder;
use RuntimeException;

class LocalChefDemoSeeder extends Seeder
{
    public function run(): void
    {
        if (! in_array(app()->environment(), ['local', 'testing'], true)) {
            throw new RuntimeException('The local Chef demo account can only be seeded in local or testing environments.');
        }

        $password = getenv('MEAL_CHEF_PASSWORD');
        if (! is_string($password) || strlen($password) < 8) {
            throw new RuntimeException('Set MEAL_CHEF_PASSWORD to a password of at least 8 characters before running this seeder.');
        }

        $companyQuery = User::where('type', 'company');
        $companyId = getenv('MEAL_CHEF_COMPANY_ID');
        if (is_string($companyId) && $companyId !== '') {
            $companyQuery->whereKey($companyId);
        }

        $company = $companyQuery->orderBy('id')->first();
        if (! $company) {
            throw new RuntimeException('No local company account was found for the Chef demo employee.');
        }

        $this->call(MealAccessControlSeeder::class);

        $clockInPermission = Permission::firstOrCreate(
            ['name' => 'clock-in-out', 'guard_name' => 'web'],
            [
                'module' => 'attendance_records',
                'label' => 'Clock In/Out',
                'description' => 'Can clock in and out',
            ]
        );
        $employeeRole = Role::firstOrCreate(
            ['name' => 'employee', 'guard_name' => 'web', 'created_by' => $company->id],
            ['label' => 'Employee', 'description' => 'Employee Role', 'created_by' => $company->id]
        );
        $employeeRole->givePermissionTo($clockInPermission);

        $chefRole = Role::where('name', 'chef')
            ->where('guard_name', 'web')
            ->where('created_by', $company->id)
            ->firstOrFail();

        $email = getenv('MEAL_CHEF_EMAIL') ?: 'cementchef@gcg.local';
        $name = getenv('MEAL_CHEF_NAME') ?: 'cementchef';
        $user = User::where('email', $email)->first();
        if ($user && ((int) $user->created_by !== (int) $company->id || $user->type !== 'employee')) {
            throw new RuntimeException('The Chef demo email already belongs to a different account or company.');
        }

        if (! $user) {
            $user = new User;
        }

        $user->fill([
            'name' => $name,
            'email' => $email,
            'email_verified_at' => now(),
            'password' => $password,
            'type' => 'employee',
            'status' => 'active',
            'is_enable_login' => 1,
            'created_by' => $company->id,
        ])->save();
        $user->assignRole($employeeRole);
        $user->assignRole($chefRole);

        $employee = Employee::firstOrNew(['user_id' => $user->id]);
        if ($employee->exists && (int) $employee->created_by !== (int) $company->id) {
            throw new RuntimeException('The Chef demo employee record belongs to a different company.');
        }

        if (! $employee->employee_id) {
            do {
                $employeeId = Employee::generateEmployeeId();
            } while (Employee::where('employee_id', $employeeId)->exists());

            $employee->employee_id = $employeeId;
        }

        $employee->employee_status = 'active';
        $employee->created_by = $company->id;
        $employee->save();

        if ($this->command) {
            $this->command->info("Local Chef demo account ready: {$email} (employee ID {$employee->employee_id}).");
        }
    }
}
