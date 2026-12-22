<?php

namespace Database\Seeders;

use App\Models\AttendanceRecord;
use App\Models\Employee;
use App\Models\EmployeeSalary;
use App\Models\PayrollEntry;
use App\Models\PayrollRun;
use App\Models\SalaryComponent;
use App\Models\User;
use App\Services\GraduatedIncomeTax;
use Carbon\Carbon;
use Illuminate\Database\Seeder;
use Illuminate\Support\Facades\DB;
use RuntimeException;

class GraduatedTaxDemoSeeder extends Seeder
{
    public function run(): void
    {
        if (app()->environment('production') && ! filter_var(env('GRADUATED_TAX_DEMO_ENABLED', false), FILTER_VALIDATE_BOOLEAN)) {
            throw new RuntimeException('Set GRADUATED_TAX_DEMO_ENABLED=true explicitly before running this demo seeder in production.');
        }

        $employeeId = filter_var(env('GRADUATED_TAX_DEMO_EMPLOYEE_ID'), FILTER_VALIDATE_INT);
        if (! $employeeId) {
            throw new RuntimeException('Set GRADUATED_TAX_DEMO_EMPLOYEE_ID to a dedicated UAT test employee ID.');
        }

        $employee = User::whereKey($employeeId)->where('type', 'employee')->first();
        $profile = $employee
            ? Employee::where('user_id', $employee->id)->whereIn('employee_status', ['active', 'probation'])->first()
            : null;
        $company = $employee ? User::whereKey($employee->created_by)->where('type', 'company')->first() : null;

        if (! $employee || ! $profile || ! $company || (float) ($profile->base_salary ?? 0) > 0) {
            throw new RuntimeException('The selected user must be an active employee of a company with no configured basic salary.');
        }

        auth()->login($company);

        if (EmployeeSalary::where('employee_id', $employee->id)->exists()) {
            throw new RuntimeException('The selected test employee already has a salary record; refusing to alter it.');
        }

        $globalSettings = settings();
        $workingDays = json_decode($globalSettings['working_days'] ?? '[]', true);
        if (! is_array($workingDays) || $workingDays === []) {
            throw new RuntimeException('Configure company working days before running the demo seeder.');
        }
        $workingDays = array_map('intval', $workingDays);

        $sampleDates = [];
        $candidate = Carbon::today()->addDay();
        for ($offset = 0; $offset < 180 && count($sampleDates) < 2; $offset++, $candidate->addDay()) {
            if (! in_array($candidate->dayOfWeek, $workingDays, true)
                || AttendanceRecord::where('employee_id', $employee->id)->whereDate('date', $candidate)->exists()) {
                continue;
            }

            if ($sampleDates !== [] && AttendanceRecord::where('employee_id', $employee->id)
                ->whereBetween('date', [$sampleDates[0]->toDateString(), $candidate->toDateString()])
                ->exists()) {
                $sampleDates = [];
            }

            $sampleDates[] = $candidate->copy();
        }

        if (count($sampleDates) !== 2) {
            throw new RuntimeException('Could not find two clear future working days for the demo attendance.');
        }

        $demoDate = Carbon::today()->format('Ymd');
        $componentName = 'DEMO ONLY - Ghana Graduated PAYE '.$employee->id.' '.$demoDate;
        $runTitle = 'DEMO ONLY - Ghana PAYE '.$employee->id.' '.$demoDate;

        if (SalaryComponent::where('name', $componentName)->where('created_by', $company->id)->exists()
            || PayrollRun::where('title', $runTitle)->where('created_by', $company->id)->exists()) {
            throw new RuntimeException('Demo records already exist for this employee today; refusing to duplicate them.');
        }

        $result = DB::transaction(function () use ($company, $employee, $sampleDates, $componentName, $runTitle) {
            $tax = SalaryComponent::create([
                'name' => $componentName,
                'description' => 'TEST DATA ONLY: Ghana 2026 resident monthly graduated PAYE bands.',
                'type' => 'deduction',
                'calculation_type' => 'fixed',
                'default_amount' => 0,
                'is_taxable' => false,
                'is_mandatory' => false,
                'is_graduated_tax' => true,
                'is_income_tax' => true,
                'tax_bands' => GraduatedIncomeTax::defaultBands('monthly'),
                'tax_band_period' => 'monthly',
                'tax_year' => 2026,
                'status' => 'active',
                'created_by' => $company->id,
            ]);

            $salary = EmployeeSalary::create([
                'employee_id' => $employee->id,
                'basic_salary' => 5000,
                'components' => [$tax->id],
                'is_active' => true,
                'calculation_status' => 'pending',
                'notes' => 'DEMO ONLY - deactivated after the isolated payroll calculation.',
                'created_by' => $company->id,
            ]);

            $attendanceIds = [];
            foreach ($sampleDates as $date) {
                $attendance = AttendanceRecord::create([
                    'employee_id' => $employee->id,
                    'date' => $date->toDateString(),
                    'clock_in' => '09:00:00',
                    'clock_out' => '17:00:00',
                    'total_hours' => 8,
                    'status' => 'present',
                    'notes' => 'DEMO ONLY - removed after the isolated payroll calculation.',
                    'created_by' => $company->id,
                ]);
                $attendanceIds[] = $attendance->id;
            }

            $run = PayrollRun::create([
                'title' => $runTitle,
                'payroll_frequency' => 'monthly',
                'pay_period_start' => $sampleDates[0]->toDateString(),
                'pay_period_end' => $sampleDates[1]->toDateString(),
                'pay_date' => $sampleDates[1]->copy()->addDay()->toDateString(),
                'status' => 'draft',
                'notes' => 'TEST DATA ONLY. Isolated to one employee; do not export or use for payment.',
                'created_by' => $company->id,
            ]);

            if (! $run->processPayroll([$employee->id])) {
                throw new RuntimeException('The isolated demo payroll did not process.');
            }

            $entry = PayrollEntry::where('payroll_run_id', $run->id)
                ->where('employee_id', $employee->id)
                ->first();
            if (! $entry || (float) $entry->income_tax_amount !== 854.5) {
                throw new RuntimeException('The demo result did not match the expected GHS 854.50 PAYE.');
            }

            $salary->update(['is_active' => false]);
            AttendanceRecord::whereIn('id', $attendanceIds)->delete();

            return [
                'employee_id' => $employee->id,
                'tax_component_id' => $tax->id,
                'payroll_run_id' => $run->id,
                'gross_pay' => $entry->gross_pay,
                'income_tax_amount' => $entry->income_tax_amount,
                'net_pay' => $entry->net_pay,
            ];
        });

        if ($this->command) {
            $this->command->info('Graduated PAYE demo created for one employee only.');
            $this->command->table(
                ['Field', 'Value'],
                collect($result)->map(fn ($value, $key) => [$key, $value])->values()->all()
            );
            $this->command->warn('The demo salary is inactive and synthetic attendance was removed; inspect the saved payroll run, but do not export or pay it.');
        }
    }
}
