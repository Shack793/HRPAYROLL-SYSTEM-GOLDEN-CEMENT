<?php

use App\Http\Middleware\CheckInstallation;
use App\Models\User;

beforeEach(fn () => $this->withoutMiddleware(CheckInstallation::class));

test('the chooser lists only the workspaces the person may open, with their roles', function () {
    $user = User::factory()->create();

    $this->actingAs($user)
        ->withSession(['keycloak.roles' => ['finance_officer', 'cashier']])
        ->get(route('home'))
        ->assertOk()
        ->assertInertia(fn ($page) => $page
            ->component('modules/index')
            ->where('hrUserName', $user->name)
            ->has('modules', 2)
            ->where('modules.0.key', 'hr')
            ->where('modules.1.key', 'finance')
            ->where('modules.1.roles', ['Finance Officer', 'Cashier']));
});

test('the chooser offers sign-in to a visitor without a session', function () {
    $this->get(route('home'))
        ->assertOk()
        ->assertInertia(fn ($page) => $page
            ->component('modules/index')
            ->where('hrAuthenticated', false)
            ->has('modules', 0));
});
