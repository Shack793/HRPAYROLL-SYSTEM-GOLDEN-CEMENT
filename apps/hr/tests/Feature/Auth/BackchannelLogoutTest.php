<?php

use App\Models\KeycloakSession;
use App\Models\User;
use Firebase\JWT\JWT;
use Illuminate\Support\Facades\Http;
use Illuminate\Support\Facades\Session;
use Tests\Support\Keycloak;

const BCL_EVENT = 'http://schemas.openid.net/event/backchannel-logout';

function bclKey(): array
{
    static $key;

    if ($key === null) {
        $res = openssl_pkey_new(['private_key_bits' => 2048, 'private_key_type' => OPENSSL_KEYTYPE_RSA]);
        openssl_pkey_export($res, $private);
        $details = openssl_pkey_get_details($res);
        $b64 = fn (string $v) => rtrim(strtr(base64_encode($v), '+/', '-_'), '=');
        $key = [
            'private' => $private,
            'jwk' => ['kty' => 'RSA', 'use' => 'sig', 'alg' => 'RS256', 'kid' => 'test-key', 'n' => $b64($details['rsa']['n']), 'e' => $b64($details['rsa']['e'])],
        ];
    }

    return $key;
}

function bclToken(array $override = [], ?string $privateKey = null): string
{
    $claims = array_merge([
        'iss' => 'https://auth.example.com/realms/pms',
        'aud' => 'hr-web',
        'iat' => time(),
        'exp' => time() + 120,
        'jti' => 'abc',
        'sid' => 'kc-sid-1',
        'events' => [BCL_EVENT => (object) []],
    ], $override);

    return JWT::encode(array_filter($claims, fn ($v) => $v !== null), $privateKey ?? bclKey()['private'], 'RS256', 'test-key');
}

beforeEach(function () {
    config([
        'services.keycloak.client_id' => 'hr-web',
        'services.keycloak.base_url' => 'https://auth.example.com',
        'services.keycloak.realms' => 'pms',
    ]);
    Http::fake(['https://auth.example.com/realms/pms/protocol/openid-connect/certs' => Http::response(['keys' => [bclKey()['jwk']]])]);
});

test('a valid logout token ends the HR session started from that Keycloak session', function () {
    User::factory()->create(['type' => 'company']);
    Keycloak::identity('sub-1', ['employee'], ['email' => 'a@example.com', 'email_verified' => true], 'kc-sid-1');
    $this->get('/hr/sso/keycloak/callback');

    $row = KeycloakSession::where('sid', 'kc-sid-1')->firstOrFail();
    expect(Session::driver()->getHandler()->read($row->session_id))->not->toBe('');

    $this->post('/hr/sso/keycloak/backchannel-logout', ['logout_token' => bclToken()])->assertOk();

    expect(KeycloakSession::where('sid', 'kc-sid-1')->count())->toBe(0)
        ->and(Session::driver()->getHandler()->read($row->session_id))->toBe('');
});

test('a token for another Keycloak session leaves the HR session alone', function () {
    KeycloakSession::record('kc-sid-1', 'session-a', null);

    $this->post('/hr/sso/keycloak/backchannel-logout', ['logout_token' => bclToken(['sid' => 'other'])])->assertOk();

    expect(KeycloakSession::where('sid', 'kc-sid-1')->count())->toBe(1);
});

test('the endpoint needs no CSRF token and sets no session cookie', function () {
    $this->post('/hr/sso/keycloak/backchannel-logout', ['logout_token' => bclToken()])
        ->assertOk()
        ->assertCookieMissing(config('session.cookie'));
});

test('invalid logout tokens are rejected with 400', function (array $override) {
    KeycloakSession::record('kc-sid-1', 'session-a', null);

    $this->post('/hr/sso/keycloak/backchannel-logout', ['logout_token' => bclToken($override)])->assertStatus(400);

    expect(KeycloakSession::count())->toBe(1);
})->with([
    'wrong issuer' => [['iss' => 'https://evil.example.com/realms/pms']],
    'wrong audience' => [['aud' => 'another-client']],
    'no event' => [['events' => ['other' => (object) []]]],
    'no sid' => [['sid' => null]],
    'no iat' => [['iat' => null]],
    'a nonce' => [['nonce' => 'n']],
    'expired' => [['iat' => time() - 900, 'exp' => time() - 600]],
]);

test('a token signed with another key, a missing token or garbage is rejected', function () {
    $other = openssl_pkey_new(['private_key_bits' => 2048, 'private_key_type' => OPENSSL_KEYTYPE_RSA]);
    openssl_pkey_export($other, $otherPem);

    $this->post('/hr/sso/keycloak/backchannel-logout', ['logout_token' => bclToken([], $otherPem)])->assertStatus(400);
    $this->post('/hr/sso/keycloak/backchannel-logout')->assertStatus(400);
    $this->post('/hr/sso/keycloak/backchannel-logout', ['logout_token' => 'not.a.jwt'])->assertStatus(400);
});

test('the realm keys are cached between logouts', function () {
    $this->post('/hr/sso/keycloak/backchannel-logout', ['logout_token' => bclToken()])->assertOk();
    $this->post('/hr/sso/keycloak/backchannel-logout', ['logout_token' => bclToken()])->assertOk();

    Http::assertSentCount(1);
});
