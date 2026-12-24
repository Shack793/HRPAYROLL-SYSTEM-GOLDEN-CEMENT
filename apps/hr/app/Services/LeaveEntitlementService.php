<?php

namespace App\Services;

use App\Models\Employee;
use App\Models\LeavePolicy;
use App\Models\LeaveType;
use Carbon\Carbon;

class LeaveEntitlementService
{
    public function isEligible(Employee $employee, LeavePolicy $policy, string $leaveStartDate): bool
    {
        if ((int) $policy->minimum_service_months === 0) {
            return true;
        }

        if (!$employee->date_of_joining) {
            return false;
        }

        return Carbon::parse($employee->date_of_joining)
            ->addMonthsNoOverflow((int) $policy->minimum_service_months)
            ->lte(Carbon::parse($leaveStartDate));
    }

    public function annualEntitlement(Employee $employee, LeaveType $leaveType, LeavePolicy $policy, int $year): float
    {
        $annualAllowance = (float) ($leaveType->max_days_per_year ?? 0);

        if (!$policy->prorate_entitlement || !$employee->date_of_joining) {
            return $annualAllowance;
        }

        $joiningDate = Carbon::parse($employee->date_of_joining);
        if ($joiningDate->year < $year) {
            return $annualAllowance;
        }

        if ($joiningDate->year > $year) {
            return 0;
        }

        $monthsIncludingJoiningMonth = 13 - (int) $joiningDate->month;

        return round($annualAllowance * $monthsIncludingJoiningMonth / 12, 2);
    }
}
