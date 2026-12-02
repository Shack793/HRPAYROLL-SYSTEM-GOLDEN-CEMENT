<?php

namespace App\Http\Controllers\Auth;

use App\Http\Controllers\Controller;
use App\Models\KeycloakSession;
use App\Services\HrAccountSync;
use App\Services\KeycloakToken;
use App\Services\PortalRouter;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\Auth;
use Illuminate\Support\Facades\Cookie;
use Inertia\Inertia;
use Inertia\Response as InertiaResponse;
use Laravel\Socialite\Facades\Socialite;
use Laravel\Socialite\Two\InvalidStateException;
use Symfony\Component\HttpFoundation\Response;

class KeycloakAuthController extends Controller
{
    /** Set for a minute when a stale sign-in is started again, so a second failure is explained instead of looping. */
    private const RESTARTED = 'hr_sso_restarted';

    public function redirect(Request $request): Response
    {
        // Only a page the person opens starts a sign-in. A background request from a page whose session has
        // ended must not replace the sign-in already under way, or its state no longer matches on the way back.
        if ($request->header('X-Inertia')) {
            return Inertia::location($request->fullUrl());
        }
        if ($request->expectsJson() || $request->ajax()
            || ($request->headers->has('Sec-Fetch-Mode') && $request->header('Sec-Fetch-Mode') !== 'navigate')) {
            abort(401);
        }

        if (! $request->boolean('portal')) {
            $request->session()->forget('sso.intent');
        }

        return Socialite::driver('keycloak')
            ->scopes(['openid', 'profile', 'email'])
            ->enablePKCE()
            ->redirect();
    }

    public function callback(Request $request): Response|InertiaResponse
    {
        try {
            $identity = Socialite::driver('keycloak')
                ->enablePKCE()
                ->user();
        } catch (InvalidStateException) {
            return $this->restartOrExplain($request);
        }
        if ($request->cookie(self::RESTARTED)) {
            Cookie::queue(Cookie::forget(self::RESTARTED));
        }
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

    /**
     * The browser came back from a sign-in this session no longer expects (a newer one was started in another
     * tab, or the session ended meanwhile): start a fresh one once, and explain if that fails too.
     */
    private function restartOrExplain(Request $request): Response|InertiaResponse
    {
        if (! $request->cookie(self::RESTARTED)) {
            Cookie::queue(self::RESTARTED, '1', 1);

            return redirect()->route('sso.keycloak.redirect', $request->session()->get('sso.intent') === 'portal' ? ['portal' => 1] : []);
        }

        Cookie::queue(Cookie::forget(self::RESTARTED));

        // Shown here, not after a redirect: the session that would carry the message may be the one that was lost.
        return Inertia::render('auth/login', [
            'canResetPassword' => false,
            'status' => null,
            'settings' => settings(),
            'ssoOnly' => true,
            'errors' => ['email' => __('The sign-in did not complete. Please try again.')],
        ]);
    }
}
