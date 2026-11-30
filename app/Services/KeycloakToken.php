<?php

namespace App\Services;

class KeycloakToken
{
    /**
     * Realm and client roles from a Keycloak access token. The payload is read, not verified:
     * the token arrived over TLS from the token endpoint moments ago.
     *
     * @return list<string>
     */
    public static function roles(?string $accessToken): array
    {
        if (! is_string($accessToken) || $accessToken === '') {
            return [];
        }

        $parts = explode('.', $accessToken);
        if (count($parts) < 2) {
            return [];
        }

        $payload = strtr($parts[1], '-_', '+/');
        $payload .= str_repeat('=', (4 - strlen($payload) % 4) % 4);

        $decoded = base64_decode($payload, true);
        if ($decoded === false) {
            return [];
        }

        $claims = json_decode($decoded, true);
        if (! is_array($claims)) {
            return [];
        }

        $roles = (array) ($claims['realm_access']['roles'] ?? []);

        foreach ((array) ($claims['resource_access'] ?? []) as $client) {
            $roles = array_merge($roles, (array) ($client['roles'] ?? []));
        }

        return array_values(array_unique(array_filter($roles, 'is_string')));
    }
}
