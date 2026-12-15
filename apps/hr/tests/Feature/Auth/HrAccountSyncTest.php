<?php

use App\Models\User;
use Database\Seeders\PermissionSeeder;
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

test('a token without any HR role gives no HR session and creates no user', function () {
    signInWith(['finance_officer']);

    $this->assertGuest();
    expect(User::where('email', 'new.person@example.com')->exists())->toBeFalse();
});
