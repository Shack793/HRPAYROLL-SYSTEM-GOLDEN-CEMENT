<?php

use App\Models\Asset;
use App\Models\AssetAssignment;
use App\Models\AssetType;
use App\Models\Employee;
use App\Models\User;
use Database\Seeders\AssetApprovalDemoSeeder;

test('asset approval demo seeder creates one unacknowledged asset for the selected employee', function () {
    $company = User::factory()->create(['type' => 'company', 'status' => 'active']);
    $employee = User::factory()->create([
        'type' => 'employee',
        'status' => 'active',
        'created_by' => $company->id,
    ]);
    Employee::create([
        'user_id' => $employee->id,
        'employee_id' => 'ASSET-DEMO-'.$employee->id,
        'base_salary' => null,
        'employee_status' => 'active',
        'created_by' => $company->id,
    ]);

    $originalEnvironment = getenv('ASSET_APPROVAL_DEMO_EMPLOYEE_ID');
    putenv('ASSET_APPROVAL_DEMO_EMPLOYEE_ID='.$employee->id);
    $_ENV['ASSET_APPROVAL_DEMO_EMPLOYEE_ID'] = (string) $employee->id;
    $_SERVER['ASSET_APPROVAL_DEMO_EMPLOYEE_ID'] = (string) $employee->id;

    try {
        app(AssetApprovalDemoSeeder::class)->run();

        $asset = Asset::where('created_by', $company->id)->where('name', 'DEMO ONLY - Sample Laptop for Policy Review')->firstOrFail();
        $assignment = AssetAssignment::where('asset_id', $asset->id)->firstOrFail();
        $type = AssetType::findOrFail($asset->asset_type_id);

        expect($assignment->employee_id)->toBe($employee->id)
            ->and($assignment->is_acknowledged)->toBeFalse()
            ->and($assignment->received_by)->toBeNull()
            ->and($assignment->policy_snapshot)->toContain('TEST DATA ONLY')
            ->and($assignment->checklist_snapshot)->toHaveCount(2)
            ->and($type->policy_checklist)->toHaveCount(2)
            ->and(AssetAssignment::where('employee_id', '!=', $employee->id)->count())->toBe(0);

        expect(fn () => app(AssetApprovalDemoSeeder::class)->run())
            ->toThrow(RuntimeException::class, 'already exists');
    } finally {
        if ($originalEnvironment === false) {
            putenv('ASSET_APPROVAL_DEMO_EMPLOYEE_ID');
            unset($_ENV['ASSET_APPROVAL_DEMO_EMPLOYEE_ID'], $_SERVER['ASSET_APPROVAL_DEMO_EMPLOYEE_ID']);
        } else {
            putenv('ASSET_APPROVAL_DEMO_EMPLOYEE_ID='.$originalEnvironment);
            $_ENV['ASSET_APPROVAL_DEMO_EMPLOYEE_ID'] = $originalEnvironment;
            $_SERVER['ASSET_APPROVAL_DEMO_EMPLOYEE_ID'] = $originalEnvironment;
        }
    }
});
