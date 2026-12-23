<?php

namespace Database\Seeders;

use App\Models\Asset;
use App\Models\AssetAssignment;
use App\Models\AssetType;
use App\Models\Employee;
use App\Models\User;
use Carbon\Carbon;
use Illuminate\Database\Seeder;
use Illuminate\Support\Facades\DB;
use RuntimeException;

class AssetApprovalDemoSeeder extends Seeder
{
    public function run(): void
    {
        if (app()->environment('production') && ! filter_var(env('ASSET_APPROVAL_DEMO_ENABLED', false), FILTER_VALIDATE_BOOLEAN)) {
            throw new RuntimeException('Set ASSET_APPROVAL_DEMO_ENABLED=true explicitly before running this demo seeder in production.');
        }

        $employeeId = filter_var(env('ASSET_APPROVAL_DEMO_EMPLOYEE_ID'), FILTER_VALIDATE_INT);
        if (! $employeeId) {
            throw new RuntimeException('Set ASSET_APPROVAL_DEMO_EMPLOYEE_ID to a dedicated UAT test employee ID.');
        }

        $employee = User::whereKey($employeeId)->where('type', 'employee')->first();
        $profile = $employee
            ? Employee::where('user_id', $employee->id)->whereIn('employee_status', ['active', 'probation'])->first()
            : null;
        $company = $employee ? User::whereKey($employee->created_by)->where('type', 'company')->first() : null;

        if (! $employee || ! $profile || ! $company) {
            throw new RuntimeException('The selected user must be an active or probationary employee belonging to a company.');
        }

        auth()->login($company);

        $demoDate = Carbon::today()->format('Ymd');
        $typeName = 'DEMO ONLY - Asset Approval '.$employee->id.' '.$demoDate;
        $assetCode = 'DEMO-ACK-'.$employee->id.'-'.$demoDate;
        if (AssetType::where('name', $typeName)->where('created_by', $company->id)->exists()
            || Asset::where('asset_code', $assetCode)->where('created_by', $company->id)->exists()) {
            throw new RuntimeException('An asset approval demo already exists for this employee today; refusing to duplicate it.');
        }

        $policy = 'TEST DATA ONLY: Review this sample asset policy in UAT. This assignment is for demonstrating employee acknowledgment and is not a real company asset.';
        $checklist = [
            'I reviewed the sample asset details and recorded condition.',
            'I agree to follow the sample asset use and return policy.',
        ];

        $result = DB::transaction(function () use ($company, $employee, $demoDate, $typeName, $assetCode, $policy, $checklist) {
            $type = AssetType::create([
                'name' => $typeName,
                'description' => 'TEST DATA ONLY: Asset type for demonstrating employee policy acknowledgment in UAT.',
                'policy_text' => $policy,
                'policy_checklist' => $checklist,
                'created_by' => $company->id,
            ]);

            $asset = Asset::create([
                'name' => 'DEMO ONLY - Sample Laptop for Policy Review',
                'asset_type_id' => $type->id,
                'serial_number' => 'UAT-ACK-'.$employee->id.'-'.$demoDate,
                'asset_code' => $assetCode,
                'status' => 'assigned',
                'condition' => 'good',
                'description' => 'TEST DATA ONLY: Sample asset assignment awaiting employee policy acknowledgment.',
                'location' => 'UAT Demo',
                'created_by' => $company->id,
            ]);

            $assignment = AssetAssignment::create([
                'asset_id' => $asset->id,
                'employee_id' => $employee->id,
                'checkout_date' => Carbon::today()->toDateString(),
                'checkout_condition' => 'good',
                'notes' => 'TEST DATA ONLY: Accept the asset policy and every checklist item in My Assigned Assets.',
                'is_acknowledged' => false,
                'assigned_by' => $company->id,
                'policy_snapshot' => $policy,
                'checklist_snapshot' => $checklist,
                'checklist_acknowledgments' => null,
            ]);

            return [
                'employee_id' => $employee->id,
                'asset_id' => $asset->id,
                'asset_assignment_id' => $assignment->id,
                'asset_code' => $asset->asset_code,
                'is_acknowledged' => $assignment->is_acknowledged,
            ];
        });

        if ($this->command) {
            $this->command->info('Sample asset assigned to the selected employee and left awaiting acknowledgment.');
            $this->command->table(
                ['Field', 'Value'],
                collect($result)->map(fn ($value, $key) => [$key, $value])->values()->all()
            );
            $this->command->warn('This is UAT-only test data. Review and accept it from the employee My Assigned Assets page.');
        }
    }
}
