<?php

use App\Models\Employee;
use App\Models\User;
use Database\Seeders\PermissionSeeder;
use Database\Seeders\RoleSeeder;

test('guests are redirected to the login page', function () {
    $this->get(route('dashboard'))->assertRedirect(route('login'));
});

test('authenticated users can visit the dashboard', function () {
    $this->actingAs($user = User::factory()->create());

    $this->get(route('dashboard'))->assertOk();
});

test('an administrator with an employee profile can open their own attendance dashboard', function () {
    app(PermissionSeeder::class)->run();
    app(RoleSeeder::class)->run();

    $company = User::factory()->create([
        'type' => 'company',
        'status' => 'active',
    ]);
    $company->companyDefaultData($company);
    $company->assignRole('company');

    Employee::create([
        'user_id' => $company->id,
        'employee_id' => 'ADMIN-ATT-'.$company->id,
        'created_by' => $company->id,
    ]);

    $this->actingAs($company)
        ->get(route('hr.my-attendance'))
        ->assertOk()
        ->assertInertia(fn ($page) => $page->component('employee-dashboard'));
});