<?php

namespace App\Http\Controllers\Auth;

use App\Http\Controllers\Controller;
use App\Models\KeycloakSession;
use Firebase\JWT\JWK;
use Firebase\JWT\JWT;
use Illuminate\Http\Request;
use Illuminate\Http\Response;
use Illuminate\Support\Facades\Cache;
use Illuminate\Support\Facades\Http;
use Throwable;

/**
 * OpenID Connect back-channel logout: Keycloak posts a signed logout_token when the person
 * signs out anywhere, and every HR session started from that Keycloak session ends.
 */
class BackchannelLogoutController extends Controller
{
    private const EVENT = 'http://schemas.openid.net/event/backchannel-logout';

    public function __invoke(Request $request): Response
    {
        $token = $request->input('logout_token');

        try {
            $claims = is_string($token) ? $this->verify($token) : null;
        } catch (Throwable) {
            $claims = null;
        }

        if ($claims === null) {
            return response('invalid logout_token', 400)->header('Cache-Control', 'no-store');
        }

        KeycloakSession::endAll($claims['sid']);

        return response('', 200)->header('Cache-Control', 'no-store');
    }

    /**
     * @return array<string, mixed>|null
     */
    private function verify(string $token): ?array
    {
        $baseUrl = rtrim((string) config('services.keycloak.base_url'), '/');
        $realm = (string) config('services.keycloak.realms');
        $clientId = (string) config('services.keycloak.client_id');

        if ($baseUrl === '' || $clientId === '') {
            return null;
        }

        $header = json_decode((string) base64_decode(strtr(explode('.', $token)[0], '-_', '+/')), true);
        if (! is_array($header) || ($header['alg'] ?? null) !== 'RS256') {
            return null;
        }

        // The keys come from wherever this server reaches Keycloak; the issuer below stays the public one.
        $keysUrl = rtrim((string) (config('services.keycloak.internal_url') ?: $baseUrl), '/');
        $claims = (array) JWT::decode($token, $this->keys($keysUrl, $realm, $header['kid'] ?? null));
        $claims = json_decode((string) json_encode($claims), true);

        $issuer = rtrim((string) (config('services.keycloak.issuer') ?: $baseUrl.'/realms/'.$realm), '/');

        $valid = ($claims['iss'] ?? null) === $issuer
            && in_array($clientId, (array) ($claims['aud'] ?? []), true)
            && isset($claims['iat']) && is_numeric($claims['iat'])
            && is_array($claims['events'] ?? null) && array_key_exists(self::EVENT, $claims['events'])
            && is_string($claims['sid'] ?? null) && $claims['sid'] !== ''
            && ! array_key_exists('nonce', $claims);

        return $valid ? $claims : null;
    }

    /**
     * The realm's signing keys, cached; refreshed once when the token names an unknown key.
     *
     * @return array<string, \Firebase\JWT\Key>
     */
    private function keys(string $baseUrl, string $realm, ?string $kid): array
    {
        $cacheKey = 'keycloak.jwks.'.md5($baseUrl.$realm);
        $jwks = Cache::get($cacheKey);

        $fetch = function () use ($baseUrl, $realm, $cacheKey): array {
            $jwks = Http::timeout(5)->get($baseUrl.'/realms/'.$realm.'/protocol/openid-connect/certs')
                ->throw()->json();
            Cache::put($cacheKey, $jwks, now()->addHour());

            return $jwks;
        };

        $fresh = false;
        if (! is_array($jwks)) {
            $jwks = $fetch();
            $fresh = true;
        }

        $known = collect($jwks['keys'] ?? [])->pluck('kid')->all();
        if (! $fresh && $kid !== null && ! in_array($kid, $known, true)) {
            $jwks = $fetch();
        }

        return JWK::parseKeySet($jwks, 'RS256');
    }
}
