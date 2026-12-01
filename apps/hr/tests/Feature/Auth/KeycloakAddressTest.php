<?php

use Laravel\Socialite\Facades\Socialite;

function keycloakBehindTunnel(?string $internalUrl): void
{
    config(['services.keycloak' => array_merge(config('services.keycloak', []), [
        'client_id' => 'hr-web',
        'client_secret' => 'secret',
        'redirect' => 'https://portal.example.test/hr/sso/keycloak/callback',
        'base_url' => 'https://portal.example.test',
        'realms' => 'pms',
        'internal_url' => $internalUrl,
    ])]);
}

test('people are sent to the public Keycloak address while the server exchanges codes on the internal one', function () {
    keycloakBehindTunnel('http://localhost:8180');
    $provider = Socialite::driver('keycloak');

    expect((fn () => $this->getTokenUrl())->call($provider))->toBe('http://localhost:8180/realms/pms/protocol/openid-connect/token')
        ->and((fn () => $this->getAuthUrl('state'))->call($provider))->toStartWith('https://portal.example.test/realms/pms/protocol/openid-connect/auth')
        ->and($provider->getLogoutUrl())->toStartWith('https://portal.example.test/realms/pms/protocol/openid-connect/logout')
        ->and((fn () => $this->getTokenHeaders('code'))->call($provider))
        ->toMatchArray(['X-Forwarded-Host' => 'portal.example.test', 'X-Forwarded-Proto' => 'https']);
});

test('without an internal address every Keycloak call uses the public one, as before', function () {
    keycloakBehindTunnel(null);

    $provider = Socialite::driver('keycloak');

    expect((fn () => $this->getTokenUrl())->call($provider))->toBe('https://portal.example.test/realms/pms/protocol/openid-connect/token')
        ->and((fn () => $this->getTokenHeaders('code'))->call($provider))->toBe(['Accept' => 'application/json']);
});
