<?php

use App\Models\Employee;
use App\Models\EmployeeSalary;
use App\Models\PayrollEntry;
use App\Models\PayrollRun;
use App\Models\Payslip;
use App\Models\User;
use Database\Seeders\PermissionSeeder;
use Database\Seeders\RoleSeeder;
use Inertia\Testing\AssertableInertia as Assert;

function payrollPublishCompany(): User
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

function payrollPublishUser(User $company, string $type): User
{
    $user = User::factory()->create([
        'type' => $type,
        'status' => 'active',
        'created_by' => $company->id,
    ]);
    $user->assignRole($type);

    return $user;
}

test('payroll runs publish payslips to employees and can be marked paid', function () {
    $company = payrollPublishCompany();
    $employee = payrollPublishUser($company, 'employee');

    Employee::create([
        'user_id' => $employee->id,
        'employee_id' => 'EMP-PUB-'.$employee->id,
        'employee_status' => 'active',
        'base_salary' => 5000,
        'created_by' => $company->id,
    ]);

    $payrollMonth = now()->subMonthNoOverflow();
    $periodStart = $payrollMonth->copy()->startOfMonth()->addDays(9)->toDateString();
    $periodEnd = $payrollMonth->copy()->startOfMonth()->addDays(18)->toDateString();
    $selectedMonth = $payrollMonth->format('Y-m');

    $run = PayrollRun::create([
        'title' => 'Previous Month Payroll',
        'payroll_frequency' => 'monthly',
        'pay_period_start' => $periodStart,
        'pay_period_end' => $periodEnd,
        'pay_date' => $periodEnd,
        'total_gross_pay' => 5000,
        'total_deductions' => 0,
        'total_net_pay' => 5000,
        'employee_count' => 1,
        'status' => 'completed',
        'created_by' => $company->id,
    ]);

    $entry = PayrollEntry::create([
        'payroll_run_id' => $run->id,
        'employee_id' => $employee->id,
        'basic_salary' => 5000,
        'gross_pay' => 5000,
        'total_deductions' => 0,
        'net_pay' => 5000,
        'created_by' => $company->id,
    ]);

    Payslip::create([
        'payroll_entry_id' => $entry->id,
        'employee_id' => $employee->id,
        'payslip_number' => 'PS-PUB-'.$employee->id,
        'pay_period_start' => $periodStart,
        'pay_period_end' => $periodEnd,
        'pay_date' => $periodEnd,
        'status' => 'generated',
        'created_by' => $company->id,
    ]);

    $this->actingAs($employee)
        ->get(route('hr.payslips.index', ['selected_month' => $selectedMonth]))
        ->assertOk()
        ->assertInertia(fn (Assert $page) => $page->where('payslips.total', 0));

    $this->actingAs($company)
        ->post(route('hr.payroll-runs.publish', $run))
        ->assertRedirect()
        ->assertSessionHas('success');

    $run->refresh();
    expect($run->status)->toBe('published')
        ->and($run->published_at)->not->toBeNull()
        ->and($run->published_by)->toBe($company->id);

    $this->actingAs($employee)
        ->get(route('hr.payslips.index', ['selected_month' => $selectedMonth]))
        ->assertOk()
        ->assertInertia(fn (Assert $page) => $page->where('payslips.total', 1));

    $draftRun = PayrollRun::create([
        'title' => 'Draft Payroll',
        'payroll_frequency' => 'monthly',
        'pay_period_start' => now()->startOfMonth()->toDateString(),
        'pay_period_end' => now()->endOfMonth()->toDateString(),
        'pay_date' => now()->toDateString(),
        'status' => 'draft',
        'created_by' => $company->id,
    ]);

    $this->actingAs($company)
        ->post(route('hr.payroll-runs.mark-paid'), [
            'payroll_run_ids' => [$run->id, $draftRun->id],
        ])
        ->assertRedirect()
        ->assertSessionHas('success');

    expect($run->fresh()->status)->toBe('paid')
        ->and($run->fresh()->paid_at)->not->toBeNull()
        ->and($run->fresh()->paid_by)->toBe($company->id)
        ->and($draftRun->fresh()->status)->toBe('draft');
});

test('publish creates a missing payslip and rejects non-completed runs', function () {
    $company = payrollPublishCompany();
    $employee = payrollPublishUser($company, 'employee');

    Employee::create([
        'user_id' => $employee->id,
        'employee_id' => 'EMP-PUB-'.$employee->id,
        'employee_status' => 'active',
        'base_salary' => 5000,
        'created_by' => $company->id,
    ]);

    $run = PayrollRun::create([
        'title' => 'November Payroll',
        'payroll_frequency' => 'monthly',
        'pay_period_start' => now()->startOfMonth()->toDateString(),
        'pay_period_end' => now()->endOfMonth()->toDateString(),
        'pay_date' => now()->toDateString(),
        'total_gross_pay' => 5000,
        'total_deductions' => 0,
        'total_net_pay' => 5000,
        'employee_count' => 1,
        'status' => 'completed',
        'created_by' => $company->id,
    ]);

    PayrollEntry::create([
        'payroll_run_id' => $run->id,
        'employee_id' => $employee->id,
        'basic_salary' => 5000,
        'gross_pay' => 5000,
        'total_deductions' => 0,
        'net_pay' => 5000,
        'created_by' => $company->id,
    ]);

    $this->actingAs($company)
        ->post(route('hr.payroll-runs.publish', $run))
        ->assertRedirect()
        ->assertSessionHas('success');

    expect(Payslip::where('employee_id', $employee->id)->count())->toBe(1);

    $this->actingAs($company)
        ->post(route('hr.payroll-runs.publish', $run))
        ->assertRedirect()
        ->assertSessionHas('error');

    $draftRun = PayrollRun::create([
        'title' => 'Draft Payroll',
        'payroll_frequency' => 'monthly',
        'pay_period_start' => now()->startOfMonth()->toDateString(),
        'pay_period_end' => now()->endOfMonth()->toDateString(),
        'pay_date' => now()->toDateString(),
        'status' => 'draft',
        'created_by' => $company->id,
    ]);

    $this->actingAs($company)
        ->post(route('hr.payroll-runs.publish', $draftRun))
        ->assertRedirect()
        ->assertSessionHas('error');
});

test('payroll processing requires selected employees', function () {
    $company = payrollPublishCompany();
    $employee = payrollPublishUser($company, 'employee');

    Employee::create([
        'user_id' => $employee->id,
        'employee_id' => 'EMP-PUB-'.$employee->id,
        'employee_status' => 'active',
        'base_salary' => 5000,
        'created_by' => $company->id,
    ]);
    EmployeeSalary::create([
        'employee_id' => $employee->id,
        'basic_salary' => 5000,
        'is_active' => true,
        'created_by' => $company->id,
    ]);

    $run = PayrollRun::create([
        'title' => 'Draft Payroll',
        'payroll_frequency' => 'monthly',
        'pay_period_start' => now()->startOfMonth()->toDateString(),
        'pay_period_end' => now()->endOfMonth()->toDateString(),
        'pay_date' => now()->toDateString(),
        'status' => 'draft',
        'created_by' => $company->id,
    ]);

    $this->actingAs($company)
        ->post(route('hr.payroll-runs.process', $run), [])
        ->assertSessionHasErrors('employee_ids');

    expect($run->fresh()->status)->toBe('draft');
});
