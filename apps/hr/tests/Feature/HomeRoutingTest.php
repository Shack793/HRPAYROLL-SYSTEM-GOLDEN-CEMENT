<?php

use App\Models\User;

function enableSso(): void
{
    config(['services.keycloak.client_id' => 'hr-web']);
}

test('a visitor without a session is sent to the shared sign-in', function () {
    enableSso();

    $this->get(route('home'))->assertRedirect(route('portal.login'));
});

test('HR staff go to the HR dashboard even with finance roles', function (string $role) {
    enableSso();
    $user = User::factory()->create();

    $this->actingAs($user)->withSession(['keycloak.roles' => [$role, 'cashier']])
        ->get(route('home'))->assertRedirect(route('dashboard', absolute: false));
})->with(['hr_admin', 'hr_officer']);

test('finance, sales and plant roles go to the Finance app, also for HR managers and employees', function (array $roles) {
    enableSso();
    $user = User::factory()->create();

    $this->actingAs($user)->withSession(['keycloak.roles' => $roles])
        ->get(route('home'))->assertRedirect('/finance');
})->with([[['sales_officer']], [['operations_viewer']], [['hr_manager', 'finance_manager']], [['employee', 'cashier']]]);

test('HR managers and employees without other roles go to the HR dashboard', function (string $role) {
    enableSso();
    $user = User::factory()->create();

    $this->actingAs($user)->withSession(['keycloak.roles' => [$role]])
        ->get(route('home'))->assertRedirect(route('dashboard', absolute: false));
})->with(['hr_manager', 'employee']);

test('a finance person with no HR session goes to the Finance app, not around in circles', function () {
    enableSso();

    $this->withSession(['keycloak.roles' => ['cashier']])->get(route('home'))->assertRedirect('/finance');
});

test('a person with no usable role sees the not-set-up message instead of a loop', function () {
    enableSso();
    $user = User::factory()->create();

    $this->actingAs($user)->withSession(['keycloak.roles' => ['something_else']])
        ->get(route('home'))
        ->assertRedirect(route('login'))
        ->assertSessionHasErrors('email');

    $this->assertGuest();
});

test('portal/route follows the same rule', function () {
    enableSso();
    $user = User::factory()->create();

    $this->actingAs($user)->withSession(['keycloak.roles' => ['employee', 'cashier']])
        ->get(route('portal.route'))->assertRedirect('/finance');
});

test('the Finance and Plant URLs keep their local forms', function () {
    app()->detectEnvironment(fn () => 'local');
    config(['services.finance.local_url' => 'http://localhost:3100/finance', 'services.plant.local_url' => 'http://localhost:3100/finance/plant']);

    expect(App\Services\PortalRouter::financeUrl())->toBe('http://localhost:3100/finance')
        ->and(App\Services\PortalRouter::plantUrl())->toBe('http://localhost:3100/finance/plant');
});

test('without the shared sign-in, local behaviour stays', function () {
    $this->get(route('home'))->assertRedirect(route('login'));
    $this->actingAs(User::factory()->create())->get(route('home'))->assertRedirect(route('dashboard'));
});
