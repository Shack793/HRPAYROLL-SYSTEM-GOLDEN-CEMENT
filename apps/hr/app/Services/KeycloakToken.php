<?php

namespace App\Services;

class KeycloakToken
{
    /**
     * The claims of a JWT, read without verifying it (see roles()).
     *
     * @return array<string, mixed>
     */
    public static function claims(?string $jwt): array
    {
        if (! is_string($jwt) || $jwt === '') {
            return [];
        }

        $parts = explode('.', $jwt);
        if (count($parts) < 2) {
            return [];
        }

        $payload = strtr($parts[1], '-_', '+/');
        $payload .= str_repeat('=', (4 - strlen($payload) % 4) % 4);

        $decoded = base64_decode($payload, true);
        $claims = $decoded === false ? null : json_decode($decoded, true);

        return is_array($claims) ? $claims : [];
    }

    /**
     * Realm and client roles from a Keycloak access token. The payload is read, not verified:
     * the token arrived over TLS from the token endpoint moments ago.
     *
     * @return list<string>
     */
    public static function roles(?string $accessToken): array
    {
        $claims = self::claims($accessToken);

        $roles = (array) ($claims['realm_access']['roles'] ?? []);

        foreach ((array) ($claims['resource_access'] ?? []) as $client) {
            $roles = array_merge($roles, (array) ($client['roles'] ?? []));
        }

        return array_values(array_unique(array_filter($roles, 'is_string')));
    }
}
