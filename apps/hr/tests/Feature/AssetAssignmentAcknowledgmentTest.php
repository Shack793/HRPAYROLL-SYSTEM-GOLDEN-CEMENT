<?php

use App\Models\Asset;
use App\Models\AssetAssignment;
use App\Models\AssetType;
use App\Models\User;
use Database\Seeders\PermissionSeeder;
use Database\Seeders\RoleSeeder;
use Inertia\Testing\AssertableInertia as Assert;
use Spatie\Permission\Models\Permission;

function createAssetAssignmentForAcknowledgmentTest(): array
{
    app(PermissionSeeder::class)->run();
    app(RoleSeeder::class)->run();

    $company = User::factory()->create(['type' => 'company', 'status' => 'active']);
    $company->assignRole('company');
    $employee = User::factory()->create([
        'type' => 'employee',
        'status' => 'active',
        'created_by' => $company->id,
    ]);
    $dashboardPermission = Permission::firstOrCreate([
        'name' => 'manage-dashboard',
        'guard_name' => 'web',
    ]);
    $employee->givePermissionTo($dashboardPermission);
    $type = AssetType::create([
        'name' => 'Laptop',
        'description' => 'Work laptops',
        'policy_text' => 'Keep the laptop secure and return it when requested.',
        'policy_checklist' => ['I checked the laptop condition.', 'I will keep it secure.'],
        'created_by' => $company->id,
    ]);
    $asset = Asset::create([
        'name' => 'Assigned laptop',
        'asset_type_id' => $type->id,
        'asset_code' => 'LAP-TEST-1',
        'status' => 'assigned',
        'condition' => 'good',
        'created_by' => $company->id,
    ]);
    $assignment = AssetAssignment::create([
        'asset_id' => $asset->id,
        'employee_id' => $employee->id,
        'checkout_date' => '2026-12-22',
        'checkout_condition' => 'good',
        'assigned_by' => $company->id,
        'policy_snapshot' => $type->policy_text,
        'checklist_snapshot' => $type->policy_checklist,
    ]);

    return [$company, $employee, $type, $asset, $assignment];
}

test('employee dashboard includes active assets and acceptance saves item-level acknowledgment', function () {
    [$company, $employee, $type, $asset, $assignment] = createAssetAssignmentForAcknowledgmentTest();
    $type->update([
        'policy_text' => 'Updated asset-type policy.',
        'policy_checklist' => ['Updated checklist item.'],
    ]);

    $this->actingAs($employee)
        ->get(route('dashboard'))
        ->assertOk()
        ->assertInertia(fn (Assert $page) => $page
            ->component('employee-dashboard')
            ->where('dashboardData.employeeAssets.0.id', $assignment->id)
            ->where('dashboardData.employeeAssets.0.asset.name', 'Assigned laptop')
            ->where('dashboardData.employeeAssets.0.policy', 'Keep the laptop secure and return it when requested.')
            ->where('dashboardData.employeeAssets.0.checklist.1', 'I will keep it secure.'));

    $this->post(route('hr.asset-assignments.acknowledge', $assignment), [
        'accepted_policy' => true,
        'checklist_acknowledgments' => [0, 1],
    ])->assertRedirect()->assertSessionHas('success');

    $assignment->refresh();
    expect($assignment->is_acknowledged)->toBeTrue()
        ->and($assignment->acknowledged_at)->not->toBeNull()
        ->and($assignment->received_by)->toBe($employee->id)
        ->and($assignment->checklist_acknowledgments)->toHaveCount(2);
});

test('asset acceptance requires every item and cannot acknowledge another employee asset', function () {
    [$company, $employee, $type, $asset, $assignment] = createAssetAssignmentForAcknowledgmentTest();

    $this->actingAs($employee)
        ->post(route('hr.asset-assignments.acknowledge', $assignment), [
            'accepted_policy' => true,
            'checklist_acknowledgments' => [0],
        ])
        ->assertSessionHasErrors('checklist_acknowledgments');

    $otherEmployee = User::factory()->create([
        'type' => 'employee',
        'status' => 'active',
        'created_by' => $company->id,
    ]);

    $this->actingAs($otherEmployee)
        ->post(route('hr.asset-assignments.acknowledge', $assignment), [
            'accepted_policy' => true,
            'checklist_acknowledgments' => [0, 1],
        ])
        ->assertNotFound();

    expect($assignment->fresh()->is_acknowledged)->toBeFalse();
});
