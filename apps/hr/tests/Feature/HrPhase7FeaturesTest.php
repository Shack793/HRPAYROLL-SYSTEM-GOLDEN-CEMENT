<?php

use App\Models\Complaint;
use App\Models\AttendanceFaceVerification;
use App\Models\AttendancePolicy;
use App\Models\AttendanceRecord;
use App\Models\Employee;
use App\Models\EmployeeGoal;
use App\Models\GoalType;
use App\Models\HrType;
use App\Models\PayrollEntry;
use App\Models\PayrollRun;
use App\Models\Payslip;
use App\Models\Resignation;
use App\Models\Shift;
use App\Models\Setting;
use App\Models\User;
use App\Models\VisitorLog;
use App\Services\WorkAreaNetwork;
use Database\Seeders\PermissionSeeder;
use Database\Seeders\RoleSeeder;

function phase7Company(): User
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

function phase7User(User $company, string $type): User
{
    $user = User::factory()->create([
        'type' => $type,
        'status' => 'active',
        'created_by' => $company->id,
    ]);
    $user->assignRole($type);

    return $user;
}

test('clock-in creates a today attendance record for the employee', function () {
    $company = phase7Company();
    $employee = phase7User($company, 'employee');

    $shift = Shift::create([
        'name' => 'Test shift',
        'start_time' => '08:00:00',
        'end_time' => '17:00:00',
        'status' => 'active',
        'created_by' => $company->id,
    ]);
    $policy = AttendancePolicy::create([
        'name' => 'Test policy',
        'status' => 'active',
        'created_by' => $company->id,
    ]);
    Employee::create([
        'user_id' => $employee->id,
        'employee_id' => 'ATT-TEST-'.$employee->id,
        'shift_id' => $shift->id,
        'attendance_policy_id' => $policy->id,
        'created_by' => $company->id,
    ]);

    $installedMarker = storage_path('installed');
    $createdInstalledMarker = ! file_exists($installedMarker);
    if ($createdInstalledMarker && file_put_contents($installedMarker, '') === false) {
        throw new RuntimeException('Unable to enable application settings for the attendance test.');
    }

    try {
        Setting::updateOrCreate(
            ['user_id' => $company->id, 'key' => 'working_days'],
            ['value' => json_encode(range(0, 6))]
        );

        $this->actingAs($employee)
            ->withSession([
                'attendance_face_verified' => [
                    'user_id' => $employee->id,
                    'action' => 'clock-in',
                    'verification_id' => 0,
                    'expires_at' => now()->addMinute()->timestamp,
                ],
            ])
            ->post(route('hr.attendance.clock-in'), ['employee_id' => $employee->id])
            ->assertSessionHas('success');

        $record = AttendanceRecord::where('employee_id', $employee->id)
            ->whereDate('date', now()->toDateString())
            ->firstOrFail();

        expect($record->clock_in)->not->toBeNull()
            ->and($record->clock_out)->toBeNull()
            ->and($record->status)->toBe('present')
            ->and($record->shift_id)->toBe($shift->id)
            ->and($record->attendance_policy_id)->toBe($policy->id);
    } finally {
        if ($createdInstalledMarker && file_exists($installedMarker)) {
            unlink($installedMarker);
        }
    }
});

test('the role matrix grants tickets and own visitors while keeping visitor logs administrative', function () {
    $company = phase7Company();
    $hr = phase7User($company, 'hr');
    $manager = phase7User($company, 'manager');
    $receptionist = phase7User($company, 'receptionist');
    $employee = phase7User($company, 'employee');

    expect($company->can('manage-visitors'))->toBeTrue()
        ->and($company->can('manage-hr-types'))->toBeTrue()
        ->and($company->can('reverse-payroll-runs'))->toBeTrue()
        ->and($company->can('manage-own-tickets'))->toBeFalse();

    expect($hr->can('manage-visitors'))->toBeTrue()
        ->and($hr->can('manage-hr-types'))->toBeTrue()
        ->and($hr->can('reverse-payroll-runs'))->toBeTrue()
        ->and($hr->can('manage-own-tickets'))->toBeTrue()
        ->and($hr->can('manage-own-visitors'))->toBeTrue()
        ->and($hr->can('manage-employee-goals'))->toBeTrue()
        ->and($hr->can('edit-employee-goals'))->toBeTrue();

    expect($manager->can('manage-visitors'))->toBeFalse()
        ->and($manager->can('manage-hr-types'))->toBeTrue()
        ->and($manager->can('reverse-payroll-runs'))->toBeTrue()
        ->and($manager->can('manage-own-tickets'))->toBeTrue()
        ->and($manager->can('manage-own-visitors'))->toBeTrue();

    expect($receptionist->can('manage-visitors'))->toBeTrue()
        ->and($receptionist->can('manage-hr-types'))->toBeFalse()
        ->and($receptionist->can('reverse-payroll-runs'))->toBeFalse()
        ->and($receptionist->can('manage-own-tickets'))->toBeTrue()
        ->and($receptionist->can('manage-own-visitors'))->toBeTrue();

    expect($employee->can('manage-visitors'))->toBeFalse()
        ->and($employee->can('manage-hr-types'))->toBeFalse()
        ->and($employee->can('reverse-payroll-runs'))->toBeFalse()
        ->and($employee->can('manage-own-tickets'))->toBeTrue()
        ->and($employee->can('manage-own-visitors'))->toBeTrue()
        ->and($employee->can('manage-employee-goals'))->toBeFalse()
        ->and($employee->can('edit-employee-goals'))->toBeFalse();
});

test('an employee can be allowed to clock in from any network', function () {
    $company = phase7Company();
    $employee = phase7User($company, 'employee');
    $employee->forceFill(['face_any_network' => true])->save();

    expect(WorkAreaNetwork::allowedFrom(null, $employee->fresh()))->toBeTrue();
});

test('an any-network employee can use device biometrics when the allowlist is enabled', function () {
    $company = phase7Company();
    $employee = phase7User($company, 'employee');
    $employee->forceFill(['face_any_network' => true])->save();

    $installedMarker = storage_path('installed');
    $createdInstalledMarker = ! file_exists($installedMarker);
    if ($createdInstalledMarker && file_put_contents($installedMarker, '') === false) {
        throw new RuntimeException('Unable to enable application settings for the network test.');
    }

    try {
        Setting::updateOrCreate(
            ['user_id' => $company->id, 'key' => 'ipRestrictionEnabled'],
            ['value' => '1']
        );

        expect(WorkAreaNetwork::isEnabled())->toBeTrue();

        $this->actingAs($employee)
            ->withServerVariables(['REMOTE_ADDR' => '203.0.113.42'])
            ->postJson(route('hr.attendance.webauthn.assertion-options'), ['action' => 'clock-in'])
            ->assertStatus(409);

        $record = AttendanceRecord::create([
            'employee_id' => $employee->id,
            'date' => now()->toDateString(),
            'clock_in' => '08:00:00',
            'status' => 'present',
            'created_by' => $company->id,
        ]);

        $this->actingAs($employee)
            ->withServerVariables(['REMOTE_ADDR' => '203.0.113.42'])
            ->withSession([
                'attendance_webauthn_verified' => [
                    'user_id' => $employee->id,
                    'action' => 'clock-out',
                    'expires_at' => now()->addMinute()->timestamp,
                ],
            ])
            ->post(route('hr.attendance.clock-out'), ['employee_id' => $employee->id])
            ->assertSessionHas('success');

        expect($record->fresh()->clock_out)->not->toBeNull();
    } finally {
        if ($createdInstalledMarker && file_exists($installedMarker)) {
            unlink($installedMarker);
        }
    }
});

test('clock-out face verification is attached to the attendance record', function () {
    $company = phase7Company();
    $employee = phase7User($company, 'employee');

    $record = AttendanceRecord::create([
        'employee_id' => $employee->id,
        'date' => now()->toDateString(),
        'clock_in' => '08:00:00',
        'status' => 'present',
        'created_by' => $company->id,
    ]);

    $verification = AttendanceFaceVerification::create([
        'user_id' => $employee->id,
        'action' => 'clock-out',
        'image_path' => 'face/verifications/test.jpg',
        'distance' => 0.1,
        'matched' => true,
        'ip_address' => '203.0.113.42',
        'created_by' => $company->id,
    ]);

    $this->actingAs($employee)
        ->withSession([
            'attendance_face_verified' => [
                'user_id' => $employee->id,
                'action' => 'clock-out',
                'verification_id' => $verification->id,
                'expires_at' => now()->addMinute()->timestamp,
            ],
        ])
        ->post(route('hr.attendance.clock-out'), ['employee_id' => $employee->id])
        ->assertSessionHas('success');

    expect($record->fresh()->clock_out)->not->toBeNull()
        ->and($verification->fresh()->attendance_record_id)->toBe($record->id);
});

test('only HR officers and administrators can update employee goal progress', function () {
    $company = phase7Company();
    $hr = phase7User($company, 'hr');
    $manager = phase7User($company, 'manager');
    $employee = phase7User($company, 'employee');

    $goalType = GoalType::create([
        'name' => 'Delivery',
        'status' => 'active',
        'created_by' => $company->id,
    ]);
    $goal = EmployeeGoal::create([
        'employee_id' => $employee->id,
        'goal_type_id' => $goalType->id,
        'title' => 'Ship the quarterly order',
        'start_date' => now()->toDateString(),
        'end_date' => now()->addMonth()->toDateString(),
        'progress' => 0,
        'status' => 'not_started',
        'created_by' => $company->id,
    ]);

    $this->actingAs($manager)
        ->put(route('hr.performance.employee-goals.update-progress', $goal), ['progress' => 40])
        ->assertRedirect()
        ->assertSessionHas('error');

    expect($goal->fresh()->progress)->toBe(0);

    $this->actingAs($hr)
        ->put(route('hr.performance.employee-goals.update-progress', $goal), ['progress' => 40])
        ->assertRedirect()
        ->assertSessionHas('success');

    expect($goal->fresh()->progress)->toBe(40);
});

test('the self-service and administration routes enforce the role matrix', function () {
    $company = phase7Company();
    $hr = phase7User($company, 'hr');
    $manager = phase7User($company, 'manager');
    $receptionist = phase7User($company, 'receptionist');
    $employee = phase7User($company, 'employee');

    $this->actingAs($employee)->get(route('hr.my-tickets.index'))->assertOk();
    $this->actingAs($employee)->get(route('hr.my-performance'))->assertOk();
    $this->actingAs($employee)->get(route('hr.performance.employee-goals.index'))->assertForbidden();
    $this->actingAs($employee)->get(route('hr.my-visitors.index'))->assertOk();
    $this->actingAs($employee)->get(route('hr.visitor-logs.index'))->assertForbidden();
    $this->actingAs($employee)->get(route('hr.hr-types.index'))->assertForbidden();

    $this->actingAs($manager)->get(route('hr.my-tickets.index'))->assertOk();
    $this->actingAs($manager)->get(route('hr.visitor-logs.index'))->assertForbidden();
    $this->actingAs($manager)->get(route('hr.hr-types.index'))->assertOk();

    $this->actingAs($receptionist)->get(route('hr.my-tickets.index'))->assertOk();
    $this->actingAs($receptionist)->get(route('hr.visitor-logs.index'))->assertOk();
    $this->actingAs($receptionist)->get(route('hr.hr-types.index'))->assertForbidden();

    $this->actingAs($company)->get(route('hr.my-tickets.index'))->assertForbidden();
    $this->actingAs($company)->get(route('hr.visitor-logs.index'))->assertOk();
    $this->actingAs($company)->get(route('hr.hr-types.index'))->assertOk();

    $this->actingAs($hr)->get(route('hr.my-tickets.index'))->assertOk();
    $this->actingAs($hr)->get(route('hr.visitor-logs.index'))->assertOk();
    $this->actingAs($hr)->get(route('hr.hr-types.index'))->assertOk();
});

test('my visitors only lists records hosted by the signed-in employee', function () {
    $company = phase7Company();
    $employee = phase7User($company, 'employee');
    $otherEmployee = phase7User($company, 'employee');

    VisitorLog::create([
        'host_user_id' => $employee->id,
        'logged_by' => $employee->id,
        'visitor_name' => 'Alice Visitor',
        'purpose' => 'Interview',
        'check_in_at' => now(),
        'status' => 'checked_in',
        'created_by' => $company->id,
    ]);

    VisitorLog::create([
        'host_user_id' => $otherEmployee->id,
        'logged_by' => $otherEmployee->id,
        'visitor_name' => 'Bob Visitor',
        'purpose' => 'Meeting',
        'check_in_at' => now(),
        'status' => 'checked_in',
        'created_by' => $company->id,
    ]);

    $this->actingAs($employee)
        ->get(route('hr.my-visitors.index'))
        ->assertInertia(fn ($page) => $page
            ->component('hr/visitors/my-visitors')
            ->has('visitorLogs.data', 1)
            ->where('visitorLogs.data.0.visitor_name', 'Alice Visitor'));
});

test('my tickets only lists the employee own tickets and stores configured complaint types', function () {
    $company = phase7Company();
    $employee = phase7User($company, 'employee');
    $otherEmployee = phase7User($company, 'employee');
    $hr = phase7User($company, 'hr');

    $complaintType = HrType::create([
        'category' => 'complaint',
        'name' => 'Workplace Harassment',
        'status' => 'active',
        'created_by' => $company->id,
    ]);

    Complaint::create([
        'employee_id' => $employee->id,
        'complaint_type' => 'Workplace Harassment',
        'subject' => 'My own ticket',
        'complaint_date' => now()->toDateString(),
        'status' => 'submitted',
        'created_by' => $company->id,
    ]);

    Complaint::create([
        'employee_id' => $otherEmployee->id,
        'complaint_type' => 'Workplace Harassment',
        'subject' => 'Someone else ticket',
        'complaint_date' => now()->toDateString(),
        'status' => 'submitted',
        'created_by' => $company->id,
    ]);

    $this->actingAs($employee)
        ->get(route('hr.my-tickets.index'))
        ->assertInertia(fn ($page) => $page
            ->component('hr/my-tickets')
            ->has('tickets.data', 1)
            ->where('tickets.data.0.subject', 'My own ticket')
            ->has('complaintTypeConfigs', 1));

    $this->actingAs($employee)
        ->post(route('hr.my-tickets.store'), [
            'complaint_type_id' => $complaintType->id,
            'subject' => 'New privacy ticket',
            'complaint_date' => now()->toDateString(),
            'description' => 'Please investigate.',
            'is_anonymous' => true,
        ])
        ->assertRedirect();

    $ticket = Complaint::where('subject', 'New privacy ticket')->firstOrFail();

    expect($ticket->employee_id)->toBe($employee->id)
        ->and($ticket->complaint_type_id)->toBe($complaintType->id)
        ->and($ticket->complaint_type)->toBe('Workplace Harassment')
        ->and($ticket->is_anonymous)->toBeTrue()
        ->and($ticket->status)->toBe('submitted')
        ->and($ticket->assigned_to)->toBe($hr->id);
});

test('my tickets can optionally be filed against another employee in the same company', function () {
    $company = phase7Company();
    $employee = phase7User($company, 'employee');
    $otherEmployee = phase7User($company, 'employee');
    $hr = phase7User($company, 'hr');

    $otherCompany = User::factory()->create(['type' => 'company', 'status' => 'active']);
    $outsider = User::factory()->create([
        'type' => 'employee',
        'status' => 'active',
        'created_by' => $otherCompany->id,
    ]);

    $complaintType = HrType::create([
        'category' => 'complaint',
        'name' => 'Misconduct',
        'status' => 'active',
        'created_by' => $company->id,
    ]);

    $this->actingAs($employee)
        ->get(route('hr.my-tickets.index'))
        ->assertInertia(fn ($page) => $page
            ->component('hr/my-tickets')
            ->has('againstEmployees', 2)
            ->where('againstEmployees.0.id', $otherEmployee->id)
            ->where('againstEmployees.1.id', $hr->id));

    $this->actingAs($employee)
        ->post(route('hr.my-tickets.store'), [
            'against_employee_id' => $otherEmployee->id,
            'complaint_type_id' => $complaintType->id,
            'subject' => 'Ticket against colleague',
            'complaint_date' => now()->toDateString(),
            'description' => 'Details of the issue.',
        ])
        ->assertRedirect();

    $ticket = Complaint::where('subject', 'Ticket against colleague')->firstOrFail();
    expect($ticket->against_employee_id)->toBe($otherEmployee->id);

    $this->actingAs($employee)
        ->post(route('hr.my-tickets.store'), [
            'against_employee_id' => $employee->id,
            'complaint_type_id' => $complaintType->id,
            'subject' => 'Ticket against self',
            'complaint_date' => now()->toDateString(),
        ])
        ->assertSessionHasErrors('against_employee_id');

    $this->actingAs($employee)
        ->post(route('hr.my-tickets.store'), [
            'against_employee_id' => $outsider->id,
            'complaint_type_id' => $complaintType->id,
            'subject' => 'Ticket against outsider',
            'complaint_date' => now()->toDateString(),
        ])
        ->assertSessionHasErrors('against_employee_id');

    $this->actingAs($employee)
        ->post(route('hr.my-tickets.store'), [
            'complaint_type_id' => $complaintType->id,
            'subject' => 'Ticket without against',
            'complaint_date' => now()->toDateString(),
        ])
        ->assertRedirect();

    expect(Complaint::where('subject', 'Ticket without against')->firstOrFail()->against_employee_id)->toBeNull();
});

test('employees can submit and view only their own resignations while HR sees all', function () {
    $company = phase7Company();
    $employee = phase7User($company, 'employee');
    $otherEmployee = phase7User($company, 'employee');
    $hr = phase7User($company, 'hr');

    Resignation::create([
        'employee_id' => $employee->id,
        'resignation_date' => now()->toDateString(),
        'reason' => 'Own resignation',
        'status' => 'pending',
        'created_by' => $employee->id,
    ]);

    Resignation::create([
        'employee_id' => $otherEmployee->id,
        'resignation_date' => now()->toDateString(),
        'reason' => 'Other resignation',
        'status' => 'pending',
        'created_by' => $company->id,
    ]);

    $this->actingAs($employee)
        ->get(route('hr.resignations.index'))
        ->assertOk()
        ->assertInertia(fn ($page) => $page
            ->component('hr/resignations/index')
            ->where('selfServiceOnly', true)
            ->has('resignations.data', 1)
            ->where('resignations.data.0.employee_id', $employee->id));

    $this->actingAs($employee)
        ->post(route('hr.resignations.store'), [
            'employee_id' => $otherEmployee->id,
            'resignation_date' => now()->toDateString(),
            'reason' => 'Submitted by employee',
            'description' => 'Personal reasons.',
        ])
        ->assertRedirect();

    $created = Resignation::where('reason', 'Submitted by employee')->firstOrFail();
    expect($created->employee_id)->toBe($employee->id)
        ->and($created->created_by)->toBe($employee->id)
        ->and($created->status)->toBe('pending');

    $this->actingAs($employee)
        ->put(route('hr.resignations.update', $created), [
            'employee_id' => $employee->id,
            'resignation_date' => now()->toDateString(),
            'last_working_day' => now()->addMonth()->toDateString(),
        ])
        ->assertForbidden();

    $this->actingAs($employee)
        ->delete(route('hr.resignations.destroy', $created))
        ->assertForbidden();

    $this->actingAs($hr)
        ->get(route('hr.resignations.index'))
        ->assertOk()
        ->assertInertia(fn ($page) => $page
            ->component('hr/resignations/index')
            ->where('selfServiceOnly', false)
            ->has('resignations.data', 3));

    $this->actingAs($hr)
        ->put(route('hr.resignations.change-status', $created), [
            'status' => 'approved',
        ])
        ->assertRedirect();

    expect($created->fresh()->status)->toBe('approved');
});

test('hr types can be configured, toggled, and are protected while in use', function () {
    $company = phase7Company();
    $employee = phase7User($company, 'employee');

    $this->actingAs($company)
        ->post(route('hr.hr-types.store'), [
            'category' => 'warning',
            'name' => 'Safety Violation',
            'description' => 'Workplace safety breach',
            'status' => 'active',
        ])
        ->assertRedirect();

    $warningType = HrType::where('category', 'warning')
        ->where('name', 'Safety Violation')
        ->firstOrFail();

    $this->actingAs($company)
        ->post(route('hr.hr-types.store'), [
            'category' => 'warning',
            'name' => 'Safety Violation',
            'status' => 'active',
        ])
        ->assertSessionHas('error');

    $this->actingAs($company)
        ->put(route('hr.hr-types.toggle-status', $warningType))
        ->assertRedirect();

    expect($warningType->fresh()->status)->toBe('inactive');

    $this->actingAs($company)
        ->post(route('hr.warnings.store'), [
            'employee_id' => $employee->id,
            'warning_by' => $company->id,
            'warning_type_id' => $warningType->id,
            'subject' => 'Missed safety briefing',
            'severity' => 'written',
            'warning_date' => now()->toDateString(),
        ])
        ->assertRedirect();

    $this->assertDatabaseHas('warnings', [
        'employee_id' => $employee->id,
        'warning_type_id' => $warningType->id,
        'warning_type' => 'Safety Violation',
    ]);

    $this->actingAs($company)
        ->delete(route('hr.hr-types.destroy', $warningType))
        ->assertSessionHas('error');

    $this->assertDatabaseHas('hr_types', ['id' => $warningType->id]);

    $complaintType = HrType::create([
        'category' => 'complaint',
        'name' => 'Unused Type',
        'status' => 'active',
        'created_by' => $company->id,
    ]);

    $this->actingAs($company)
        ->delete(route('hr.hr-types.destroy', $complaintType))
        ->assertRedirect();

    $this->assertDatabaseMissing('hr_types', ['id' => $complaintType->id]);
});

test('payroll reversal clears entries and payslips and returns the run to draft', function () {
    $company = phase7Company();
    $employee = phase7User($company, 'employee');

    foreach (['completed', 'processing'] as $status) {
        $run = PayrollRun::create([
            'title' => "Reversible {$status} run",
            'payroll_frequency' => 'monthly',
            'pay_period_start' => '2026-11-01',
            'pay_period_end' => '2026-11-30',
            'pay_date' => '2026-12-01',
            'total_gross_pay' => 1000,
            'total_deductions' => 100,
            'total_net_pay' => 900,
            'employee_count' => 1,
            'status' => $status,
            'created_by' => $company->id,
        ]);

        $entry = PayrollEntry::create([
            'payroll_run_id' => $run->id,
            'employee_id' => $employee->id,
            'basic_salary' => 1000,
            'gross_pay' => 1000,
            'total_deductions' => 100,
            'net_pay' => 900,
            'created_by' => $company->id,
        ]);

        Payslip::create([
            'payroll_entry_id' => $entry->id,
            'employee_id' => $employee->id,
            'payslip_number' => "PAY-{$status}",
            'pay_period_start' => '2026-11-01',
            'pay_period_end' => '2026-11-30',
            'pay_date' => '2026-12-01',
            'status' => 'generated',
            'created_by' => $company->id,
        ]);

        $this->actingAs($company)
            ->post(route('hr.payroll-runs.reverse', $run), [
                'reversal_reason' => "Reversing {$status} run for correction",
            ])
            ->assertRedirect();

        $run->refresh();

        expect($run->status)->toBe('draft')
            ->and((float) $run->total_gross_pay)->toBe(0.0)
            ->and((float) $run->total_deductions)->toBe(0.0)
            ->and((float) $run->total_net_pay)->toBe(0.0)
            ->and($run->employee_count)->toBe(0)
            ->and($run->reversed_by)->toBe($company->id)
            ->and($run->reversal_reason)->toBe("Reversing {$status} run for correction")
            ->and($run->reversed_at)->not->toBeNull();

        $this->assertDatabaseMissing('payroll_entries', ['payroll_run_id' => $run->id]);
        $this->assertDatabaseMissing('payslips', ['payroll_entry_id' => $entry->id]);
    }
});

test('payroll reversal rejects draft runs without deleting their entries', function () {
    $company = phase7Company();
    $employee = phase7User($company, 'employee');

    $run = PayrollRun::create([
        'title' => 'Draft run',
        'payroll_frequency' => 'monthly',
        'pay_period_start' => '2026-11-01',
        'pay_period_end' => '2026-11-30',
        'pay_date' => '2026-12-01',
        'status' => 'draft',
        'created_by' => $company->id,
    ]);

    $entry = PayrollEntry::create([
        'payroll_run_id' => $run->id,
        'employee_id' => $employee->id,
        'created_by' => $company->id,
    ]);

    $this->actingAs($company)
        ->post(route('hr.payroll-runs.reverse', $run), [
            'reversal_reason' => 'Should not be allowed',
        ])
        ->assertSessionHas('error');

    expect($run->fresh()->status)->toBe('draft');
    $this->assertDatabaseHas('payroll_entries', ['id' => $entry->id]);
});
