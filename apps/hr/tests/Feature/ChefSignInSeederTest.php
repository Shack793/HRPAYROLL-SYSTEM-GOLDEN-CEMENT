<?php

use App\Models\Employee;
use App\Models\User;
use Database\Seeders\ChefSignInSeeder;
use Database\Seeders\PermissionSeeder;
use Database\Seeders\RoleSeeder;

test('the chef sign-in gets an HR employee account with the chef role, once', function () {
    app(PermissionSeeder::class)->run();
    app(RoleSeeder::class)->run();
    $company = User::factory()->create(['type' => 'company', 'status' => 'active']);
    $company->assignRole('company');

    app(ChefSignInSeeder::class)->run();
    app(ChefSignInSeeder::class)->run();

    expect(User::where('email', ChefSignInSeeder::EMAIL)->count())->toBe(1);
    $chef = User::where('email', ChefSignInSeeder::EMAIL)->firstOrFail();

    expect($chef->type)->toBe('employee')
        ->and((int) $chef->created_by)->toBe($company->id)
        ->and($chef->email_verified_at)->not->toBeNull()
        ->and($chef->getRoleNames()->sort()->values()->all())->toBe(['chef', 'employee'])
        ->and($chef->can('manage-meal-menus'))->toBeTrue()
        ->and($chef->can('view-meal-submissions'))->toBeTrue()
        ->and(Employee::where('user_id', $chef->id)->value('employee_status'))->toBe('active');
});

test('an account under that email in another company is left alone', function () {
    app(PermissionSeeder::class)->run();
    app(RoleSeeder::class)->run();
    $company = User::factory()->create(['type' => 'company', 'status' => 'active']);
    $company->assignRole('company');
    $other = User::factory()->create(['type' => 'company', 'status' => 'active']);
    User::factory()->create(['email' => ChefSignInSeeder::EMAIL, 'type' => 'employee', 'created_by' => $other->id]);

    expect(fn () => app(ChefSignInSeeder::class)->run())->toThrow(RuntimeException::class, 'another company');
});
