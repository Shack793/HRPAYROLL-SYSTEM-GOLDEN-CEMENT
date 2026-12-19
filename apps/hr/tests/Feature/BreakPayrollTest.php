<?php

use App\Models\AttendanceBreak;
use App\Models\AttendanceRecord;
use App\Models\Employee;
use App\Models\EmployeeSalary;
use App\Models\PayrollEntry;
use App\Models\PayrollRun;
use App\Models\Setting;
use App\Models\Shift;
use App\Models\User;
use Database\Seeders\PermissionSeeder;
use Database\Seeders\RoleSeeder;

test('payroll deducts break time above the configured daily allowance', function () {
    app(PermissionSeeder::class)->run();
    app(RoleSeeder::class)->run();

    $company = User::factory()->create(['type' => 'company', 'status' => 'active']);
    $company->assignRole('company');
    $employee = User::factory()->create([
        'type' => 'employee',
        'status' => 'active',
        'created_by' => $company->id,
    ]);

    $shift = Shift::create([
        'name' => 'Break payroll test shift',
        'start_time' => '08:00:00',
        'end_time' => '17:00:00',
        'break_duration' => 60,
        'status' => 'active',
        'created_by' => $company->id,
    ]);

    Employee::create([
        'user_id' => $employee->id,
        'employee_id' => 'BREAK-PAYROLL-'.$employee->id,
        'shift_id' => $shift->id,
        'base_salary' => 240,
        'employee_status' => 'active',
        'created_by' => $company->id,
    ]);

    EmployeeSalary::create([
        'employee_id' => $employee->id,
        'basic_salary' => 240,
        'components' => [],
        'is_active' => true,
        'created_by' => $company->id,
    ]);

    $attendance = AttendanceRecord::create([
        'employee_id' => $employee->id,
        'shift_id' => $shift->id,
        'date' => '2026-11-02',
        'clock_in' => '08:00:00',
        'clock_out' => '17:00:00',
        'total_hours' => 7,
        'break_hours' => 2,
        'status' => 'present',
        'created_by' => $company->id,
    ]);

    foreach ([['10:00:00', '11:00:00'], ['13:00:00', '14:00:00']] as [$start, $end]) {
        AttendanceBreak::create([
            'attendance_record_id' => $attendance->id,
            'started_at' => "2026-11-02 {$start}",
            'resumed_at' => "2026-11-02 {$end}",
            'start_ip' => '192.0.2.10',
        ]);
    }

    $run = PayrollRun::create([
        'title' => 'Break deduction test',
        'payroll_frequency' => 'monthly',
        'pay_period_start' => '2026-11-02',
        'pay_period_end' => '2026-11-02',
        'pay_date' => '2026-11-30',
        'status' => 'draft',
        'created_by' => $company->id,
    ]);

    $installedMarker = storage_path('installed');
    $createdInstalledMarker = ! file_exists($installedMarker);
    if ($createdInstalledMarker && file_put_contents($installedMarker, '') === false) {
        throw new RuntimeException('Unable to enable application settings for the payroll test.');
    }

    try {
        Setting::updateOrCreate(
            ['user_id' => $company->id, 'key' => 'working_days'],
            ['value' => json_encode([1])]
        );
        Setting::updateOrCreate(
            ['user_id' => $company->id, 'key' => 'paidBreakAllowanceHours'],
            ['value' => '1']
        );
        Setting::updateOrCreate(
            ['user_id' => $company->id, 'key' => 'paidBreakVarianceMinutes'],
            ['value' => '15']
        );

        $this->actingAs($company);
        expect($run->processPayroll())->toBeTrue();

        $entry = PayrollEntry::where('payroll_run_id', $run->id)
            ->where('employee_id', $employee->id)
            ->firstOrFail();

        expect((float) $entry->break_allowance_hours)->toBe(1.0)
            ->and((int) $entry->break_variance_minutes)->toBe(15)
            ->and((float) $entry->break_overage_hours)->toBe(1.0)
            ->and((float) $entry->break_deductible_hours)->toBe(1.0)
            ->and((float) $entry->break_deduction_amount)->toBe(30.0)
            ->and((float) $entry->total_deductions)->toBe(30.0)
            ->and((float) $entry->deductions_breakdown['Excess Break Time'])->toBe(30.0)
            ->and((float) $entry->net_pay)->toBe(210.0);
    } finally {
        if ($createdInstalledMarker && file_exists($installedMarker)) {
            unlink($installedMarker);
        }
    }
});

test('company administrators can configure break allowance and deduction variance', function () {
    app(PermissionSeeder::class)->run();
    app(RoleSeeder::class)->run();

    $company = User::factory()->create(['type' => 'company', 'status' => 'active']);
    $company->assignRole('company');

    $this->actingAs($company)
        ->post(route('ip-restrictions.break-allowance'), ['paidBreakAllowanceHours' => 1.5])
        ->assertRedirect()
        ->assertSessionHas('success');

    expect(Setting::where('user_id', $company->id)
        ->where('key', 'paidBreakAllowanceHours')
        ->value('value'))->toBe('1.5');

    $this->post(route('ip-restrictions.break-variance'), ['paidBreakVarianceMinutes' => 20])
        ->assertRedirect()
        ->assertSessionHas('success');

    expect(Setting::where('user_id', $company->id)
        ->where('key', 'paidBreakVarianceMinutes')
        ->value('value'))->toBe('20');
});
