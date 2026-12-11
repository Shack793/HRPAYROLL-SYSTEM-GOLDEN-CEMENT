<?php

use App\Models\User;
use Spatie\Permission\Models\Permission;
use Spatie\Permission\Models\Role;

function ssoOn(): void
{
    config([
        'services.keycloak.client_id' => 'hr-web',
        'services.keycloak.base_url' => 'https://auth.example.com',
        'services.keycloak.realms' => 'pms',
    ]);
}

test('other modules the person may open are shared with the front end', function () {
    ssoOn();
    $user = User::factory()->create();

    $this->actingAs($user)->withSession(['keycloak.roles' => ['hr_officer', 'cashier', 'weighbridge_operator']])
        ->get(route('profile'))
        ->assertInertia(fn ($page) => $page
            ->has('modules', 2)
            ->where('modules.0.label', 'Finance & Billing')
            ->where('modules.0.url', '/finance')
            ->where('modules.1.label', 'Plant Operations')
            ->where('modules.1.url', '/operations')
            ->where('sso.enabled', true)
            ->where('sso.accountUrl', 'https://auth.example.com/realms/pms/account'));
});

test('a warehouse officer is offered Plant Operations', function () {
    ssoOn();

    $this->actingAs(User::factory()->create())->withSession(['keycloak.roles' => ['warehouse_officer']])
        ->get(route('profile'))
        ->assertInertia(fn ($page) => $page
            ->has('modules', 1)
            ->where('modules.0.label', 'Plant Operations')
            ->where('modules.0.url', '/operations'));
});

test('an HR officer who is also a warehouse officer keeps HR at home and can open Plant', function () {
    ssoOn();
    $user = User::factory()->create();

    $this->actingAs($user)->withSession(['keycloak.roles' => ['hr_officer', 'warehouse_officer']])
        ->get(route('home'))->assertRedirect(route('dashboard', absolute: false));

    $this->actingAs($user)->withSession(['keycloak.roles' => ['hr_officer', 'warehouse_officer']])
        ->get(route('profile'))
        ->assertInertia(fn ($page) => $page
            ->has('modules', 1)
            ->where('modules.0.key', 'plant')
            ->where('modules.0.label', 'Plant Operations'));
});

test('an HR-only person has no other modules', function () {
    ssoOn();

    $this->actingAs(User::factory()->create())->withSession(['keycloak.roles' => ['employee']])
        ->get(route('profile'))
        ->assertInertia(fn ($page) => $page->has('modules', 0));
});

test('with the shared sign-in the users page moves to Manage Staff', function () {
    ssoOn();
    $permission = Permission::create(['name' => 'manage-users', 'guard_name' => 'web']);
    $role = Role::create(['name' => 'company', 'guard_name' => 'web']);
    $role->givePermissionTo($permission);
    $user = User::factory()->create(['type' => 'company']);
    $user->assignRole($role);

    $this->actingAs($user)->get('/hr/users')->assertRedirect('/finance/staff');
});

test('the password page points to the account console and a local password is not changed', function () {
    ssoOn();
    $user = User::factory()->create();
    $hash = $user->password;

    $this->actingAs($user)->withHeaders(['X-Inertia' => 'true'])
        ->put(route('password.update'), ['current_password' => 'password', 'password' => 'new-pass-123!', 'password_confirmation' => 'new-pass-123!'])
        ->assertStatus(409)
        ->assertHeader('X-Inertia-Location', 'https://auth.example.com/realms/pms/account');

    expect($user->fresh()->password)->toBe($hash);
});
