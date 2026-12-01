<?php

namespace App\Services;

use GuzzleHttp\RequestOptions;
use SocialiteProviders\Keycloak\Provider;

/**
 * Keycloak sign-in for when this server reaches Keycloak at another address than the browser does (the local
 * stack served through a tunnel): people are sent to base_url, while the code exchange and the user info go to
 * internal_url, saying which address they act for (Keycloak trusts the forwarded headers there), so the tokens
 * and their issuer stay those of base_url. Without internal_url it is the package's provider unchanged.
 */
class KeycloakProvider extends Provider
{
    public static function additionalConfigKeys()
    {
        return [...parent::additionalConfigKeys(), 'internal_url'];
    }

    protected function getTokenUrl()
    {
        return $this->serverBaseUrl().'/protocol/openid-connect/token';
    }

    protected function getTokenHeaders($code)
    {
        return [...parent::getTokenHeaders($code), ...$this->forwardedHeaders()];
    }

    protected function getUserByToken($token)
    {
        $response = $this->getHttpClient()->get($this->serverBaseUrl().'/protocol/openid-connect/userinfo', [
            RequestOptions::HEADERS => [
                'Authorization' => 'Bearer '.$token,
                ...$this->forwardedHeaders(),
            ],
        ]);

        return json_decode((string) $response->getBody(), true);
    }

    private function internalUrl(): ?string
    {
        $internal = $this->getConfig('internal_url');

        return is_string($internal) && $internal !== '' ? rtrim($internal, '/') : null;
    }

    private function serverBaseUrl(): string
    {
        $internal = $this->internalUrl();

        return $internal === null ? $this->getBaseUrl() : $internal.'/realms/'.$this->getConfig('realms', 'master');
    }

    /** @return array<string, string> */
    private function forwardedHeaders(): array
    {
        if ($this->internalUrl() === null) {
            return [];
        }
        $public = parse_url((string) $this->getConfig('base_url'));

        return [
            'X-Forwarded-Host' => ($public['host'] ?? '').(isset($public['port']) ? ':'.$public['port'] : ''),
            'X-Forwarded-Proto' => $public['scheme'] ?? 'https',
        ];
    }
}
