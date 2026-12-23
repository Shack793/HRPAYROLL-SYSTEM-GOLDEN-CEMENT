<?php

namespace Database\Seeders;

use App\Models\Permission;
use App\Models\Role;
use App\Models\User;
use Illuminate\Database\Seeder;

class MealAccessControlSeeder extends Seeder
{
    public function run(): void
    {
        $manageMenus = Permission::updateOrCreate(
            ['name' => 'manage-meal-menus', 'guard_name' => 'web'],
            [
                'module' => 'meal_menus',
                'label' => 'Manage Meal Menus',
                'description' => 'Can create and manage reusable meal menus',
            ]
        );

        $viewSubmissions = Permission::updateOrCreate(
            ['name' => 'view-meal-submissions', 'guard_name' => 'web'],
            [
                'module' => 'meal_menus',
                'label' => 'View Meal Submissions',
                'description' => 'Can view employee meal selections',
            ]
        );

        $companyRole = Role::where('name', 'company')->where('guard_name', 'web')->first();
        if ($companyRole) {
            $companyRole->givePermissionTo($manageMenus);
        }

        foreach (User::where('type', 'company')->get() as $company) {
            $chefRole = Role::firstOrCreate(
                ['name' => 'chef', 'guard_name' => 'web', 'created_by' => $company->id],
                [
                    'label' => 'Chef',
                    'description' => 'Chef role for reusable meal menu management',
                    'created_by' => $company->id,
                ]
            );
            $chefRole->syncPermissions([$manageMenus, $viewSubmissions]);

            $hrRole = Role::where('name', 'hr')
                ->where('guard_name', 'web')
                ->where('created_by', $company->id)
                ->first();
            if ($hrRole) {
                $hrRole->givePermissionTo($manageMenus);
            }
        }
    }
}
