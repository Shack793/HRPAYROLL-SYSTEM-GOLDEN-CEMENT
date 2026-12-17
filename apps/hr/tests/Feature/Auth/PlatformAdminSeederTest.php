<?php

use App\Models\AttendanceRecord;
use App\Models\Employee;
use App\Models\Setting;
use App\Models\User;
use Database\Seeders\PermissionSeeder;
use Database\Seeders\PlatformAdminSeeder;
use Database\Seeders\RoleSeeder;
use Tests\Support\Keycloak;

function platformAdminCompany(): User
{
    app(PermissionSeeder::class)->run();
    app(RoleSeeder::class)->run();

    $company = User::factory()->create([
        'type' => 'company',
        'status' => 'active',
    ]);
    $company->companyDefaultData($company);
    $company->assignRole('company');

    return $company;
}

test('the platform admin seeder is idempotent and prepares the account for clock-in', function () {
    $company = platformAdminCompany();

    $this->seed(PlatformAdminSeeder::class);
    $this->seed(PlatformAdminSeeder::class);

    $admin = User::where('email', PlatformAdminSeeder::EMAIL)->sole();
    $employee = Employee::where('user_id', $admin->id)->sole();

    expect($admin->getRoleNames()->sort()->values()->all())->toBe(['company', 'employee'])
        ->and($admin->can('clock-in-out'))->toBeTrue()
        ->and($admin->created_by)->toBe($company->id)
        ->and($employee->employee_status)->toBe('active')
        ->and($employee->shift_id)->not->toBeNull()
        ->and($employee->attendance_policy_id)->not->toBeNull();
});

test('the seeded platform administrator links through SSO and can clock in', function () {
    $company = platformAdminCompany();
    $this->seed(PlatformAdminSeeder::class);
    $admin = User::where('email', PlatformAdminSeeder::EMAIL)->sole();
    $employee = Employee::where('user_id', $admin->id)->sole();

    Keycloak::identity('platformadmin-subject', [
        'hr_admin',
        'system_admin',
        'operations_supervisor',
        'employee',
    ], [
        'email' => PlatformAdminSeeder::EMAIL,
        'email_verified' => true,
        'name' => 'Platform Administrator',
    ]);

    $this->get('/hr/sso/keycloak/callback');

    $this->assertAuthenticatedAs($admin);
    expect($admin->fresh()->keycloak_subject)->toBe('platformadmin-subject')
        ->and(Employee::where('user_id', $admin->id)->count())->toBe(1)
        ->and($admin->fresh()->getRoleNames()->sort()->values()->all())->toBe(['company', 'employee']);

    $this->get(route('hr.my-attendance'))->assertOk();

    $installedMarker = storage_path('installed');
    $createdInstalledMarker = ! file_exists($installedMarker);
    if ($createdInstalledMarker && file_put_contents($installedMarker, '') === false) {
        throw new RuntimeException('Unable to enable application settings for the attendance test.');
    }

    try {
        Setting::updateOrCreate(
            ['user_id' => $company->id, 'key' => 'working_days'],
            ['value' => json_encode(range(0, 6))]
        );

        $this->withSession([
            'attendance_face_verified' => [
                'user_id' => $admin->id,
                'action' => 'clock-in',
                'verification_id' => 0,
                'expires_at' => now()->addMinute()->timestamp,
            ],
        ])->post(route('hr.attendance.clock-in'), ['employee_id' => $admin->id])
            ->assertSessionHas('success');

        $record = AttendanceRecord::where('employee_id', $admin->id)
            ->whereDate('date', now()->toDateString())
            ->firstOrFail();

        expect($record->clock_in)->not->toBeNull()
            ->and($record->clock_out)->toBeNull()
            ->and($record->shift_id)->toBe($employee->shift_id)
            ->and($record->attendance_policy_id)->toBe($employee->attendance_policy_id);
    } finally {
        if ($createdInstalledMarker && file_exists($installedMarker)) {
            unlink($installedMarker);
        }
    }
});
