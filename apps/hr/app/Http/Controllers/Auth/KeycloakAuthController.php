<?php

namespace App\Http\Controllers\Auth;

use App\Http\Controllers\Controller;
use App\Models\KeycloakSession;
use App\Services\HrAccountSync;
use App\Services\KeycloakToken;
use App\Services\PortalRouter;
use Illuminate\Http\RedirectResponse;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\Auth;
use Laravel\Socialite\Facades\Socialite;

class KeycloakAuthController extends Controller
{
    public function redirect(Request $request): RedirectResponse
    {
        if (! $request->boolean('portal')) {
            $request->session()->forget('sso.intent');
        }

        return Socialite::driver('keycloak')
            ->scopes(['openid', 'profile', 'email'])
            ->enablePKCE()
            ->redirect();
    }

    public function callback(Request $request): RedirectResponse
    {
        $identity = Socialite::driver('keycloak')
            ->enablePKCE()
            ->user();
        $subject = $identity->getId();

        if (! is_string($subject) || $subject === '') {
            abort(401, 'Keycloak did not return a valid subject.');
        }

        $roles = KeycloakToken::roles($identity->token);
        $request->session()->put('keycloak.roles', $roles);
        $intent = $request->session()->pull('sso.intent');

        $idToken = (array) ($identity->accessTokenResponseBody ?? []);
        // Kept for signing out: with the ID token Keycloak ends the session without asking for confirmation.
        $request->session()->put('keycloak.id_token', is_string($idToken['id_token'] ?? null) ? $idToken['id_token'] : null);
        $idClaims = KeycloakToken::claims($idToken['id_token'] ?? null);
        $accessClaims = KeycloakToken::claims($identity->token);
        $claims = array_merge((array) ($identity->user ?? []), $accessClaims, $idClaims);
        $claims['email'] ??= $identity->email ?? null;
        $claims['name'] ??= $identity->name ?? null;
        $sid = $idClaims['sid'] ?? $accessClaims['sid'] ?? null;

        $refusal = null;
        $hasHrSession = false;

        if (array_intersect($roles, PortalRouter::HR_ROLES) !== []) {
            $user = HrAccountSync::resolve($subject, $claims);

            if ($user === null) {
                $refusal = __('This Keycloak account is not linked to an HR account. Contact an HR administrator.');
            } elseif ($user->status === 'inactive') {
                $refusal = __('This Keycloak account is not linked to an active HR account. Contact an HR administrator.');
            } else {
                HrAccountSync::syncRoles($user, $roles);
                Auth::login($user);
                $request->session()->regenerate();
                $hasHrSession = true;

                if (is_string($sid) && $sid !== '') {
                    KeycloakSession::record($sid, $request->session()->getId(), $user->id);
                }
            }
        }

        if ($refusal === null && PortalRouter::destination($roles, $hasHrSession) === null) {
            $refusal = __('This account has no access to HR, Finance or Plant. Contact an administrator.');
        }

        if ($hasHrSession && $intent !== 'portal'
            && PortalRouter::destination($roles, true)['key'] === 'hr') {
            return redirect()->intended(route('dashboard', absolute: false));
        }

        return PortalRouter::redirectFor($request, $refusal);
    }
}
