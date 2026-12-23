<?php

use App\Models\MealMenu;
use App\Models\MealSelection;
use App\Models\Permission;
use App\Models\User;
use Carbon\Carbon;
use Database\Seeders\PermissionSeeder;
use Database\Seeders\RoleSeeder;
use Inertia\Testing\AssertableInertia as Assert;
use Spatie\Permission\Models\Role;

function myMealSubmissionUsers(): array
{
    app(PermissionSeeder::class)->run();
    app(RoleSeeder::class)->run();
    $company = User::factory()->create(['type' => 'company', 'status' => 'active']);
    $company->assignRole('company');

    $employeeRole = Role::firstOrCreate(
        ['name' => 'employee', 'guard_name' => 'web', 'created_by' => $company->id],
        ['label' => 'Employee', 'description' => 'Employee role', 'created_by' => $company->id]
    );
    $employeeRole->givePermissionTo(Permission::where('name', 'clock-in-out')->firstOrFail());

    $make = function () use ($company, $employeeRole) {
        $user = User::factory()->create(['type' => 'employee', 'status' => 'active', 'created_by' => $company->id]);
        $user->assignRole($employeeRole);

        return $user;
    };

    return [$company, $make(), $make()];
}

test('employees see only their own lunch choices, newest first, with today on top', function () {
    [$company, $employee, $colleague] = myMealSubmissionUsers();
    $menu = MealMenu::create(['name' => 'Jollof and chicken', 'is_active' => true, 'created_by' => $company->id]);

    $choose = fn (User $who, string $date, string $type) => MealSelection::create([
        'employee_id' => $who->id,
        'meal_menu_id' => $type === 'menu' ? $menu->id : null,
        'created_by' => $company->id,
        'service_date' => $date,
        'selection_type' => $type,
        'selected_at' => Carbon::parse($date.' 08:15'),
    ]);
    $choose($employee, Carbon::yesterday()->toDateString(), 'none');
    $choose($employee, Carbon::today()->toDateString(), 'menu');
    $choose($colleague, Carbon::today()->toDateString(), 'none');

    $this->actingAs($employee)
        ->get(route('hr.my-meal-submissions.index'))
        ->assertOk()
        ->assertInertia(fn (Assert $page) => $page
            ->component('hr/meal-menus/my-submissions')
            ->where('submissions.total', 2)
            ->where('submissions.data.0.service_date', Carbon::today()->toDateString())
            ->where('submissions.data.0.menu_name', 'Jollof and chicken')
            ->where('submissions.data.1.selection_type', 'none')
            ->where('today.menu_name', 'Jollof and chicken'));
});

test('an employee with no choices yet gets an empty list', function () {
    [, $employee] = myMealSubmissionUsers();

    $this->actingAs($employee)
        ->get(route('hr.my-meal-submissions.index'))
        ->assertOk()
        ->assertInertia(fn (Assert $page) => $page
            ->where('submissions.total', 0)
            ->where('today', null));
});

test('someone who does not clock in is refused', function () {
    [$company] = myMealSubmissionUsers();
    $visitor = User::factory()->create(['type' => 'employee', 'status' => 'active', 'created_by' => $company->id]);

    $this->actingAs($visitor)
        ->get(route('hr.my-meal-submissions.index'))
        ->assertForbidden();
});
