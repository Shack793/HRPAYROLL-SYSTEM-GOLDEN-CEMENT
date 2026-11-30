<?php

use App\Models\User;
use Tests\Support\Keycloak;

test('a linked active HR user can sign in with Keycloak', function () {
    $user = User::factory()->create();
    $user->keycloak_subject = 'keycloak-user-123';
    $user->save();
    Keycloak::identity('keycloak-user-123', ['employee']);

    $this->get('/hr/sso/keycloak/callback')
        ->assertRedirect(route('dashboard', absolute: false));

    $this->assertAuthenticatedAs($user);
});

test('an inactive linked HR user cannot sign in with Keycloak', function () {
    $user = User::factory()->create(['status' => 'inactive']);
    $user->keycloak_subject = 'inactive-keycloak-user';
    $user->save();
    Keycloak::identity('inactive-keycloak-user', ['employee']);

    $this->get('/hr/sso/keycloak/callback')
        ->assertRedirect(route('login', absolute: false))
        ->assertSessionHasErrors('email');

    $this->assertGuest();
});

test('an account with no HR role gets no HR session and no workspace message when nothing else applies', function () {
    $user = User::factory()->create();
    $user->keycloak_subject = 'no-roles';
    $user->save();
    Keycloak::identity('no-roles', []);

    $this->get('/hr/sso/keycloak/callback')
        ->assertRedirect(route('login', absolute: false))
        ->assertSessionHasErrors('email');

    $this->assertGuest();
});

test('a finance person without an HR role goes on to the Finance app with no HR session', function () {
    Keycloak::identity('finance-only', ['cashier'], ['email' => 'cash@example.com', 'email_verified' => true]);

    $this->get('/hr/sso/keycloak/callback')->assertRedirect('/finance');

    $this->assertGuest();
    $this->assertDatabaseMissing('users', ['email' => 'cash@example.com']);
});
