<?php

use App\Models\User;
use App\Services\KeycloakRoleAdmin;
use Database\Seeders\PermissionSeeder;
use Database\Seeders\RoleSeeder;
use Illuminate\Http\Client\Request;
use Illuminate\Support\Facades\Http;

function moduleRolesCompany(): User
{
    app(PermissionSeeder::class)->run();
    app(RoleSeeder::class)->run();

    $company = User::factory()->create([
        'type' => 'company',
        'status' => 'active',
    ]);
    $company->companyDefaultData($company);
    $company->assignRole('company');

    return $company;
}

function configureModuleRoleAdmin(): void
{
    config([
        'services.keycloak.admin_url' => 'http://keycloak.test',
        'services.keycloak.admin_client_id' => 'hr-role-admin',
        'services.keycloak.admin_client_secret' => 'secret',
        'services.keycloak.realms' => 'pms',
    ]);
}

function fakeModuleRoleAdmin(array $assigned = [], array $realmRoles = []): void
{
    Http::preventStrayRequests();
    Http::fake(function (Request $request) use ($assigned, $realmRoles) {
        $url = $request->url();

        if (str_contains($url, '/protocol/openid-connect/token')) {
            return Http::response(['access_token' => 'test-token', 'expires_in' => 300]);
        }

        if (str_contains($url, '/admin/realms/pms/roles')) {
            return Http::response($realmRoles);
        }

        if (str_contains($url, '/admin/realms/pms/users') && $request->method() === 'GET') {
            if (str_contains($url, '/role-mappings/realm')) {
                return Http::response($assigned);
            }

            return Http::response([]);
        }

        return Http::response('', 204);
    });
}

test('the module role catalog covers finance, sales and plant roles without portal roles', function () {
    $catalog = (new KeycloakRoleAdmin)->catalog();
    $names = array_column($catalog, 'name');
    $modules = array_values(array_unique(array_column($catalog, 'module')));

    expect($names)->toContain('finance_officer', 'sales_manager', 'weighbridge_operator', 'system_admin');
    expect($names)->not->toContain('distributor');
    expect($names)->not->toContain('retailer');
    expect($modules)->toHaveCount(3);
    expect($modules)->toContain('Finance & Billing', 'Sales', 'Plant Operations');
});

test('an hr administrator sees the assigned module roles and catalog for a linked user', function () {
    configureModuleRoleAdmin();
    fakeModuleRoleAdmin([['id' => 'role-1', 'name' => 'cashier']]);

    $company = moduleRolesCompany();
    $target = User::factory()->create([
        'type' => 'employee',
        'status' => 'active',
        'created_by' => $company->id,
        'keycloak_subject' => 'subject-1',
    ]);

    $this->actingAs($company)
        ->getJson(route('users.module-roles.show', $target))
        ->assertOk()
        ->assertJsonPath('linked', true)
        ->assertJsonPath('linked_by_email', false)
        ->assertJsonPath('assigned.0', 'cashier')
        ->assertJsonPath('catalog.0.name', 'finance_officer');
});

test('saving module roles adds missing realm roles and signs the target out', function () {
    configureModuleRoleAdmin();
    fakeModuleRoleAdmin(
        [['id' => 'role-1', 'name' => 'cashier']],
        [
            ['id' => 'role-1', 'name' => 'cashier'],
            ['id' => 'role-2', 'name' => 'warehouse_officer'],
        ],
    );

    $company = moduleRolesCompany();
    $target = User::factory()->create([
        'type' => 'employee',
        'status' => 'active',
        'created_by' => $company->id,
        'keycloak_subject' => 'subject-1',
    ]);

    $this->actingAs($company)
        ->post(route('users.module-roles.post', $target), [
            'roles' => ['cashier', 'warehouse_officer'],
        ])
        ->assertRedirect()
        ->assertSessionHas('success');

    Http::assertSent(fn (Request $request) => $request->method() === 'POST'
        && str_ends_with($request->url(), '/users/subject-1/role-mappings/realm')
        && $request->data()[0]['name'] === 'warehouse_officer');

    Http::assertSent(fn (Request $request) => $request->method() === 'POST'
        && str_ends_with($request->url(), '/users/subject-1/logout'));

    expect($target->fresh()->keycloak_subject)->toBe('subject-1');
});

test('an hr administrator cannot change their own module roles', function () {
    configureModuleRoleAdmin();

    $company = moduleRolesCompany();

    $this->actingAs($company)
        ->post(route('users.module-roles.post', $company), ['roles' => ['cashier']])
        ->assertRedirect()
        ->assertSessionHas('error');

    Http::assertNothingSent();
});

test('unknown module roles are rejected', function () {
    configureModuleRoleAdmin();

    $company = moduleRolesCompany();
    $target = User::factory()->create([
        'type' => 'employee',
        'status' => 'active',
        'created_by' => $company->id,
        'keycloak_subject' => 'subject-1',
    ]);

    $this->actingAs($company)
        ->postJson(route('users.module-roles.post', $target), ['roles' => ['root']])
        ->assertStatus(422);

    Http::assertNothingSent();
});
