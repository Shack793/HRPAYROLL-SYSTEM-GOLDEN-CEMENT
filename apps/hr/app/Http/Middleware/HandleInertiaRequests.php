<?php

namespace App\Http\Middleware;

use App\Models\Currency;
use App\Models\Setting;
use App\Models\User;
use Illuminate\Foundation\Inspiring;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\Auth;
use Illuminate\Support\Facades\Cookie;
use App\Services\PortalRouter;
use Inertia\Middleware;
use Tighten\Ziggy\Ziggy;

class HandleInertiaRequests extends Middleware
{
    /**
     * The root template that's loaded on the first page visit.
     *
     * @see https://inertiajs.com/server-side-setup#root-template
     *
     * @var string
     */
    protected $rootView = 'app';

    /**
     * Determines the current asset version.
     *
     * @see https://inertiajs.com/asset-versioning
     */
    public function version(Request $request): ?string
    {
        return parent::version($request);
    }

    /**
     * Define the props that are shared by default.
     *
     * @see https://inertiajs.com/shared-data
     *
     * @return array<string, mixed>
     */
    public function share(Request $request): array
    {
        [$message, $author] = str(Inspiring::quotes()->random())->explode('-');

        // Skip database queries during installation
        if ($request->is('install/*') || $request->is('update/*') || !file_exists(storage_path('installed'))) {
            // Get available languages even during installation
            $languagesFile = resource_path('lang/language.json');
            $availableLanguages = [];
            if (file_exists($languagesFile)) {
                $availableLanguages = json_decode(file_get_contents($languagesFile), true) ?? [];
            }
            $globalSettings = [
                'currencySymbol' => '₵',
                'currencyNname' => 'Ghanaian Cedi',
                'base_url' => config('app.url'),
                'image_url' => config('app.url'),
                'is_demo' => config('app.is_demo', false),
                'is_saas' => isSaas(),
                'availableLanguages' => $availableLanguages,
            ];

            $companySlug = $this->companySlug();
        } else {
            // Get system settings
            $settings = settings();
            // Get currency symbol
            $currencyCode = $settings['defaultCurrency'] ?? 'GHS';
            $currency = Currency::where('code', $currencyCode)->first();
            $currencySettings = [];
            if ($currency) {
                $currencySettings = [
                    'currencySymbol' => $currency->symbol,
                    'currencyNname' => $currency->name,
                ];
            } else {
                $currencySettings = [
                    'currencySymbol' => '₵',
                    'currencyNname' => 'Ghanaian Cedi',
                ];
            }

            // Get available languages
            $languagesFile = resource_path('lang/language.json');
            $availableLanguages = [];
            if (file_exists($languagesFile)) {
                $availableLanguages = json_decode(file_get_contents($languagesFile), true) ?? [];
            }

            // Merge currency settings with other settings
            $globalSettings = array_merge($settings, $currencySettings);
            $globalSettings['base_url'] = config('app.url');
            $globalSettings['image_url'] = config('app.url');
            $globalSettings['is_demo'] = config('app.is_demo');
            $globalSettings['is_saas'] = isSaas();
            $globalSettings['availableLanguages'] = $availableLanguages;

            if (config('app.is_demo')) {
                $globalSettings['layoutDirection'] = $request->cookie('layoutDirection', 'left');
                $globalSettings['themeMode'] = $request->cookie('themeMode', 'light');
            } else {
                // Get user's layout direction from settings table
                if ($request->user()) {
                    $userSettings = Setting::where('user_id', $request->user()->id)
                        ->whereIn('key', ['layoutDirection', 'themeMode'])
                        ->pluck('value', 'key')->toArray();
                    if (isset($userSettings['layoutDirection'])) {
                        $globalSettings['layoutDirection'] = $userSettings['layoutDirection'];
                    }
                    if (isset($userSettings['themeMode'])) {
                        $globalSettings['themeMode'] = $userSettings['themeMode'];
                    }
                }
            }

            $companySlug = $this->companySlug();
        }

        return [
            ...parent::share($request),
            'name' => config('app.name'),
            'base_url' => config('app.url'),
            'image_url' => config('app.url'),
            'quote' => ['message' => trim($message), 'author' => trim($author)],
            'csrf_token' => csrf_token(),
            'auth' => [
                'user' => $request->user() ? array_merge(
                    $request->user()->toArray(),
                    [
                        'avatar' => check_file($request->user()->avatar)
                            ? get_file($request->user()->avatar)
                            : (check_file('avatars/avatar.png') ? get_file('avatars/avatar.png') : asset('images/avatar/avatar.png')),
                        'plan' => isSaas() && $request->user()->type === 'company'
                            ? optional($request->user()->plan)->only(['id', 'name', 'max_employees', 'max_users','enable_chatgpt'])
                            : null,
                        'creator' => isSaas() && !in_array($request->user()->type, ['superadmin', 'company'])
                            ? (function () use ($request) {
                                $companyId = getCompanyId($request->user()->id);
                                if (!$companyId) return null;
                                $creator = \App\Models\User::with('plan')->find($companyId);
                                if (!$creator) return null;
                                return array_merge(
                                    $creator->only(['id', 'name', 'type', 'plan_is_active', 'plan_id']),
                                    ['plan' => optional($creator->plan)->only(['id', 'name', 'enable_chatgpt'])]
                                );
                            })()
                            : null,
                    ]
                ) : null,
                'roles' => fn() => $request->user()?->roles->pluck('name'),
                'permissions' => fn() => $request->user()?->getAllPermissions()->pluck('name'),
            ],
            // 'userLanguage' => $request->user()?->lang ?? 'en',
            'userLanguage' => config('app.is_demo')
                ? $request->cookie('app_language')
                : ($request->user()?->lang ?? $globalSettings['defaultLanguage'] ?? 'en'),
            'isImpersonating' => session('impersonated_by') ? true : false,
            'ziggy' => fn(): array => [
                ...(new Ziggy)->toArray(),
                'location' => $request->url(),
            ],
            'flash' => [
                'success' => $request->session()->get('success'),
                'error' => $request->session()->get('error'),
                'warning' => $request->session()->get('warning'),
            ],
            'globalSettings' => $globalSettings,
            'is_demo' => config('app.is_demo'),
            'companySlug' => $companySlug,
            // The shared Golden Cement system: other modules this person may open, and the shared account links.
            'modules' => fn () => PortalRouter::otherModules((array) $request->session()->get('keycloak.roles', [])),
            'sso' => fn () => [
                'enabled' => RequireSharedSignIn::enabled(),
                'accountUrl' => RequireSharedSignIn::accountUrl(),
                'staffUrl' => RequireSharedSignIn::enabled() ? PortalRouter::financeUrl().'/staff' : null,
                'webmailUrl' => RequireSharedSignIn::enabled() ? preg_replace('#/finance/?$#', '/webmail', PortalRouter::financeUrl()) : null,
                'emeetUrl' => RequireSharedSignIn::enabled() ? preg_replace('#/finance/?$#', '/emeet', PortalRouter::financeUrl()) : null,
            ],
        ];
    }

    /**
     * The company's public slug. A shared-sign-in administrator may be linked to a
     * company record that was created before slugs existed; generate it once so the
     * public career link always has a usable address.
     */
    private function companySlug(): string
    {
        $authUser = Auth::user();
        if (! $authUser) {
            return '';
        }

        $company = $authUser->hasRole('company')
            ? $authUser
            : User::whereKey(getCompanyId($authUser->id))->first();

        if (! $company) {
            return '';
        }

        if (empty($company->slug)) {
            $company->slug = User::generateUniqueSlug($company->name);
            $company->saveQuietly();
        }

        return (string) $company->slug;
    }
}
