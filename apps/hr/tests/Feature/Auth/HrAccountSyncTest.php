<?php

use App\Models\AttendancePolicy;
use App\Models\Employee;
use App\Models\Shift;
use App\Models\User;
use Database\Seeders\PermissionSeeder;
use Database\Seeders\RoleSeeder;
use Spatie\Permission\Models\Role;
use Tests\Support\Keycloak;

beforeEach(function () {
    $this->company = User::factory()->create(['type' => 'company']);
});

function signInWith(array $roles, array $claims = [], string $subject = 'kc-subject-1'): void
{
    Keycloak::identity($subject, $roles, $claims + ['email' => 'new.person@example.com', 'email_verified' => true, 'name' => 'New Person']);
    test()->get('/hr/sso/keycloak/callback');
}

test('an HR role creates the HR user, linked to the subject and owned by the company', function () {
    signInWith(['hr_officer']);

    $user = User::where('keycloak_subject', 'kc-subject-1')->firstOrFail();

    expect($user->email)->toBe('new.person@example.com')
        ->and($user->name)->toBe('New Person')
        ->and($user->type)->toBe('hr')
        ->and($user->created_by)->toBe($this->company->id)
        ->and($user->status)->toBe('active')
        ->and($user->email_verified_at)->not->toBeNull()
        ->and($user->getRoleNames()->all())->toBe(['hr']);
    $this->assertAuthenticatedAs($user);
});

test('a receptionist role creates the front-desk user with visitor permissions', function () {
    app(PermissionSeeder::class)->run();

    signInWith(['receptionist'], ['email' => 'front.desk@example.com']);

    $user = User::where('keycloak_subject', 'kc-subject-1')->firstOrFail();

    expect($user->type)->toBe('receptionist')
        ->and($user->getRoleNames()->all())->toBe(['receptionist'])
        ->and($user->can('manage-visitors'))->toBeTrue()
        ->and($user->can('manage-own-visitors'))->toBeTrue();
});

test('an existing company user with the same verified email is linked, not duplicated', function () {
    $existing = User::factory()->create(['email' => 'new.person@example.com', 'created_by' => $this->company->id]);

    signInWith(['employee']);

    expect(User::where('email', 'new.person@example.com')->count())->toBe(1)
        ->and($existing->fresh()->keycloak_subject)->toBe('kc-subject-1');
    $this->assertAuthenticatedAs($existing);
});

test('an unverified email is never matched to an existing user', function () {
    $existing = User::factory()->create(['email' => 'new.person@example.com', 'created_by' => $this->company->id]);

    signInWith(['employee'], ['email_verified' => false]);

    expect($existing->fresh()->keycloak_subject)->toBeNull();
    $this->assertGuest();
});

test("another company's user with the same email is never linked", function () {
    $other = User::factory()->create(['type' => 'company']);
    $theirs = User::factory()->create(['email' => 'new.person@example.com', 'created_by' => $other->id]);

    signInWith(['employee']);

    expect($theirs->fresh()->keycloak_subject)->toBeNull();
    $this->assertGuest();
});

test('a user already linked to another subject is not taken over', function () {
    $existing = User::factory()->create(['email' => 'new.person@example.com', 'created_by' => $this->company->id]);
    $existing->keycloak_subject = 'someone-else';
    $existing->save();

    signInWith(['employee']);

    expect($existing->fresh()->keycloak_subject)->toBe('someone-else');
    $this->assertGuest();
});

test('roles are synced on every login: mapped roles added and removed, others left alone', function () {
    signInWith(['hr_admin', 'employee']);
    $user = User::where('keycloak_subject', 'kc-subject-1')->firstOrFail();
    expect($user->getRoleNames()->sort()->values()->all())->toBe(['company', 'employee']);

    $custom = Role::create(['name' => 'auditor-custom', 'guard_name' => 'web', 'created_by' => $this->company->id]);
    $user->assignRole($custom);

    auth()->logout();
    signInWith(['hr_manager', 'employee']);

    expect($user->fresh()->getRoleNames()->sort()->values()->all())->toBe(['auditor-custom', 'employee', 'manager']);
});

test('an HR administrator created from the token works inside the company', function () {
    signInWith(['hr_admin']);
    $user = User::where('keycloak_subject', 'kc-subject-1')->firstOrFail();

    // creatorId() scopes HR's lists (employees, payroll, settings): it must be the company's, not the login's own.
    expect($user->type)->toBe('company')
        ->and(getCompanyId($user->id))->toBe($this->company->id)
        ->and($user->creatorId())->toBe($this->company->id)
        ->and(getCompanyAndUsersId())->toContain($this->company->id);
});

test('the company itself stays the top of its own data', function () {
    expect($this->company->creatorId())->toBe($this->company->id)
        ->and(getCompanyId($this->company->id))->toBe($this->company->id);
});

test('a shared sign-in that may clock in gets an employee profile', function () {
    app(PermissionSeeder::class)->run();
    app(RoleSeeder::class)->run();

    signInWith(['hr_admin']);

    $user = User::where('keycloak_subject', 'kc-subject-1')->firstOrFail();
    $employee = Employee::where('user_id', $user->id)->first();

    expect($employee)->not->toBeNull()
        ->and($employee->employee_id)->toStartWith('EMP')
        ->and($employee->employee_status)->toBe('active')
        ->and($employee->created_by)->toBe($this->company->id);
});

test('a shared sign-in that may clock in gets the active default shift and attendance policy', function () {
    app(PermissionSeeder::class)->run();
    app(RoleSeeder::class)->run();

    $shift = Shift::create([
        'name' => 'Morning Shift',
        'start_time' => '08:00:00',
        'end_time' => '17:00:00',
        'status' => 'active',
        'created_by' => $this->company->id,
    ]);
    $policy = AttendancePolicy::create([
        'name' => 'Standard Attendance Policy',
        'status' => 'active',
        'created_by' => $this->company->id,
    ]);

    signInWith(['hr_admin', 'employee']);

    $user = User::where('keycloak_subject', 'kc-subject-1')->firstOrFail();
    $employee = Employee::where('user_id', $user->id)->firstOrFail();

    expect($employee->shift_id)->toBe($shift->id)
        ->and($employee->attendance_policy_id)->toBe($policy->id);
});

test('an existing employee profile gets missing default attendance on a later sign-in', function () {
    app(PermissionSeeder::class)->run();
    app(RoleSeeder::class)->run();

    signInWith(['employee']);
    $user = User::where('keycloak_subject', 'kc-subject-1')->firstOrFail();
    $employee = Employee::where('user_id', $user->id)->firstOrFail();
    expect($employee->shift_id)->toBeNull()
        ->and($employee->attendance_policy_id)->toBeNull();

    $shift = Shift::create([
        'name' => 'Morning Shift',
        'start_time' => '08:00:00',
        'end_time' => '17:00:00',
        'status' => 'active',
        'created_by' => $this->company->id,
    ]);
    $policy = AttendancePolicy::create([
        'name' => 'Standard Attendance Policy',
        'status' => 'active',
        'created_by' => $this->company->id,
    ]);

    auth()->logout();
    signInWith(['employee']);

    $employee->refresh();
    expect($employee->shift_id)->toBe($shift->id)
        ->and($employee->attendance_policy_id)->toBe($policy->id);
});

test('a combined staff sign-in with the employee role gets an employee profile for face clock-in', function () {
    app(PermissionSeeder::class)->run();

    signInWith(['raw_material_officer', 'employee']);

    $user = User::where('keycloak_subject', 'kc-subject-1')->firstOrFail();

    expect($user->can('clock-in-out'))->toBeTrue()
        ->and(Employee::where('user_id', $user->id)->exists())->toBeTrue();
});

test('a linked user takes the current Keycloak name and verified email on the next sign-in', function () {
    $user = User::factory()->create([
        'name' => 'Old Name',
        'email' => 'old@example.com',
        'created_by' => $this->company->id,
    ]);
    $user->keycloak_subject = 'kc-subject-1';
    $user->save();

    signInWith(['employee'], ['name' => 'New Name', 'email' => 'new.person@example.com', 'email_verified' => true]);

    $user->refresh();
    expect($user->name)->toBe('New Name')
        ->and($user->email)->toBe('new.person@example.com');
});

test('a linked user keeps their email when Keycloak says the new one is unverified', function () {
    $user = User::factory()->create([
        'email' => 'old@example.com',
        'created_by' => $this->company->id,
    ]);
    $user->keycloak_subject = 'kc-subject-1';
    $user->save();

    signInWith(['employee'], ['name' => 'New Name', 'email' => 'new.person@example.com', 'email_verified' => false]);

    $user->refresh();
    expect($user->name)->toBe('New Name')
        ->and($user->email)->toBe('old@example.com');
});

test('a token without any HR role gives no HR session and creates no user', function () {
    signInWith(['finance_officer']);

    $this->assertGuest();
    expect(User::where('email', 'new.person@example.com')->exists())->toBeFalse();
});
