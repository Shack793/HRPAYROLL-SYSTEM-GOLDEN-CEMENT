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
