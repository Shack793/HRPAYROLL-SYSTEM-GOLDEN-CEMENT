<?php

use App\Models\Employee;
use App\Models\EmployeeSalary;
use App\Models\PayrollEntry;
use App\Models\PayrollRun;
use App\Models\Payslip;
use App\Models\Setting;
use App\Models\User;
use Database\Seeders\GraduatedTaxDemoSeeder;
use Database\Seeders\PermissionSeeder;
use Database\Seeders\RoleSeeder;

test('graduated tax demo seeder creates an isolated payroll for its selected employee', function () {
    app(PermissionSeeder::class)->run();
    app(RoleSeeder::class)->run();

    $company = User::factory()->create(['type' => 'company', 'status' => 'active']);
    $company->assignRole('company');
    $employee = User::factory()->create([
        'type' => 'employee',
        'status' => 'active',
        'created_by' => $company->id,
    ]);
    Employee::create([
        'user_id' => $employee->id,
        'employee_id' => 'PAYE-DEMO-'.$employee->id,
        'base_salary' => null,
        'employee_status' => 'active',
        'created_by' => $company->id,
    ]);
    Setting::updateOrCreate(
        ['user_id' => $company->id, 'key' => 'working_days'],
        ['value' => json_encode([1, 2, 3, 4, 5])]
    );

    $originalEnvironment = getenv('GRADUATED_TAX_DEMO_EMPLOYEE_ID');
    putenv('GRADUATED_TAX_DEMO_EMPLOYEE_ID='.$employee->id);
    $_ENV['GRADUATED_TAX_DEMO_EMPLOYEE_ID'] = (string) $employee->id;
    $_SERVER['GRADUATED_TAX_DEMO_EMPLOYEE_ID'] = (string) $employee->id;

    $installedMarker = storage_path('installed');
    $createdInstalledMarker = ! file_exists($installedMarker);
    if ($createdInstalledMarker && file_put_contents($installedMarker, '') === false) {
        throw new RuntimeException('Unable to enable application settings for the demo seeder test.');
    }

    try {
        app(GraduatedTaxDemoSeeder::class)->run();

        $run = PayrollRun::where('title', 'like', 'DEMO ONLY - Ghana PAYE '.$employee->id.'%')->firstOrFail();
        $entry = PayrollEntry::where('payroll_run_id', $run->id)->firstOrFail();
        $payslip = Payslip::where('payroll_entry_id', $entry->id)->firstOrFail();
        $salary = EmployeeSalary::where('employee_id', $employee->id)->firstOrFail();

        $payslip->delete();
        app(GraduatedTaxDemoSeeder::class)->run();
        $payslip = Payslip::where('payroll_entry_id', $entry->id)->firstOrFail();

        expect($run->status)->toBe('completed')
            ->and($run->employee_count)->toBe(1)
            ->and((float) $entry->income_tax_amount)->toBe(854.5)
            ->and((float) $entry->net_pay)->toBe(4145.5)
            ->and(Payslip::where('payroll_entry_id', $entry->id)->count())->toBe(1)
            ->and($payslip->status)->toBe('generated')
            ->and($payslip->payslip_number)->toBe(Payslip::generatePayslipNumber($employee->id, $run->pay_date))
            ->and($salary->is_active)->toBeFalse()
            ->and(\App\Models\AttendanceRecord::where('employee_id', $employee->id)->count())->toBe(0);
    } finally {
        if ($originalEnvironment === false) {
            putenv('GRADUATED_TAX_DEMO_EMPLOYEE_ID');
            unset($_ENV['GRADUATED_TAX_DEMO_EMPLOYEE_ID'], $_SERVER['GRADUATED_TAX_DEMO_EMPLOYEE_ID']);
        } else {
            putenv('GRADUATED_TAX_DEMO_EMPLOYEE_ID='.$originalEnvironment);
            $_ENV['GRADUATED_TAX_DEMO_EMPLOYEE_ID'] = $originalEnvironment;
            $_SERVER['GRADUATED_TAX_DEMO_EMPLOYEE_ID'] = $originalEnvironment;
        }
        if ($createdInstalledMarker && file_exists($installedMarker)) {
            unlink($installedMarker);
        }
    }
});
