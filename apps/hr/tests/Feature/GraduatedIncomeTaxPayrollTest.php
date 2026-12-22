<?php

use App\Models\AttendanceRecord;
use App\Models\Employee;
use App\Models\EmployeeSalary;
use App\Models\PayrollEntry;
use App\Models\PayrollRun;
use App\Models\SalaryComponent;
use App\Models\Setting;
use App\Models\Shift;
use App\Models\User;
use App\Services\GraduatedIncomeTax;
use Database\Seeders\PermissionSeeder;
use Database\Seeders\RoleSeeder;

test('company administrators can configure a graduated-tax deduction with editable bands', function () {
    app(PermissionSeeder::class)->run();
    app(RoleSeeder::class)->run();

    $company = User::factory()->create(['type' => 'company', 'status' => 'active']);
    $company->assignRole('company');

    $this->actingAs($company)
        ->post(route('hr.salary-components.store'), [
            'name' => 'Ghana PAYE 2026',
            'description' => 'Resident monthly graduated PAYE',
            'type' => 'deduction',
            'calculation_type' => 'fixed',
            'default_amount' => 0,
            'is_taxable' => false,
            'is_mandatory' => true,
            'is_graduated_tax' => true,
            'is_income_tax' => true,
            'tax_band_period' => 'monthly',
            'tax_year' => 2026,
            'tax_bands' => GraduatedIncomeTax::defaultBands(),
            'status' => 'active',
        ])
        ->assertRedirect()
        ->assertSessionHas('success');

    $component = SalaryComponent::where('name', 'Ghana PAYE 2026')->firstOrFail();
    expect($component->type)->toBe('deduction')
        ->and($component->is_graduated_tax)->toBeTrue()
        ->and($component->is_income_tax)->toBeTrue()
        ->and($component->tax_bands)->toHaveCount(7)
        ->and($component->tax_year)->toBe(2026);
});

test('payroll applies graduated Ghana PAYE and replaces marked legacy PAYE deductions', function () {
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
        'name' => 'Graduated tax test shift',
        'start_time' => '08:00:00',
        'end_time' => '17:00:00',
        'break_duration' => 60,
        'status' => 'active',
        'created_by' => $company->id,
    ]);
    Employee::create([
        'user_id' => $employee->id,
        'employee_id' => 'GH-PAYE-'.$employee->id,
        'shift_id' => $shift->id,
        'base_salary' => 5000,
        'employee_status' => 'active',
        'created_by' => $company->id,
    ]);

    $tax = SalaryComponent::create([
        'name' => 'Ghana Graduated PAYE 2026',
        'type' => 'deduction',
        'calculation_type' => 'fixed',
        'default_amount' => 0,
        'is_taxable' => false,
        'is_graduated_tax' => true,
        'is_income_tax' => true,
        'tax_bands' => GraduatedIncomeTax::defaultBands(),
        'tax_band_period' => 'monthly',
        'tax_year' => 2026,
        'status' => 'active',
        'created_by' => $company->id,
    ]);
    $legacyTax = SalaryComponent::create([
        'name' => 'Legacy PAYE',
        'type' => 'deduction',
        'calculation_type' => 'fixed',
        'default_amount' => 100,
        'is_taxable' => false,
        'is_income_tax' => true,
        'status' => 'active',
        'created_by' => $company->id,
    ]);
    EmployeeSalary::create([
        'employee_id' => $employee->id,
        'basic_salary' => 5000,
        'components' => [$tax->id, $legacyTax->id],
        'is_active' => true,
        'created_by' => $company->id,
    ]);
    AttendanceRecord::create([
        'employee_id' => $employee->id,
        'shift_id' => $shift->id,
        'date' => '2026-11-02',
        'clock_in' => '08:00:00',
        'clock_out' => '17:00:00',
        'total_hours' => 8,
        'break_hours' => 0,
        'status' => 'present',
        'created_by' => $company->id,
    ]);
    $run = PayrollRun::create([
        'title' => 'Graduated Ghana PAYE test',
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
        throw new RuntimeException('Unable to enable application settings for the graduated-tax test.');
    }

    try {
        Setting::updateOrCreate(
            ['user_id' => $company->id, 'key' => 'working_days'],
            ['value' => json_encode([1])]
        );
        $this->actingAs($company);

        expect($run->processPayroll())->toBeTrue();

        $entry = PayrollEntry::where('payroll_run_id', $run->id)
            ->where('employee_id', $employee->id)
            ->firstOrFail();

        expect((float) $entry->taxable_income)->toBe(5000.0)
            ->and((float) $entry->income_tax_amount)->toBe(854.5)
            ->and((float) $entry->total_deductions)->toBe(854.5)
            ->and((float) $entry->net_pay)->toBe(4145.5)
            ->and((int) $entry->income_tax_component_id)->toBe($tax->id)
            ->and($entry->tax_band_breakdown)->toHaveCount(5)
            ->and((float) $entry->deductions_breakdown['PAYE - Ghana Graduated PAYE 2026'])->toBe(854.5)
            ->and(array_key_exists('Legacy PAYE', $entry->deductions_breakdown))->toBeFalse();
    } finally {
        if ($createdInstalledMarker && file_exists($installedMarker)) {
            unlink($installedMarker);
        }
    }
});

test('payroll can process only the explicitly selected employee', function () {
    app(PermissionSeeder::class)->run();
    app(RoleSeeder::class)->run();

    $company = User::factory()->create(['type' => 'company', 'status' => 'active']);
    $company->assignRole('company');
    $employees = [];

    foreach ([5000, 3000] as $index => $basicSalary) {
        $employee = User::factory()->create([
            'type' => 'employee',
            'status' => 'active',
            'created_by' => $company->id,
        ]);
        Employee::create([
            'user_id' => $employee->id,
            'employee_id' => 'PAYROLL-SCOPE-'.$employee->id,
            'base_salary' => $basicSalary,
            'employee_status' => 'active',
            'created_by' => $company->id,
        ]);
        EmployeeSalary::create([
            'employee_id' => $employee->id,
            'basic_salary' => $basicSalary,
            'components' => [],
            'is_active' => true,
            'created_by' => $company->id,
        ]);
        AttendanceRecord::create([
            'employee_id' => $employee->id,
            'date' => '2026-11-02',
            'clock_in' => '08:00:00',
            'clock_out' => '17:00:00',
            'total_hours' => 8,
            'status' => 'present',
            'created_by' => $company->id,
        ]);
        $employees[] = $employee;
    }

    $run = PayrollRun::create([
        'title' => 'Isolated payroll processing test',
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
        throw new RuntimeException('Unable to enable application settings for the payroll scope test.');
    }

    try {
        Setting::updateOrCreate(
            ['user_id' => $company->id, 'key' => 'working_days'],
            ['value' => json_encode([1])]
        );
        $this->actingAs($company);

        expect($run->processPayroll([$employees[0]->id]))->toBeTrue()
            ->and(PayrollEntry::where('payroll_run_id', $run->id)->count())->toBe(1)
            ->and(PayrollEntry::where('payroll_run_id', $run->id)->value('employee_id'))->toBe($employees[0]->id);
    } finally {
        if ($createdInstalledMarker && file_exists($installedMarker)) {
            unlink($installedMarker);
        }
    }
});
