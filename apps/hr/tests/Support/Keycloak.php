<?php

namespace Tests\Support;

use Laravel\Socialite\Contracts\Provider;
use Laravel\Socialite\Facades\Socialite;
use Laravel\Socialite\Two\User as SocialiteUser;
use Mockery;

class Keycloak
{
    private static $provider;

    /** An unsigned JWT carrying the claims (the app reads, not verifies, the token it just received). */
    public static function jwt(array $claims): string
    {
        $enc = fn (array $a) => rtrim(strtr(base64_encode(json_encode($a)), '+/', '-_'), '=');

        return $enc(['alg' => 'none']).'.'.$enc($claims).'.sig';
    }

    /**
     * Fake the Keycloak sign-in answering with this identity.
     *
     * @param  list<string>  $roles
     */
    public static function identity(string $subject, array $roles, array $extra = [], ?string $sid = null): void
    {
        $access = self::jwt(['realm_access' => ['roles' => $roles]] + $extra);

        $identity = Mockery::mock(SocialiteUser::class);
        $identity->shouldReceive('getId')->andReturn($subject);
        $identity->token = $access;
        $identity->user = [];
        $identity->accessTokenResponseBody = $sid
            ? ['id_token' => self::jwt(['sid' => $sid, 'sub' => $subject])]
            : [];

        $provider = Mockery::mock(Provider::class);
        $provider->shouldReceive('enablePKCE')->andReturnSelf();
        $provider->shouldReceive('user')->andReturn($identity);

        self::$provider = $provider;

        if (! Socialite::getFacadeRoot() instanceof Mockery\MockInterface) {
            Socialite::shouldReceive('driver')->with('keycloak')->andReturnUsing(fn () => self::$provider);
        }
    }
}
