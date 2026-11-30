<?php

declare(strict_types=1);

use Illuminate\Contracts\Console\Kernel;
use Illuminate\Support\Facades\Artisan;
use Illuminate\Support\Facades\DB;

require '/var/www/html/vendor/autoload.php';

$app = require '/var/www/html/bootstrap/app.php';
$app->make(Kernel::class)->bootstrap();

if (!DB::table('users')->exists()) {
    config(['app.is_demo' => false]);
    $exitCode = Artisan::call('db:seed', ['--force' => true]);
    if ($exitCode !== 0) {
        fwrite(STDERR, Artisan::output());
        throw new RuntimeException('HR demo database seeding failed');
    }

    fwrite(STDOUT, Artisan::output());
}

$company = DB::table('users')
    ->where('email', 'company@example.com')
    ->where('type', 'company')
    ->first();
if (!$company) {
    throw new RuntimeException('HR demo company was not seeded');
}

$companyRole = \App\Models\Role::where('name', 'company')
    ->where('guard_name', 'web')
    ->first();
if (!$companyRole) {
    throw new RuntimeException('HR company role was not seeded');
}

$managerRole = \App\Models\Role::firstOrCreate(
    ['name' => 'manager', 'guard_name' => 'web', 'created_by' => $company->id],
    ['label' => 'Manager', 'description' => 'Manager Role', 'created_by' => $company->id]
);
if ($managerRole->permissions()->count() === 0) {
    $managerRole->syncPermissions($companyRole->permissions);
}

$manager = \App\Models\User::firstOrCreate(
    ['email' => 'manager@example.com'],
    [
        'name' => 'Manager',
        'type' => 'manager',
        'password' => \Illuminate\Support\Facades\Hash::make(bin2hex(random_bytes(32))),
        'status' => 'active',
        'created_by' => $company->id,
    ]
);
$manager->assignRole($managerRole);

$employeeRole = \App\Models\Role::firstOrCreate(
    ['name' => 'employee', 'guard_name' => 'web', 'created_by' => $company->id],
    ['label' => 'Employee', 'description' => 'Employee Role', 'created_by' => $company->id]
);
if ($employeeRole->permissions()->count() === 0) {
    $employeeRole->syncPermissions(
        \App\Models\Permission::whereIn('name', [
            'manage-dashboard',
            'view-dashboard',
            'manage-calendar',
            'view-calendar',
            'manage-own-employees',
            'view-employees',
            'manage-own-resignations',
            'view-resignations',
            'manage-own-trips',
            'view-trips',
            'manage-own-complaints',
            'view-complaints',
        ])->get()
    );
}

$employee = \App\Models\User::firstOrCreate(
    ['email' => 'employee@example.com'],
    [
        'name' => 'Employee',
        'type' => 'employee',
        'password' => \Illuminate\Support\Facades\Hash::make(bin2hex(random_bytes(32))),
        'status' => 'active',
        'created_by' => $company->id,
    ]
);

$employee->assignRole($employeeRole);

$identities = [
    'manager@example.com' => getenv('KEYCLOAK_MANAGER_SUBJECT'),
    'employee@example.com' => getenv('KEYCLOAK_EMPLOYEE_SUBJECT'),
];

foreach ($identities as $email => $subject) {
    if (!is_string($subject) || $subject === '') {
        throw new RuntimeException("Missing Keycloak subject for {$email}");
    }

    $user = DB::table('users')->where('email', $email)->first();
    if (!$user) {
        throw new RuntimeException("HR demo user {$email} was not seeded");
    }

    if ($user->keycloak_subject !== null && $user->keycloak_subject !== $subject) {
        throw new RuntimeException("HR demo user {$email} is linked to a different Keycloak subject");
    }

    if ($user->keycloak_subject === null) {
        $updated = DB::table('users')
            ->where('id', $user->id)
            ->whereNull('keycloak_subject')
            ->update(['keycloak_subject' => $subject]);

        if ($updated !== 1) {
            throw new RuntimeException("Could not link HR demo user {$email}");
        }
    }
}
