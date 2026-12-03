<?php

use App\Models\User;

test('employee permission filtering excludes HR administration but keeps self-service', function () {
    $filtered = User::filterEmployeeRolePermissions([
        'manage-calendar',
        'manage-media',
        'manage-employees',
        'manage-holidays',
        'manage-employee-salaries',
        'manage-hr-documents',
        'manage-employee-contracts',
        'manage-career-page',
        'manage-own-attendance-records',
        'manage-own-leave-applications',
        'manage-own-payslips',
        'view-dashboard',
        'custom-safe-permission',
    ]);

    expect(array_intersect([
        'manage-calendar',
        'manage-media',
        'manage-employees',
        'manage-holidays',
        'manage-employee-salaries',
        'manage-hr-documents',
        'manage-employee-contracts',
        'manage-career-page',
    ], $filtered))->toBe([])
        ->and(array_intersect([
            'manage-own-attendance-records',
            'manage-own-leave-applications',
            'manage-own-payslips',
            'view-dashboard',
            'custom-safe-permission',
        ], $filtered))->toBe([
            'manage-own-attendance-records',
            'manage-own-leave-applications',
            'manage-own-payslips',
            'view-dashboard',
            'custom-safe-permission',
        ]);
});
