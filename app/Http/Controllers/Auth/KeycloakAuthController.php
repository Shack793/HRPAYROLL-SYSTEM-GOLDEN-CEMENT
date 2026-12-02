<?php

namespace App\Http\Controllers\Auth;

use App\Http\Controllers\Controller;
use App\Models\User;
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

        $user = User::where('keycloak_subject', $subject)->first();
        $active = $user !== null && $user->status !== 'inactive';

        if ($intent === 'portal') {
            if ($active) {
                Auth::login($user);
                $request->session()->regenerate();
            }

            $matches = PortalRouter::matches($roles, $active ? $user : null);

            if (count($matches) === 1) {
                return redirect()->away($matches[0]['url']);
            }

            if (count($matches) > 1) {
                return redirect()->route('home');
            }

            return redirect()->route('login')->withErrors([
                'email' => __('This account has no access to HR, Finance or Plant. Contact an administrator.'),
            ]);
        }

        if (! $active) {
            return redirect()->route('login')->withErrors([
                'email' => __('This Keycloak account is not linked to an active HR account. Contact an HR administrator.'),
            ]);
        }

        Auth::login($user);
        $request->session()->regenerate();

        return redirect()->intended(route('dashboard', absolute: false));
    }
}
