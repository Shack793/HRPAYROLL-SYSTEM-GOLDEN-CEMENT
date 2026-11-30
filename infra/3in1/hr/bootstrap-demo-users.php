<?php

declare(strict_types=1);

use Illuminate\Contracts\Console\Kernel;
use Illuminate\Support\Facades\Artisan;
use Illuminate\Support\Facades\DB;

require '/var/www/html/vendor/autoload.php';

$app = require '/var/www/html/bootstrap/app.php';
$app->make(Kernel::class)->bootstrap();

if (!DB::table('users')->exists()) {
    $exitCode = Artisan::call('db:seed', ['--force' => true]);
    if ($exitCode !== 0) {
        fwrite(STDERR, Artisan::output());
        throw new RuntimeException('HR demo database seeding failed');
    }

    fwrite(STDOUT, Artisan::output());
}

if (!DB::table('users')->where('email', 'manager@example.com')->exists()) {
    $exitCode = Artisan::call('db:seed', [
        '--class' => \Database\Seeders\DefaultCompanyUserSeeder::class,
        '--force' => true,
    ]);
    if ($exitCode !== 0) {
        fwrite(STDERR, Artisan::output());
        throw new RuntimeException('HR demo account seeding failed');
    }

    fwrite(STDOUT, Artisan::output());
}

$company = DB::table('users')->where('type', 'company')->first();
if (!$company) {
    throw new RuntimeException('HR demo company was not seeded');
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

$employeeRole = \App\Models\Role::where('name', 'employee')
    ->where('created_by', $company->id)
    ->first();
if (!$employeeRole) {
    throw new RuntimeException('HR employee role was not seeded');
}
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
