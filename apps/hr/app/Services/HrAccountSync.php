<?php

namespace App\Services;

use App\Models\User;
use Database\Seeders\RoleSeeder;
use Illuminate\Support\Facades\Hash;
use Illuminate\Support\Str;
use Spatie\Permission\Models\Role;
use Spatie\Permission\PermissionRegistrar;

/**
 * Keeps HR accounts and their company roles in step with the shared Keycloak realm.
 */
class HrAccountSync
{
    /** Shared realm role => HR company role. */
    public const ROLE_MAP = [
        'hr_admin' => 'company',
        'hr_officer' => 'hr',
        'hr_manager' => 'manager',
        'employee' => 'employee',
    ];

    /** The company that owns HR data: the single company user. */
    public static function company(): ?User
    {
        return User::where('type', 'company')->orderBy('id')->first();
    }

    /**
     * Find, link or create the HR user for a Keycloak identity.
     * Returns null when no safe HR account exists for it.
     *
     * @param  array<string, mixed>  $claims
     */
    public static function resolve(string $subject, array $claims): ?User
    {
        $user = User::where('keycloak_subject', $subject)->first();
        if ($user !== null) {
            return $user;
        }

        $company = self::company();
        $email = isset($claims['email']) && is_string($claims['email']) ? trim($claims['email']) : '';
        if ($company === null || $email === '') {
            return null;
        }

        $existing = User::whereRaw('lower(email) = ?', [strtolower($email)])->first();

        if ($existing !== null) {
            $verified = filter_var($claims['email_verified'] ?? false, FILTER_VALIDATE_BOOLEAN);
            $inCompany = $existing->id === $company->id || (int) $existing->created_by === $company->id;

            if (! $verified || ! $inCompany || $existing->keycloak_subject !== null) {
                return null;
            }

            $existing->keycloak_subject = $subject;
            $existing->save();

            return $existing;
        }

        $name = $claims['name'] ?? $claims['preferred_username'] ?? $email;

        $user = new User;
        $user->name = is_string($name) && $name !== '' ? $name : $email;
        $user->email = $email;
        $user->password = Hash::make(Str::random(64));
        $user->type = 'employee';
        $user->lang = 'en';
        $user->created_by = $company->id;
        $user->status = 'active';
        $user->email_verified_at = now();
        $user->keycloak_subject = $subject;
        $user->save();

        return $user;
    }

    /**
     * Make the user's mapped HR roles match the realm roles; other roles are left alone.
     *
     * @param  list<string>  $realmRoles
     */
    public static function syncRoles(User $user, array $realmRoles): void
    {
        $company = self::company();
        if ($company === null) {
            return;
        }

        $find = function (string $name) use ($company): ?Role {
            return Role::where('name', $name)->where('guard_name', 'web')
                ->where(fn ($q) => $q->where('created_by', $company->id)->orWhereNull('created_by'))
                ->orderByRaw('case when created_by is null then 1 else 0 end')
                ->first();
        };

        if ($find('hr') === null || $find('manager') === null || $find('employee') === null) {
            $company->companyDefaultData($company);
        }
        if ($find('company') === null) {
            (new RoleSeeder)->run();
        }

        foreach (self::ROLE_MAP as $realmRole => $hrRole) {
            $role = $find($hrRole);
            if ($role === null) {
                continue;
            }

            $has = $user->roles()->where('roles.id', $role->id)->exists();

            if (in_array($realmRole, $realmRoles, true)) {
                if (! $has) {
                    $user->assignRole($role);
                }
            } elseif ($has) {
                $user->removeRole($role);
            }
        }

        // Keep `type` aligned with the strongest shared role so the dashboard and
        // data scoping match the permissions. The company owner is never rewritten.
        // HR administrators are HR staff, not a "company": that type makes an account a company of its own,
        // so everything they created or looked up would be filed under them instead of Golden Cement.
        // Their administrator rights come from the company role synced above.
        $typeByRealmRole = [
            'hr_admin' => 'hr',
            'hr_officer' => 'hr',
            'hr_manager' => 'manager',
            'employee' => 'employee',
        ];
        foreach ($typeByRealmRole as $realmRole => $type) {
            if (in_array($realmRole, $realmRoles, true)) {
                if ($user->id !== $company->id && $user->type !== $type) {
                    $user->type = $type;
                    $user->save();
                }
                break;
            }
        }

        app(PermissionRegistrar::class)->forgetCachedPermissions();
    }
}
