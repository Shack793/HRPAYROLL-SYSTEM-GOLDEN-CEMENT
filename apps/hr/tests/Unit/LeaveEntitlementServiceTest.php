<?php

use App\Models\Employee;
use App\Models\LeavePolicy;
use App\Models\LeaveType;
use App\Services\LeaveEntitlementService;

test('minimum service is measured through the leave start date', function () {
    $employee = new Employee();
    $employee->date_of_joining = '2025-06-15';
    $policy = new LeavePolicy();
    $policy->minimum_service_months = 12;

    $service = new LeaveEntitlementService();

    expect($service->isEligible($employee, $policy, '2026-06-14'))->toBeFalse()
        ->and($service->isEligible($employee, $policy, '2026-06-15'))->toBeTrue();
});

test('annual entitlement is prorated by calendar months including the joining month', function () {
    $employee = new Employee();
    $employee->date_of_joining = '2026-07-15';
    $policy = new LeavePolicy();
    $policy->prorate_entitlement = true;
    $leaveType = new LeaveType();
    $leaveType->max_days_per_year = 24;

    $service = new LeaveEntitlementService();

    expect($service->annualEntitlement($employee, $leaveType, $policy, 2026))->toBe(12.0)
        ->and($service->annualEntitlement($employee, $leaveType, $policy, 2027))->toBe(24.0);
});
