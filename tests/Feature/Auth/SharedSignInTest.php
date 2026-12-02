<?php

use App\Models\User;

function enableSharedSignIn(): void
{
    config(['services.keycloak.client_id' => 'hr-web']);
}

describe('when Keycloak SSO is configured', function () {
    beforeEach(fn () => enableSharedSignIn());

    test('the login page sends the person to the shared sign-in', function () {
        $this->get(route('login'))->assertRedirect(route('portal.login'));
    });

    test('the forgot-password and reset-password pages send the person to the shared sign-in', function () {
        $this->get(route('password.request'))->assertRedirect(route('portal.login'));
        $this->get(route('password.reset', 'some-token'))->assertRedirect(route('portal.login'));
    });

    test('posting a local password does not sign anyone in', function () {
        $user = User::factory()->create();

        $this->post(route('login'), ['email' => $user->email, 'password' => 'password'])
            ->assertRedirect(route('portal.login'));

        $this->assertGuest();
    });

    test('the password reset form is not accepted', function () {
        $this->post(route('password.email'), ['email' => 'someone@example.com'])->assertRedirect(route('portal.login'));
    });

    test('a refused sign-in is explained on the login page instead of looping', function () {
        $this->withSession(['errors' => new Illuminate\Support\ViewErrorBag])
            ->get(route('login'))
            ->assertOk()
            ->assertInertia(fn ($page) => $page->component('auth/login')->where('ssoOnly', true));
    });

    test('the shared sign-in route still starts the Keycloak flow', function () {
        $this->get(route('portal.login'))->assertRedirect(route('sso.keycloak.redirect', ['portal' => 1]));
    });

    test('registering sends new distributors to the Finance sign-up page', function () {
        $this->get(route('register'))->assertRedirect(App\Services\PortalRouter::financeUrl() . '/register');
    });

    test('signing out ends the Keycloak session straight away, with the ID token as the hint', function () {
        config(['services.keycloak.base_url' => 'https://id.example.test', 'services.keycloak.realms' => 'pms']);
        $user = User::factory()->create();

        $response = $this->actingAs($user)->withSession(['keycloak.id_token' => 'header.claims.signature'])->post(route('logout'));

        expect($response->headers->get('Location'))
            ->toStartWith('https://id.example.test/realms/pms/protocol/openid-connect/logout')
            ->toContain('id_token_hint=header.claims.signature')
            ->toContain('post_logout_redirect_uri=');
        $this->assertGuest();
    });

    test('a sign-in this session no longer expects starts again once', function () {
        config(['services.keycloak' => array_merge(config('services.keycloak', []), ['client_id' => 'hr-web', 'client_secret' => 'secret', 'redirect' => 'http://localhost/hr/sso/keycloak/callback', 'base_url' => 'https://id.example.test', 'realms' => 'pms'])]);

        $this->get(route('sso.keycloak.callback', ['state' => 'stale', 'code' => 'abc']))
            ->assertRedirect(route('sso.keycloak.redirect'))
            ->assertCookie('hr_sso_restarted');
        $this->assertGuest();
    });

    test('a second stale sign-in is explained on the login page instead of looping', function () {
        config(['services.keycloak' => array_merge(config('services.keycloak', []), ['client_id' => 'hr-web', 'client_secret' => 'secret', 'redirect' => 'http://localhost/hr/sso/keycloak/callback', 'base_url' => 'https://id.example.test', 'realms' => 'pms'])]);

        $this->withCookie('hr_sso_restarted', '1')
            ->get(route('sso.keycloak.callback', ['state' => 'stale', 'code' => 'abc']))
            ->assertOk()
            ->assertInertia(fn ($page) => $page->component('auth/login')->where('errors.email', 'The sign-in did not complete. Please try again.'));
    });

    test('background requests never start a sign-in', function () {
        $this->getJson(route('sso.keycloak.redirect'))->assertUnauthorized();
        $this->withHeaders(['X-Inertia' => 'true'])->get(route('sso.keycloak.redirect'))
            ->assertStatus(409)
            ->assertHeader('X-Inertia-Location', route('sso.keycloak.redirect'));
        $this->flushHeaders()->withHeaders(['Sec-Fetch-Mode' => 'cors'])->get(route('sso.keycloak.redirect'))->assertUnauthorized();
        expect(session()->has('state'))->toBeFalse();
    });

    test('signing out from the menu, an Inertia request, sends the browser itself to Keycloak', function () {
        config(['services.keycloak.base_url' => 'https://id.example.test', 'services.keycloak.realms' => 'pms']);
        $user = User::factory()->create();

        $response = $this->actingAs($user)->withSession(['keycloak.id_token' => 'header.claims.signature'])
            ->withHeaders(['X-Inertia' => 'true'])->post(route('logout'));

        $response->assertStatus(409);
        expect($response->headers->get('X-Inertia-Location'))
            ->toStartWith('https://id.example.test/realms/pms/protocol/openid-connect/logout')
            ->toContain('id_token_hint=header.claims.signature');
        $this->assertGuest();
    });
});

describe('when Keycloak SSO is not configured', function () {
    beforeEach(fn () => config(['services.keycloak.client_id' => null]));

    test('the local login page is shown', function () {
        $this->get(route('login'))
            ->assertOk()
            ->assertInertia(fn ($page) => $page->component('auth/login')->where('ssoOnly', false));
    });

    test('local passwords still sign in', function () {
        $user = User::factory()->create();

        $this->post(route('login'), ['email' => $user->email, 'password' => 'password'])
            ->assertRedirect(route('dashboard', absolute: false));

        $this->assertAuthenticatedAs($user);
    });

    test('the forgot-password page is shown', function () {
        $this->get(route('password.request'))->assertOk();
    });
});
