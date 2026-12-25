<?php

namespace Database\Seeders;

use App\Models\Employee;
use App\Models\LeavePolicy;
use App\Models\LeaveType;
use App\Models\Payslip;
use App\Models\User;
use App\Services\LeaveEntitlementService;
use Carbon\Carbon;
use Illuminate\Database\Seeder;
use Illuminate\Support\Facades\DB;

class EmployeeSelfServiceDemoSeeder extends Seeder
{
    public function run(): void
    {
        $user = User::where('email', 'employee@example.com')->first();

        if (! $user) {
            $this->command->warn('employee@example.com not found. Skipping.');

            return;
        }

        $companyId = (int) $user->created_by;
        $employeeId = (int) $user->id;

        $employee = Employee::where('user_id', $employeeId)->first();
        $shiftId = $employee?->shift_id;
        $policyId = $employee?->attendance_policy_id;

        $this->seedLookups($companyId);
        $this->seedDocumentTypes($companyId);

        $managerId = User::whereIn('type', ['manager', 'hr'])
            ->where('created_by', $companyId)
            ->value('id') ?? $companyId;

        $leaveTypes = DB::table('leave_types')->where('created_by', $companyId)->get()->keyBy('name');
        $leavePolicies = DB::table('leave_policies')->where('created_by', $companyId)->get()->keyBy('leave_type_id');

        $approvedLeaveDates = $this->seedLeaveApplications($employeeId, $companyId, $managerId, $leaveTypes, $leavePolicies);

        $this->seedLeaveBalances($employeeId, $companyId, $employee, $leaveTypes, $leavePolicies);

        $this->seedAttendance($employeeId, $companyId, $shiftId, $policyId, $approvedLeaveDates);

        $this->seedRegularizations($employeeId, $managerId);

        $this->seedTimeEntries($employeeId, $managerId);

        $this->seedSalaries($companyId);

        $this->seedPayroll($employeeId, $companyId);

        $this->command->info('Employee self-service demo data seeded for employee@example.com (user '.$employeeId.').');
    }

    private function seedLookups(int $companyId): void
    {
        if (DB::table('leave_types')->where('created_by', $companyId)->count() === 0) {
            $this->call(LeaveTypeSeeder::class);
        }
        if (DB::table('leave_policies')->where('created_by', $companyId)->count() === 0) {
            $this->call(LeavePolicySeeder::class);
        }
        if (DB::table('holidays')->where('created_by', $companyId)->count() === 0) {
            $this->call(HolidaySeeder::class);
        }
        if (DB::table('shifts')->count() === 0) {
            $this->call(ShiftSeeder::class);
        }
        if (DB::table('attendance_policies')->count() === 0) {
            $this->call(AttendancePolicySeeder::class);
        }
        if (DB::table('salary_components')->where('created_by', $companyId)->count() === 0) {
            $this->call(SalaryComponentSeeder::class);
        }
    }

    /**
     * @return array<int,string> approved leave dates (Y-m-d)
     */
    private function seedLeaveApplications(int $employeeId, int $companyId, int $managerId, $leaveTypes, $leavePolicies): array
    {
        $plans = [
            ['type' => 'Annual Leave', 'start' => '2026-11-16', 'end' => '2026-11-17', 'reason' => 'Family vacation and travel', 'status' => 'approved', 'comment' => 'Approved. Enjoy your leave.'],
            ['type' => 'Sick Leave', 'start' => '2026-10-12', 'end' => '2026-10-12', 'reason' => 'Fever and medical rest advised', 'status' => 'approved', 'comment' => 'Get well soon.'],
            ['type' => 'Personal Leave', 'start' => '2026-12-21', 'end' => '2026-12-22', 'reason' => 'Personal matters at home', 'status' => 'pending', 'comment' => null],
            ['type' => 'Emergency Leave', 'start' => '2026-09-22', 'end' => '2026-09-22', 'reason' => 'Unexpected family emergency', 'status' => 'rejected', 'comment' => 'Please apply via the standard process.'],
            ['type' => 'Study Leave', 'start' => '2026-09-08', 'end' => '2026-09-08', 'reason' => 'Professional certification exam', 'status' => 'approved', 'comment' => 'Approved for exam day.'],
        ];

        $approvedDates = [];

        foreach ($plans as $plan) {
            $type = $leaveTypes->get($plan['type']) ?? $leaveTypes->first();
            if (! $type) {
                continue;
            }
            $policy = $leavePolicies->get($type->id) ?? $leavePolicies->first();
            if (! $policy) {
                continue;
            }

            $start = Carbon::parse($plan['start']);
            $end = Carbon::parse($plan['end']);
            $totalDays = $this->workingDays($start, $end);

            $exists = DB::table('leave_applications')
                ->where('employee_id', $employeeId)
                ->where('leave_type_id', $type->id)
                ->whereDate('start_date', $start->toDateString())
                ->exists();
            if ($exists) {
                continue;
            }

            $isApproved = $plan['status'] === 'approved';

            DB::table('leave_applications')->insert([
                'employee_id' => $employeeId,
                'leave_type_id' => $type->id,
                'leave_policy_id' => $policy->id,
                'start_date' => $start->toDateString(),
                'end_date' => $end->toDateString(),
                'total_days' => $totalDays,
                'reason' => $plan['reason'],
                'attachment' => null,
                'status' => $plan['status'],
                'manager_comments' => $plan['comment'],
                'approved_by' => in_array($plan['status'], ['approved', 'rejected'], true) ? $managerId : null,
                'approved_at' => in_array($plan['status'], ['approved', 'rejected'], true) ? now() : null,
                'created_by' => $employeeId,
                'created_at' => now(),
                'updated_at' => now(),
            ]);

            if ($isApproved) {
                for ($d = $start->copy(); $d->lte($end); $d->addDay()) {
                    if (! $d->isWeekend()) {
                        $approvedDates[] = $d->toDateString();
                    }
                }
            }
        }

        return $approvedDates;
    }

    private function seedLeaveBalances(int $employeeId, int $companyId, ?Employee $employee, $leaveTypes, $leavePolicies): void
    {
        $year = (int) date('Y');

        foreach ($leaveTypes as $type) {
            $policy = $leavePolicies->get($type->id);
            if (! $policy) {
                continue;
            }

            if (DB::table('leave_balances')
                ->where('employee_id', $employeeId)
                ->where('leave_type_id', $type->id)
                ->where('year', $year)
                ->exists()) {
                continue;
            }

            $allocated = $employee
                ? app(LeaveEntitlementService::class)->annualEntitlement(
                    $employee,
                    new LeaveType((array) $type),
                    new LeavePolicy((array) $policy),
                    $year
                )
                : (float) ($type->max_days_per_year ?? 0);
            $carried = 0.0;
            if ((int) $policy->carry_forward_limit > 0 && $type->name === 'Annual Leave') {
                $carried = (float) min(2, (int) $policy->carry_forward_limit);
            }

            $used = (float) DB::table('leave_applications')
                ->where('employee_id', $employeeId)
                ->where('leave_type_id', $type->id)
                ->where('status', 'approved')
                ->whereYear('start_date', $year)
                ->sum('total_days');

            DB::table('leave_balances')->insert([
                'employee_id' => $employeeId,
                'leave_type_id' => $type->id,
                'leave_policy_id' => $policy->id,
                'year' => $year,
                'allocated_days' => $allocated,
                'used_days' => $used,
                'remaining_days' => max(0, $allocated + $carried - $used),
                'carried_forward' => $carried,
                'manual_adjustment' => 0,
                'adjustment_reason' => null,
                'created_by' => $companyId,
                'created_at' => now(),
                'updated_at' => now(),
            ]);
        }
    }

    /**
     * @param  array<int,string>  $approvedLeaveDates
     */
    private function seedAttendance(int $employeeId, int $companyId, ?int $shiftId, ?int $policyId, array $approvedLeaveDates): void
    {
        $holidayDates = DB::table('holidays')
            ->where('created_by', $companyId)
            ->pluck('start_date')
            ->map(fn ($d) => Carbon::parse($d)->toDateString())
            ->flip()
            ->all();

        $leaveDates = array_flip($approvedLeaveDates);

        $start = Carbon::now()->subDays(95)->startOfDay();
        $end = Carbon::now()->startOfDay();
        $absentDay = (int) $start->copy()->addDays(31)->day;

        for ($date = $start->copy(); $date->lte($end); $date->addDay()) {
            if ($date->isWeekend()) {
                continue;
            }

            $dateStr = $date->toDateString();

            if (DB::table('attendance_records')
                ->where('employee_id', $employeeId)
                ->whereDate('date', $dateStr)
                ->exists()) {
                continue;
            }

            if (isset($holidayDates[$dateStr])) {
                $this->insertAttendance($employeeId, $companyId, $shiftId, $policyId, $dateStr, [
                    'status' => 'holiday',
                    'is_holiday' => true,
                ]);

                continue;
            }

            if (isset($leaveDates[$dateStr])) {
                $this->insertAttendance($employeeId, $companyId, $shiftId, $policyId, $dateStr, [
                    'status' => 'on_leave',
                ]);

                continue;
            }

            if ((int) $date->day === $absentDay) {
                $this->insertAttendance($employeeId, $companyId, $shiftId, $policyId, $dateStr, [
                    'status' => 'absent',
                    'is_absent' => true,
                ]);

                continue;
            }

            $in = $date->copy()->setTime(9, 0)->addMinutes(rand(-8, 16));
            $out = $date->copy()->setTime(18, 0)->addMinutes(rand(-10, 22));
            $minutes = $out->diffInMinutes($in);
            $total = round($minutes / 60 - 1.0, 2);
            $overtime = $total > 8.5 ? round($total - 8.0, 2) : 0.0;

            $this->insertAttendance($employeeId, $companyId, $shiftId, $policyId, $dateStr, [
                'clock_in' => $in->format('H:i:s'),
                'clock_out' => $out->format('H:i:s'),
                'total_hours' => $total,
                'break_hours' => 1.0,
                'overtime_hours' => $overtime,
                'overtime_amount' => $overtime * 250,
                'is_late' => $in->format('H:i') > '09:15',
                'is_early_departure' => $out->format('H:i') < '17:45',
                'status' => 'present',
            ]);
        }
    }

    private function insertAttendance(int $employeeId, int $companyId, ?int $shiftId, ?int $policyId, string $date, array $values): void
    {
        DB::table('attendance_records')->insert(array_merge([
            'employee_id' => $employeeId,
            'shift_id' => $shiftId,
            'attendance_policy_id' => $policyId,
            'date' => $date,
            'clock_in' => null,
            'clock_out' => null,
            'total_hours' => 0,
            'break_hours' => 0,
            'overtime_hours' => 0,
            'overtime_amount' => 0,
            'is_late' => false,
            'is_early_departure' => false,
            'is_absent' => false,
            'is_holiday' => false,
            'is_weekend' => false,
            'status' => 'present',
            'notes' => null,
            'created_by' => $companyId,
            'created_at' => now(),
            'updated_at' => now(),
        ], $values));
    }

    private function seedRegularizations(int $employeeId, int $managerId): void
    {
        $records = DB::table('attendance_records')
            ->where('employee_id', $employeeId)
            ->where('status', 'present')
            ->orderByDesc('date')
            ->limit(3)
            ->get();

        $statuses = ['pending', 'approved', 'rejected'];
        $reasons = [
            'Forgot to clock out after shift ended, requesting correction.',
            'System glitch on fingerprint scanner, requesting time adjustment.',
            'Client meeting ran late, requesting updated clock-out time.',
        ];

        foreach ($records as $i => $record) {
            if (DB::table('attendance_regularizations')
                ->where('employee_id', $employeeId)
                ->where('attendance_record_id', $record->id)
                ->exists()) {
                continue;
            }

            $status = $statuses[$i % count($statuses)];

            DB::table('attendance_regularizations')->insert([
                'employee_id' => $employeeId,
                'attendance_record_id' => $record->id,
                'date' => $record->date,
                'requested_clock_in' => $record->clock_in ?? '09:00:00',
                'requested_clock_out' => $record->clock_out ? Carbon::parse($record->clock_out)->addMinutes(45)->format('H:i:s') : '18:30:00',
                'original_clock_in' => $record->clock_in,
                'original_clock_out' => $record->clock_out,
                'reason' => $reasons[$i % count($reasons)],
                'status' => $status,
                'manager_comments' => $status === 'approved' ? 'Correction approved.' : ($status === 'rejected' ? 'Insufficient supporting detail.' : null),
                'approved_by' => in_array($status, ['approved', 'rejected'], true) ? $managerId : null,
                'approved_at' => in_array($status, ['approved', 'rejected'], true) ? now() : null,
                'created_by' => $employeeId,
                'created_at' => now(),
                'updated_at' => now(),
            ]);
        }
    }

    private function seedTimeEntries(int $employeeId, int $managerId): void
    {
        $projects = ['Plant Operations', 'Quality Control', 'Maintenance', 'Logistics', 'Safety Audit'];
        $descriptions = [
            'Logged production output and reviewed shift handover notes.',
            'Inspected cement bagging line and recorded quality metrics.',
            'Performed preventive maintenance checks on machinery.',
            'Coordinated raw material dispatch with the warehouse team.',
            'Completed workplace safety inspection walkthrough.',
        ];

        $statuses = ['approved', 'pending', 'approved', 'rejected'];
        $start = Carbon::now()->subDays(80)->startOfDay();
        $end = Carbon::now()->startOfDay();
        $i = 0;

        for ($date = $start->copy(); $date->lte($end); $date->addDay()) {
            if ($date->isWeekend() || $date->day % 3 !== 0) {
                continue;
            }

            $dateStr = $date->toDateString();
            if (DB::table('time_entries')
                ->where('employee_id', $employeeId)
                ->whereDate('date', $dateStr)
                ->exists()) {
                continue;
            }

            $status = $statuses[$i % count($statuses)];
            $hours = [7.0, 7.5, 8.0, 8.5][$i % 4];

            DB::table('time_entries')->insert([
                'employee_id' => $employeeId,
                'date' => $dateStr,
                'hours' => $hours,
                'description' => $descriptions[$i % count($descriptions)],
                'project' => $projects[$i % count($projects)],
                'status' => $status,
                'manager_comments' => $status === 'approved' ? 'Approved.' : ($status === 'rejected' ? 'Please log project hours against the correct cost centre.' : null),
                'approved_by' => in_array($status, ['approved', 'rejected'], true) ? $managerId : null,
                'approved_at' => in_array($status, ['approved', 'rejected'], true) ? now() : null,
                'created_by' => $employeeId,
                'created_at' => now(),
                'updated_at' => now(),
            ]);

            $i++;
        }
    }

    private function seedSalaries(int $companyId): void
    {
        if (DB::table('salary_components')->where('created_by', $companyId)->count() === 0) {
            $this->call(SalaryComponentSeeder::class);
        }
        $this->call(EmployeeSalarySeeder::class);
    }

    private function seedPayroll(int $employeeId, int $companyId): void
    {
        $completedMonths = [9, 10, 11];
        $year = (int) date('Y');

        $basic = 40000.00;
        $earnings = 10000.00;
        $deductions = 6000.00;

        foreach ($completedMonths as $month) {
            $periodStart = Carbon::create($year, $month, 1);
            $periodEnd = $periodStart->copy()->endOfMonth();
            $payDate = $periodEnd->copy()->addDays(5);
            $title = $periodStart->format('F').' '.$year.' Payroll';

            $runId = DB::table('payroll_runs')
                ->where('title', $title)
                ->where('created_by', $companyId)
                ->value('id');

            $runPayload = [
                'title' => $title,
                'payroll_frequency' => 'monthly',
                'pay_period_start' => $periodStart->toDateString(),
                'pay_period_end' => $periodEnd->toDateString(),
                'pay_date' => $payDate->toDateString(),
                'total_gross_pay' => $basic + $earnings,
                'total_deductions' => $deductions,
                'total_net_pay' => $basic + $earnings - $deductions,
                'employee_count' => 1,
                'status' => 'completed',
                'notes' => 'Monthly payroll for '.$periodStart->format('F').' '.$year,
                'created_by' => $companyId,
                'updated_at' => now(),
            ];

            if ($runId) {
                DB::table('payroll_runs')->where('id', $runId)->update($runPayload);
            } else {
                $runPayload['created_at'] = now();
                $runId = DB::table('payroll_runs')->insertGetId($runPayload);
            }

            $entryId = DB::table('payroll_entries')
                ->where('payroll_run_id', $runId)
                ->where('employee_id', $employeeId)
                ->value('id');

            $entryPayload = [
                'payroll_run_id' => $runId,
                'employee_id' => $employeeId,
                'basic_salary' => $basic,
                'component_earnings' => $earnings,
                'total_earnings' => $basic + $earnings,
                'total_deductions' => $deductions,
                'gross_pay' => $basic + $earnings,
                'net_pay' => $basic + $earnings - $deductions,
                'overtime_amount' => 1000.00,
                'per_day_salary' => round($basic / 22, 2),
                'unpaid_leave_deduction' => 0,
                'working_days' => 22,
                'present_days' => 21,
                'full_present_days' => 21,
                'half_days' => 0,
                'holiday_days' => 1,
                'paid_leave_days' => 1,
                'unpaid_leave_days' => 0,
                'absent_days' => 0,
                'overtime_hours' => 4,
                'earnings_breakdown' => json_encode([
                    'Basic Salary' => $basic,
                    'House Rent Allowance (HRA)' => 4000,
                    'Transport Allowance' => 3000,
                    'Medical Allowance' => 3000,
                ]),
                'deductions_breakdown' => json_encode([
                    'Provident Fund (PF)' => 4800,
                    'Professional Tax' => 200,
                    'Income Tax (TDS)' => 1000,
                ]),
                'notes' => 'Auto-generated demo payroll entry.',
                'created_by' => $companyId,
                'lop_days' => 0,
                'lop_deduction' => 0,
                'effective_paid_days' => 22,
                'updated_at' => now(),
            ];

            if ($entryId) {
                DB::table('payroll_entries')->where('id', $entryId)->update($entryPayload);
            } else {
                $entryPayload['created_at'] = now();
                $entryId = DB::table('payroll_entries')->insertGetId($entryPayload);
            }

            if (! DB::table('payslips')->where('payroll_entry_id', $entryId)->exists()) {
                DB::table('payslips')->insert([
                    'payroll_entry_id' => $entryId,
                    'employee_id' => $employeeId,
                    'payslip_number' => Payslip::generatePayslipNumber($employeeId, $payDate),
                    'pay_period_start' => $periodStart->toDateString(),
                    'pay_period_end' => $periodEnd->toDateString(),
                    'pay_date' => $payDate->toDateString(),
                    'file_path' => null,
                    'status' => $month === 11 ? 'generated' : 'sent',
                    'sent_at' => $month === 11 ? null : now(),
                    'downloaded_at' => null,
                    'created_by' => $companyId,
                    'created_at' => now(),
                    'updated_at' => now(),
                ]);
            }
        }
    }

    private function seedDocumentTypes(int $companyId): void
    {
        $types = [
            ['name' => 'Aadhaar Card', 'is_required' => true, 'description' => 'Government identity proof'],
            ['name' => 'PAN Card', 'is_required' => true, 'description' => 'Tax identity proof'],
            ['name' => 'Passport', 'is_required' => false, 'description' => 'Passport copy'],
            ['name' => 'Driving License', 'is_required' => false, 'description' => 'Driving license copy'],
            ['name' => 'Educational Certificate', 'is_required' => false, 'description' => 'Degree or diploma certificate'],
            ['name' => 'Experience Letter', 'is_required' => false, 'description' => 'Previous employment experience letter'],
            ['name' => 'Employment Contract', 'is_required' => false, 'description' => 'Signed employment contract'],
            ['name' => 'Bank Statement', 'is_required' => false, 'description' => 'Recent bank statement'],
        ];

        foreach ($types as $type) {
            $exists = DB::table('document_types')
                ->where('name', $type['name'])
                ->where('created_by', $companyId)
                ->exists();

            if (! $exists) {
                DB::table('document_types')->insert([
                    'name' => $type['name'],
                    'is_required' => $type['is_required'],
                    'description' => $type['description'],
                    'created_by' => $companyId,
                    'created_at' => now(),
                    'updated_at' => now(),
                ]);
            }
        }
    }

    private function workingDays(Carbon $start, Carbon $end): int
    {
        $count = 0;
        for ($d = $start->copy(); $d->lte($end); $d->addDay()) {
            if (! $d->isWeekend()) {
                $count++;
            }
        }

        return max(1, $count);
    }
}
