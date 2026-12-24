<?php

use App\Models\Employee;
use App\Models\LeaveApplication;
use App\Models\LeavePolicy;
use App\Models\LeaveType;
use App\Models\LeaveWorkflowSetting;
use App\Models\Permission;
use App\Models\User;
use App\Services\LeaveWorkflowNotifier;
use App\Services\LeaveWorkflowService;
use Illuminate\Http\Client\Request;
use Illuminate\Support\Facades\DB;
use Illuminate\Support\Facades\Http;
use Illuminate\Validation\ValidationException;
use Spatie\Permission\Models\Role;

function createLeaveWorkflowFixture(): array
{
    $company = User::factory()->create(['type' => 'company']);
    $employee = User::factory()->create(['type' => 'employee', 'created_by' => $company->id]);
    $departmentApprover = User::factory()->create(['type' => 'employee', 'created_by' => $company->id]);
    $hrApproverOne = User::factory()->create(['type' => 'company', 'created_by' => $company->id]);
    $hrApproverTwo = User::factory()->create(['type' => 'company', 'created_by' => $company->id]);
    $leaveType = LeaveType::create([
        'name' => 'Annual Leave',
        'max_days_per_year' => 20,
        'created_by' => $company->id,
    ]);
    $policy = LeavePolicy::create([
        'name' => 'Annual Leave Policy',
        'leave_type_id' => $leaveType->id,
        'created_by' => $company->id,
    ]);
    $application = LeaveApplication::create([
        'employee_id' => $employee->id,
        'leave_type_id' => $leaveType->id,
        'leave_policy_id' => $policy->id,
        'start_date' => '2027-01-11',
        'end_date' => '2027-01-12',
        'total_days' => 2,
        'reason' => 'Personal leave',
        'status' => 'pending',
        'created_by' => $company->id,
    ]);

    return [$application, $departmentApprover, $hrApproverOne, $hrApproverTwo];
}

test('HR cannot decide before the department approver, and one HR approver can finalize', function () {
    [$application, $departmentApprover, $hrApproverOne, $hrApproverTwo] = createLeaveWorkflowFixture();
    $workflow = app(LeaveWorkflowService::class);
    $workflow->createApprovals($application, $departmentApprover->id, [$hrApproverOne->id, $hrApproverTwo->id]);

    expect($workflow->currentStage($application))->toBe('department')
        ->and(fn () => $workflow->decide($application, $hrApproverOne, 'approved', null))
        ->toThrow(ValidationException::class);

    expect($workflow->currentStage($application))->toBe('department');
    expect($workflow->decide($application, $departmentApprover, 'approved', 'Recommended'))
        ->toBe('hr_pending')
        ->and($workflow->currentStage($application))->toBe('hr');

    expect($workflow->decide($application, $hrApproverTwo, 'approved', 'Approved'))
        ->toBe('approved')
        ->and($application->fresh()->status)->toBe('approved')
        ->and($application->approvals()->where('approver_id', $hrApproverOne->id)->value('status'))->toBe('skipped');
});

test('Twilio alerts use the employee phone and keep the auth token encrypted at rest', function () {
    [$application] = createLeaveWorkflowFixture();
    $employee = User::findOrFail($application->employee_id);
    Employee::create([
        'employee_id' => 'LEAVE-TEST-1',
        'user_id' => $employee->id,
        'created_by' => $application->created_by,
        'employee_status' => 'active',
        'phone' => '+15551234567',
    ]);
    $settings = LeaveWorkflowSetting::create([
        'company_id' => $application->created_by,
        'email_notifications_enabled' => false,
        'sms_notifications_enabled' => true,
        'twilio_account_sid' => 'AC1234567890',
        'twilio_auth_token' => 'sensitive-twilio-token',
        'twilio_from_number' => '+15557654321',
    ]);

    Http::fake([
        'api.twilio.com/*' => Http::response(['sid' => 'SM1234567890'], 201),
    ]);

    $failures = app(LeaveWorkflowNotifier::class)->notify(
        $application,
        [$employee],
        'Pending',
        $settings,
        'New Leave Request'
    );

    expect($failures)->toBe([])
        ->and(DB::table('leave_workflow_settings')->where('company_id', $application->created_by)->value('twilio_auth_token'))
        ->not->toBe('sensitive-twilio-token');

    Http::assertSent(fn (Request $request) => str_contains($request->url(), 'AC1234567890/Messages.json')
        && $request['To'] === '+15551234567'
        && $request['From'] === '+15557654321');
});

test('invalid Twilio settings do not flash the auth token back into the session', function () {
    [$application] = createLeaveWorkflowFixture();
    $company = User::findOrFail($application->created_by);
    $company->assignRole(Role::firstOrCreate(['name' => 'company', 'guard_name' => 'web']));
    $company->givePermissionTo(Permission::firstOrCreate([
        'name' => 'manage-leave-policies',
        'guard_name' => 'web',
    ]));

    $this->actingAs($company)
        ->put(route('hr.leave-workflow-settings.update'), [
            'hr_approver_ids' => [],
            'email_notifications_enabled' => true,
            'sms_notifications_enabled' => false,
            'twilio_auth_token' => 'sensitive-twilio-token',
        ])
        ->assertRedirect()
        ->assertSessionHasErrors('hr_approver_ids');

    expect(session('_old_input.twilio_auth_token'))->not->toBe('sensitive-twilio-token');
});

test('workflow settings are stored and read under the company scope for all company users', function () {
    $company = User::factory()->create(['type' => 'company']);
    $hr = User::factory()->create(['type' => 'company', 'created_by' => $company->id]);

    $company->assignRole(Role::firstOrCreate(['name' => 'company', 'guard_name' => 'web']));
    $hr->assignRole(Role::firstOrCreate(['name' => 'hr', 'guard_name' => 'web']));

    $manageLeavePolicies = Permission::firstOrCreate(['name' => 'manage-leave-policies', 'guard_name' => 'web']);
    $approveLeaveApplications = Permission::firstOrCreate(['name' => 'approve-leave-applications', 'guard_name' => 'web']);
    $company->givePermissionTo($manageLeavePolicies);
    $hr->givePermissionTo([$manageLeavePolicies, $approveLeaveApplications]);

    $payload = [
        'hr_approver_ids' => [$hr->id],
        'email_notifications_enabled' => true,
        'sms_notifications_enabled' => false,
    ];

    $this->actingAs($company)
        ->put(route('hr.leave-workflow-settings.update'), $payload)
        ->assertRedirect();

    expect(LeaveWorkflowSetting::where('company_id', $company->id)->first()?->hr_approver_ids)->toBe([$hr->id])
        ->and(LeaveWorkflowSetting::where('company_id', $hr->id)->exists())->toBeFalse();

    $this->actingAs($hr)
        ->get(route('hr.leave-workflow-settings.index'))
        ->assertInertia(fn ($page) => $page
            ->where('settings.hr_approver_ids', [$hr->id])
            ->where('settings.email_notifications_enabled', true));
});
