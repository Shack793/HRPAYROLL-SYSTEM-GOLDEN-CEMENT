<?php

use App\Models\User;
use Laravel\Socialite\Contracts\Provider;
use Laravel\Socialite\Facades\Socialite;
use Laravel\Socialite\Two\User as SocialiteUser;

function mockKeycloakIdentity(string $subject): void
{
    $identity = Mockery::mock(SocialiteUser::class);
    $identity->shouldReceive('getId')->once()->andReturn($subject);

    $provider = Mockery::mock(Provider::class);
    $provider->shouldReceive('enablePKCE')->once()->andReturnSelf();
    $provider->shouldReceive('user')->once()->andReturn($identity);

    Socialite::shouldReceive('driver')->with('keycloak')->andReturn($provider);
}

test('a linked active HR user can sign in with Keycloak', function () {
    $user = User::factory()->create();
    $user->keycloak_subject = 'keycloak-user-123';
    $user->save();
    mockKeycloakIdentity('keycloak-user-123');

    $this->get('/hr/sso/keycloak/callback')
        ->assertRedirect(route('dashboard', absolute: false));

    $this->assertAuthenticatedAs($user);
});

test('an unlinked Keycloak account cannot sign in to HR', function () {
    mockKeycloakIdentity('unlinked-keycloak-user');

    $this->get('/hr/sso/keycloak/callback')
        ->assertRedirect(route('login', absolute: false))
        ->assertSessionHasErrors('email');

    $this->assertGuest();
});

test('an inactive linked HR user cannot sign in with Keycloak', function () {
    $user = User::factory()->create(['status' => 'inactive']);
    $user->keycloak_subject = 'inactive-keycloak-user';
    $user->save();
    mockKeycloakIdentity('inactive-keycloak-user');

    $this->get('/hr/sso/keycloak/callback')
        ->assertRedirect(route('login', absolute: false))
        ->assertSessionHasErrors('email');

    $this->assertGuest();
});
