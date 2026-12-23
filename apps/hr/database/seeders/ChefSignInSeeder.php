<?php

namespace Database\Seeders;

use App\Models\Role;
use App\Models\User;
use App\Services\HrAccountSync;
use Illuminate\Database\Seeder;
use Illuminate\Support\Facades\Hash;
use Illuminate\Support\Str;
use RuntimeException;
use Spatie\Permission\PermissionRegistrar;

/**
 * HR's side of the shared `chef` demo sign-in: an employee who also holds HR's chef role
 * (Meal Menus, Chef Submissions). Keycloak holds the sign-in itself (infra/keycloak/realm-pms.json,
 * scripts/seed-platform-admin.mjs); HR links this account to it by its verified email at first sign-in.
 * The chef role is HR's own, so signing in keeps it. Safe to run again.
 */
class ChefSignInSeeder extends Seeder
{
    public const EMAIL = 'chef@pms.local';

    public function run(): void
    {
        $company = HrAccountSync::company();
        if ($company === null) {
            return;
        }

        $this->call(MealAccessControlSeeder::class);

        $chef = User::firstOrCreate(
            ['email' => self::EMAIL],
            [
                'name' => 'Cement Chef',
                'type' => 'employee',
                'password' => Hash::make(Str::random(64)),
                'lang' => 'en',
                'status' => 'active',
                'email_verified_at' => now(),
                'created_by' => $company->id,
            ]
        );
        if ((int) $chef->created_by !== (int) $company->id) {
            throw new RuntimeException(self::EMAIL.' belongs to another company; refusing to change it.');
        }

        HrAccountSync::syncRoles($chef, ['employee']);

        $chefRole = Role::where('name', 'chef')->where('guard_name', 'web')->where('created_by', $company->id)->first();
        if ($chefRole === null) {
            throw new RuntimeException('HR has no chef role; MealAccessControlSeeder did not create it.');
        }
        if (! $chef->hasRole($chefRole)) {
            $chef->assignRole($chefRole);
        }

        app(PermissionRegistrar::class)->forgetCachedPermissions();
    }
}
