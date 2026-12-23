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

test('employee My Assets page lists the assigned asset and acceptance saves item-level acknowledgment', function () {
    [$company, $employee, $type, $asset, $assignment] = createAssetAssignmentForAcknowledgmentTest();
    $type->update([
        'policy_text' => 'Updated asset-type policy.',
        'policy_checklist' => ['Updated checklist item.'],
    ]);

    $this->actingAs($employee)
        ->get(route('hr.my-assets.index'))
        ->assertOk()
        ->assertInertia(fn (Assert $page) => $page
            ->component('hr/my-assets')
            ->where('assignments.data.0.id', $assignment->id)
            ->where('assignments.data.0.asset.name', 'Assigned laptop')
            ->where('assignments.data.0.policy', 'Keep the laptop secure and return it when requested.')
            ->where('assignments.data.0.checklist.1', 'I will keep it secure.')
            ->where('statusCounts.awaiting_acceptance', 1));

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

test('My Assets only lists the signed-in employee active assignments', function () {
    [$company, $employee, $type, $asset, $assignment] = createAssetAssignmentForAcknowledgmentTest();
    $otherEmployee = User::factory()->create([
        'type' => 'employee',
        'status' => 'active',
        'created_by' => $company->id,
    ]);
    $otherAsset = Asset::create([
        'name' => 'Another employee laptop',
        'asset_type_id' => $type->id,
        'asset_code' => 'LAP-TEST-OTHER',
        'status' => 'assigned',
        'condition' => 'good',
        'created_by' => $company->id,
    ]);
    AssetAssignment::create([
        'asset_id' => $otherAsset->id,
        'employee_id' => $otherEmployee->id,
        'checkout_date' => '2026-12-22',
        'checkout_condition' => 'good',
        'assigned_by' => $company->id,
        'policy_snapshot' => $type->policy_text,
        'checklist_snapshot' => $type->policy_checklist,
    ]);
    $returnedAsset = Asset::create([
        'name' => 'Returned laptop',
        'asset_type_id' => $type->id,
        'asset_code' => 'LAP-TEST-RETURNED',
        'status' => 'available',
        'condition' => 'good',
        'created_by' => $company->id,
    ]);
    AssetAssignment::create([
        'asset_id' => $returnedAsset->id,
        'employee_id' => $employee->id,
        'checkout_date' => '2026-12-20',
        'checkin_date' => '2026-12-22',
        'checkout_condition' => 'good',
        'assigned_by' => $company->id,
    ]);

    $this->actingAs($employee)
        ->get(route('hr.my-assets.index'))
        ->assertOk()
        ->assertInertia(fn (Assert $page) => $page
            ->component('hr/my-assets')
            ->has('assignments.data', 1)
            ->where('assignments.data.0.id', $assignment->id));

    $this->actingAs($company)
        ->get(route('hr.my-assets.index'))
        ->assertNotFound();
});

test('My Assets filters assignments by acceptance status', function () {
    [$company, $employee, $type, $asset, $assignment] = createAssetAssignmentForAcknowledgmentTest();
    $assignment->update(['is_acknowledged' => true]);

    $this->actingAs($employee)
        ->get(route('hr.my-assets.index', ['status' => 'awaiting_acceptance']))
        ->assertOk()
        ->assertInertia(fn (Assert $page) => $page
            ->has('assignments.data', 0)
            ->where('statusCounts.all', 1)
            ->where('statusCounts.awaiting_acceptance', 0)
            ->where('statusCounts.acknowledged', 1));

    $this->get(route('hr.my-assets.index', ['status' => 'acknowledged']))
        ->assertOk()
        ->assertInertia(fn (Assert $page) => $page
            ->has('assignments.data', 1)
            ->where('assignments.data.0.id', $assignment->id));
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
