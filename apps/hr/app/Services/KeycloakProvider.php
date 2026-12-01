<?php

namespace App\Services;

use GuzzleHttp\RequestOptions;
use SocialiteProviders\Keycloak\Provider;

/**
 * Keycloak sign-in for when this server reaches Keycloak at another address than the browser does (a tunnel
 * or proxy in front of a local stack): people are sent to base_url, while the code exchange and the user
 * info go to internal_url. Without internal_url it is the package's provider unchanged.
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

    protected function getUserByToken($token)
    {
        $response = $this->getHttpClient()->get($this->serverBaseUrl().'/protocol/openid-connect/userinfo', [
            RequestOptions::HEADERS => [
                'Authorization' => 'Bearer '.$token,
            ],
        ]);

        return json_decode((string) $response->getBody(), true);
    }

    private function serverBaseUrl(): string
    {
        $internal = $this->getConfig('internal_url');

        if (! is_string($internal) || $internal === '') {
            return $this->getBaseUrl();
        }

        return rtrim(rtrim($internal, '/').'/realms/'.$this->getConfig('realms', 'master'), '/');
    }
}
