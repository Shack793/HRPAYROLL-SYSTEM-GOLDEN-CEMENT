<?php

namespace App\Http\Controllers;

use App\Models\Employee;
use App\Models\LeaveApplication;
use App\Models\Department;
use App\Models\LeaveBalance;
use App\Models\LeavePolicy;
use App\Models\LeaveType;
use App\Models\LeaveWorkflowSetting;
use App\Models\User;
use App\Services\LeaveEntitlementService;
use App\Services\LeaveWorkflowNotifier;
use App\Services\LeaveWorkflowService;
use App\Services\StaffAccessService;
use Carbon\Carbon;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\Auth;
use Illuminate\Support\Facades\DB;
use Illuminate\Validation\ValidationException;
use Inertia\Inertia;

class LeaveApplicationController extends Controller
{
    public function index(Request $request)
    {
        if (Auth::user()->can('manage-leave-applications')) {
            $companyIds = getCompanyAndUsersId();
            $access = app(StaffAccessService::class);
            $user = Auth::user();
            $workflowSettingsForUser = $this->workflowSettings();
            $isLegacyApprover = $this->isWorkflowHrOrAdministrator($user, $workflowSettingsForUser);
            $isDepartmentScoped = $access->managedDepartmentIds($user) !== null;

            $query = LeaveApplication::with(['employee.employee', 'leaveType', 'leavePolicy', 'approver', 'creator', 'approvals.approver', 'eligibilityOverrideBy'])
                ->whereIn('created_by', $companyIds)
                ->where(function ($q) use ($isDepartmentScoped, $access, $user, $companyIds) {
                    if ($isDepartmentScoped) {
                        $access->scopeByEmployee($q, $user, 'employee_id', $companyIds);
                    } elseif (Auth::user()->can('manage-any-leave-applications')) {
                        $q->whereIn('created_by', getCompanyAndUsersId());
                    } elseif (Auth::user()->can('manage-own-leave-applications')) {
                        $q->where(function ($own) {
                            $own->where('created_by', Auth::id())
                                ->orWhere('employee_id', Auth::id())
                                ->orWhere('approved_by', Auth::id());
                        });
                    } else {
                        $q->whereRaw('1 = 0');
                    }
                })
                ->whereIn('status', ['pending', 'rejected']);

            // Handle search
            if ($request->has('search') && ! empty($request->search)) {
                $query->where(function ($q) use ($request) {
                    $q->where('reason', 'like', '%'.$request->search.'%')
                        ->orWhereHas('employee', function ($subQ) use ($request) {
                            $subQ->where('name', 'like', '%'.$request->search.'%');
                        })
                        ->orWhereHas('leaveType', function ($subQ) use ($request) {
                            $subQ->where('name', 'like', '%'.$request->search.'%');
                        });
                });
            }

            // Handle employee filter (list)
            if ($request->has('list_employee_id') && ! empty($request->list_employee_id) && $request->list_employee_id !== 'all') {
                $query->where('employee_id', $request->list_employee_id);
            }

            // Handle leave type filter
            if ($request->has('leave_type_id') && ! empty($request->leave_type_id) && $request->leave_type_id !== 'all') {
                $query->where('leave_type_id', $request->leave_type_id);
            }

            // Handle status filter — default to pending
            $statusFilter = $request->status ?? 'pending';
            if ($statusFilter !== 'all') {
                $query->where('status', $statusFilter);
            }

            // Handle sorting
            if ($request->has('sort_field') && ! empty($request->sort_field)) {
                $sortField = $request->sort_field;
                $sortDirection = $request->sort_direction ?? 'asc';

                if (in_array($sortField, ['start_date', 'end_date', 'created_at'])) {
                    $query->orderBy($sortField, $sortDirection);
                } else {
                    $query->orderBy('id', 'desc');
                }
            } else {
                $query->orderBy('id', 'desc');
            }

            $leaveApplications = $query->paginate($request->per_page ?? 10);

            $workflow = app(LeaveWorkflowService::class);
            $leaveApplications->getCollection()->transform(function ($application) use ($isLegacyApprover, $workflow) {
                if ($application->employee) {
                    $rawAvatar = $application->employee->getRawOriginal('avatar');
                    $application->employee->avatar = check_file($rawAvatar)
                        ? get_file($rawAvatar)
                        : get_file('avatars/avatar.png');
                }
                $pendingApprovals = $application->approvals->whereIn('status', ['pending', 'waiting']);
                $legacyPending = $application->approvals->isEmpty() && $application->status === 'pending' && $isLegacyApprover;
                $application->setAttribute('current_approval_stage', $workflow->currentStage($application) ?? ($legacyPending ? 'hr' : null));
                $application->setAttribute('can_decide', $application->status === 'pending' && ($workflow->canDecide($application, Auth::user()) || $legacyPending));
                return $application;
            });

            // Get employees for filter dropdown
            $employees = $this->getFilteredEmployees();
            $relieverQuery = User::where('type', 'employee')
                ->where('status', 'active')
                ->whereIn('created_by', getCompanyAndUsersId())
                ->whereHas('employee', fn ($query) => $query->where('employee_status', 'active'))
                ->orderBy('name');
            if ($isDepartmentScoped) {
                $access->scopeByEmployee($relieverQuery, $user, 'id', $companyIds);
            }
            $relievers = $relieverQuery->get(['id', 'name']);

            // Get leave types for filter dropdown
            $leaveTypes = LeaveType::whereIn('created_by', getCompanyAndUsersId())
                ->where('status', 'active')
                ->get(['id', 'name', 'color']);

            // ---------------------------------------------------------------
            // Calendar data — week view
            // ---------------------------------------------------------------
            $weekStart = $request->filled('week_start')
                ? Carbon::parse($request->week_start)->startOfDay()
                : Carbon::now()->startOfWeek(Carbon::MONDAY);
            $weekEnd = $weekStart->copy()->endOfWeek(Carbon::SUNDAY);

            $weekDays = [];
            for ($i = 0; $i < 7; $i++) {
                $day = $weekStart->copy()->addDays($i);
                $weekDays[] = [
                    'date'     => $day->format('Y-m-d'),
                    'day'      => $day->format('d'),
                    'day_name' => $day->format('D'),
                    'is_today' => $day->isToday(),
                ];
            }

            $employeeQuery = User::whereIn('created_by', getCompanyAndUsersId())
                ->where('type', 'employee')
                ->whereIn('status', ['active','probation'])
                ->whereHas('employee', function ($q) {
                    $q->where('employee_status', 'active');
                })
                ->with(['employee.designation']);
            if (Auth::user()->can('manage-own-leave-applications') && ! Auth::user()->can('manage-any-leave-applications')) {
                $employeeQuery->where('id', Auth::id());                
            } elseif ($isDepartmentScoped) {
                $access->scopeByEmployee($employeeQuery, $user, 'id', $companyIds);
            }

            if ($request->filled('calendar_employee_id') && $request->calendar_employee_id !== 'all') {
                $employeeQuery->where('id', $request->calendar_employee_id);
            }

            $calendarEmployees = $employeeQuery->select('id', 'name', 'avatar')->with(['employee.designation'])->get();

            $weekLeaves = LeaveApplication::with(['leaveType'])
                ->whereIn('employee_id', $calendarEmployees->pluck('id'))
                ->where('start_date', '<=', $weekEnd->format('Y-m-d'))
                ->where('end_date', '>=', $weekStart->format('Y-m-d'))
                ->where('status', 'approved')
                ->get();

            $employeeRows = $calendarEmployees->map(function ($employee) use ($weekLeaves, $weekDays) {
                $rawAvatar = $employee->getRawOriginal('avatar');
                $avatar    = check_file($rawAvatar) ? get_file($rawAvatar) : get_file('avatars/avatar.png');

                $days = [];
                foreach ($weekDays as $day) {
                    $date  = $day['date'];
                    $leave = $weekLeaves->first(function ($app) use ($employee, $date) {
                        return $app->employee_id === $employee->id
                            && $app->start_date->toDateString() <= $date
                            && $app->end_date->toDateString() >= $date;
                    });
                    $days[] = $leave ? [
                        'has_leave'        => true,
                        'leave_type_name'  => $leave->leaveType?->name,
                        'leave_type_color' => $leave->leaveType?->color ?? '#6b7280',
                        'is_paid'          => (bool) ($leave->leaveType?->is_paid ?? false),
                        'status'           => $leave->status,
                        'reason'           => $leave->reason,
                        'leave_id'         => $leave->id,
                        'employee_id'      => $leave->employee_id,
                        'start_date'       => $leave->start_date->format('Y-m-d'),
                        'end_date'         => $leave->end_date->format('Y-m-d'),
                        'total_days'       => $leave->total_days,
                    ] : ['has_leave' => false];
                }

                return [
                    'id'          => $employee->id,
                    'name'        => $employee->name,
                    'designation' => $employee->employee?->designation?->name ?? null,
                    'avatar'      => $avatar,
                    'days'        => $days,
                ];
            });

            return Inertia::render('hr/leave-applications/index', [
                'leaveApplications' => $leaveApplications,
                'employees'         => $this->getFilteredEmployees(),
                'relievers'          => $relievers,
                'leaveTypes'        => $leaveTypes,
                'filters'           => array_merge($request->all(['search', 'list_employee_id', 'leave_type_id', 'sort_field', 'sort_direction', 'per_page', 'week_start', 'calendar_employee_id']), ['status' => $statusFilter]),
                'employeeRows'      => $employeeRows,
                'weekDays'          => $weekDays,
                'weekStart'         => $weekStart->format('Y-m-d'),
                'monthLabel'        => $weekStart->copy()->addDays(3)->format('F Y'),
                'currentMonthNum'   => (int) $weekStart->copy()->addDays(3)->format('n'),
                'currentYearNum'    => (int) $weekStart->copy()->addDays(3)->format('Y'),
            ]);
        } else {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }
    }

    private function getFilteredEmployees()
    {
        // Get employees for filter dropdown (compatible with getFilteredEmployees logic)
        $companyIds = getCompanyAndUsersId();
        $access = app(StaffAccessService::class);
        $user = Auth::user();
        $employeeQuery = Employee::whereIn('created_by', $companyIds)
            ->whereIn('employee_status', ['active','probation']);

        if (Auth::user()->can('manage-own-leave-applications') && ! Auth::user()->can('manage-any-leave-applications')) {
            $employeeQuery->where('user_id', Auth::id());
        } elseif (($managedDepartmentIds = $access->managedDepartmentIds($user)) !== null) {
            $employeeQuery->whereIn('department_id', $managedDepartmentIds);
        }

        $employees = User::emp()
            ->with('employee')
            ->whereIn('created_by', $companyIds)
            ->where('status', 'active')
            ->whereIn('id', $employeeQuery->pluck('user_id'))
            ->select('id', 'name')
            ->get()
            ->map(function ($user) {
                return [
                    'id' => $user->id,
                    'name' => $user->name,
                    'employee_id' => $user->employee->employee_id ?? '',
                ];
            });

        return $employees;
    }

    private function companyId(): int
    {
        return (int) (getCompanyId(Auth::id()) ?? creatorId());
    }

    private function workflowSettings(): ?LeaveWorkflowSetting
    {
        return LeaveWorkflowSetting::where('company_id', $this->companyId())->first();
    }

    private function isConfiguredHrApprover(User $user): bool
    {
        $settings = $this->workflowSettings();

        return in_array((int) $user->id, array_map('intval', $settings?->hr_approver_ids ?? []), true);
    }

    private function isCompanyLeaveAdministrator(User $user): bool
    {
        return $user->type === 'company'
            && ($user->hasRole('company') || !$user->roles()->exists());
    }

    private function isWorkflowHrOrAdministrator(User $user, ?LeaveWorkflowSetting $settings): bool
    {
        $hrApproverIds = array_map('intval', $settings?->hr_approver_ids ?? []);

        return in_array((int) $user->id, $hrApproverIds, true)
            || $user->hasRole('hr')
            || $this->isCompanyLeaveAdministrator($user);
    }

    private function canOverrideServiceEligibility(User $user): bool
    {
        $settings = $this->workflowSettings();

        return $this->isWorkflowHrOrAdministrator($user, $settings);
    }

    private function notificationResponse(array $failures, string $successMessage)
    {
        if ($failures) {
            return redirect()->back()->with('warning', __('The leave request was saved, but notifications failed for: :recipients', [
                'recipients' => implode(', ', array_unique($failures)),
            ]));
        }

        return redirect()->back()->with('success', $successMessage);
    }

    public function store(Request $request)
    {
        $validated = $request->validate([
            'employee_id' => 'required|exists:users,id',
            'leave_type_id' => 'required|exists:leave_types,id',
            'start_date' => 'required|date|after_or_equal:today',
            'end_date' => 'required|date|after_or_equal:start_date',
            'reason' => 'required|string',
            'attachment' => 'nullable|string',
            'reliever_id' => 'required|exists:users,id',
            'override_service_eligibility' => 'sometimes|boolean',
            'service_eligibility_override_reason' => 'nullable|string|required_if:override_service_eligibility,1|max:2000',
        ]);

        $companyIds = getCompanyAndUsersId();
        if ((int) $validated['employee_id'] !== (int) Auth::id()
            && !Auth::user()->can('manage-any-leave-applications')) {
            return redirect()->back()->with('error', __('You may only submit leave requests for yourself.'));
        }

        $employeeUser = User::where('id', $validated['employee_id'])
            ->where('type', 'employee')
            ->where('status', 'active')
            ->whereIn('created_by', $companyIds)
            ->with('employee')
            ->first();

        if (!$employeeUser || !$employeeUser->employee) {
            return redirect()->back()->with('error', __('Select an active employee with an employment record.'));
        }
        if (!in_array($employeeUser->employee->employee_status, ['active', 'probation'], true)) {
            return redirect()->back()->with('error', __('Leave applications are only available to active employees.'));
        }

        $access = app(StaffAccessService::class);
        $managedDepartmentIds = $access->managedDepartmentIds(Auth::user());
        if ($managedDepartmentIds !== null
            && ! in_array((int) $employeeUser->employee->department_id, $managedDepartmentIds, true)) {
            return redirect()->back()->with('error', __('Department managers may only submit requests for employees in their departments.'));
        }

        if ((int) $validated['employee_id'] === (int) $validated['reliever_id']
            || ! $this->relieverIsAvailable($validated['reliever_id'], $validated['start_date'], $validated['end_date'])) {
            return redirect()->back()->withErrors([
                'reliever_id' => __('Select an active employee who is not on leave during the requested dates.'),
            ])->withInput();
        }

        // Get working days from company settings
        $globalSettings     = settings();
        $workingDaysIndices = json_decode($globalSettings['working_days'] ?? '[1,2,3,4,5]', true);


        // Calculate total working days (excluding non-working days)
        $startDate = Carbon::parse($validated['start_date']);
        $endDate   = Carbon::parse($validated['end_date']);
        $totalDays = 0;
        for ($date = $startDate->copy(); $date->lte($endDate); $date->addDay()) {
            if (in_array($date->dayOfWeek, $workingDaysIndices)) {
                $totalDays++;
            }
        }
        $validated['total_days'] = $totalDays;

        // Get leave policy for this leave type
        $leaveType = LeaveType::where('id', $validated['leave_type_id'])
            ->whereIn('created_by', $companyIds)
            ->first();

        if (!$leaveType) {
            return redirect()->back()->with('error', __('Invalid leave type selected.'));
        }

        $leavePolicy = LeavePolicy::where('leave_type_id', $leaveType->id)
            ->whereIn('created_by', $companyIds)
            ->where('status', 'active')
            ->first();

        if (! $leavePolicy) {
            return redirect()->back()->with('error', __('No active policy found for selected leave type.'));
        }

        // Validate days per application
        if (
            $validated['total_days'] < $leavePolicy->min_days_per_application ||
            $validated['total_days'] > $leavePolicy->max_days_per_application
        ) {
            return redirect()->back()->with(
                'error',
                __('Leave days must be between :min and :max days as per the leave policy.', [
                    'min' => $leavePolicy->min_days_per_application,
                    'max' => $leavePolicy->max_days_per_application,
                ])
            );
        }

        $employeeRecord = $employeeUser->employee;
        $entitlementService = app(LeaveEntitlementService::class);
        $eligible = $entitlementService->isEligible($employeeRecord, $leavePolicy, $validated['start_date']);
        $overrideRequested = (bool) ($validated['override_service_eligibility'] ?? false);
        $overrideAllowed = $this->canOverrideServiceEligibility(Auth::user());

        if ($overrideRequested && !$overrideAllowed) {
            return redirect()->back()->with('error', __('Only the configured HR approvers or company administrator may override service eligibility.'));
        }

        if (!$eligible && (!$overrideRequested || !$overrideAllowed)) {
            $eligibleDate = $employeeRecord->date_of_joining
                ? Carbon::parse($employeeRecord->date_of_joining)->addMonthsNoOverflow((int) $leavePolicy->minimum_service_months)->toDateString()
                : __('a valid joining date is recorded');

            return redirect()->back()->with('error', __('Employee does not meet the :months-month service requirement. Earliest eligible date: :date.', [
                'months' => $leavePolicy->minimum_service_months,
                'date' => $eligibleDate,
            ]));
        }

        $workflowSettings = $this->workflowSettings();
        $department = Department::where('id', $employeeRecord->department_id)
            ->whereIn('created_by', $companyIds)
            ->with('leaveApprover')
            ->first();

        $departmentId = (int) $employeeRecord->department_id;
        $requesterManagesDepartment = $access->canManageDepartment(Auth::user(), $departmentId)
            || $access->canManageDepartment($employeeUser, $departmentId);

        $departmentApprovers = collect();
        if (! $requesterManagesDepartment && $departmentId > 0) {
            $departmentApprovers = $access->managersForDepartment(
                $departmentId,
                $companyIds,
                'approve-leave-applications',
                [$employeeUser->id, Auth::id()]
            );

            $legacyApprover = $department?->leaveApprover;
            if ($legacyApprover
                && $legacyApprover->status === 'active'
                && $legacyApprover->can('approve-leave-applications')
                && ! $access->hasGlobalScope($legacyApprover)
                && ! in_array((int) $legacyApprover->id, [(int) $employeeUser->id, (int) Auth::id()], true)) {
                $departmentApprovers = $departmentApprovers->push($legacyApprover);
            }

            $departmentApprovers = $departmentApprovers->unique('id')->values();
        }

        $hrApproverIds = collect($workflowSettings?->hr_approver_ids ?? [])
            ->map(fn ($id) => (int) $id)
            ->unique()
            ->values();

        $excludedApproverIds = array_values(array_unique(array_merge(
            [(int) $employeeUser->id, (int) Auth::id()],
            $departmentApprovers->pluck('id')->map(fn ($id) => (int) $id)->all()
        )));

        $configuredHrApprovers = User::whereIn('id', $hrApproverIds)
            ->whereIn('created_by', $companyIds)
            ->where('status', 'active')
            ->get()
            ->filter(fn (User $user) => $user->can('approve-leave-applications'));

        $hrApprovers = $access->hrApprovers($companyIds, $excludedApproverIds, 'approve-leave-applications')
            ->merge($configuredHrApprovers)
            ->reject(fn (User $user) => in_array((int) $user->id, $excludedApproverIds, true))
            ->unique('id')
            ->values();

        if ($leavePolicy->requires_approval && $hrApprovers->isEmpty()) {
            return redirect()->back()->with('error', __('Configure at least one active HR approver before accepting leave requests.'));
        }

        // Create the current-year balance using the same entitlement calculation used by balance sync.
        $currentYear = now()->year;
        $leaveBalance = LeaveBalance::where('employee_id', $validated['employee_id'])
            ->where('leave_type_id', $leaveType->id)
            ->where('year', $currentYear)
            ->first();

        if (! $leaveBalance) {
            $allocatedDays = $entitlementService->annualEntitlement($employeeRecord, $leaveType, $leavePolicy, $currentYear);
            $leaveBalance = LeaveBalance::create([
                'employee_id' => $validated['employee_id'],
                'leave_type_id' => $leaveType->id,
                'leave_policy_id' => $leavePolicy->id,
                'year' => $currentYear,
                'allocated_days' => $allocatedDays,
                'used_days' => 0,
                'remaining_days' => $allocatedDays,
                'created_by' => creatorId(),
            ]);
        }

        // Check if enough balance available
        if ($leaveBalance->remaining_days < $validated['total_days']) {
            return redirect()->back()->with(
                'error',
                __('Insufficient leave balance. Available: :available days, Requested: :requested days', [
                    'available' => $leaveBalance->remaining_days,
                    'requested' => $validated['total_days'],
                ])
            );
        }

        // Handle attachment from media library
        $applicationData = [
            'employee_id' => $employeeUser->id,
            'reliever_id' => $validated['reliever_id'],
            'leave_type_id' => $leaveType->id,
            'leave_policy_id' => $leavePolicy->id,
            'start_date' => $validated['start_date'],
            'end_date' => $validated['end_date'],
            'total_days' => $totalDays,
            'reason' => $validated['reason'],
            'attachment' => $request->input('attachment'),
            'status' => $leavePolicy->requires_approval ? 'pending' : 'approved',
            'created_by' => creatorId(),
            'service_eligibility_overridden_by' => !$eligible ? Auth::id() : null,
            'service_eligibility_override_reason' => !$eligible ? $validated['service_eligibility_override_reason'] : null,
        ];

        $leaveApplication = DB::transaction(function () use ($applicationData, $leavePolicy, $departmentApprovers, $hrApprovers) {
            $application = LeaveApplication::create($applicationData);

            if ($leavePolicy->requires_approval) {
                app(LeaveWorkflowService::class)->createApprovals(
                    $application,
                    $departmentApprovers->pluck('id')->all(),
                    $hrApprovers->pluck('id')->all()
                );
            } else {
                $application->createAttendanceRecords();
            }

            return $application->load(['employee.employee', 'leaveType', 'approver']);
        });

        $settings = $workflowSettings ?? new LeaveWorkflowSetting([
            'email_notifications_enabled' => true,
            'sms_notifications_enabled' => false,
        ]);
        $notifier = app(LeaveWorkflowNotifier::class);
        $pendingStageLabel = $departmentApprovers->isNotEmpty() ? 'Pending department approval' : 'Pending HR approval';
        $failures = $notifier->notify(
            $leaveApplication,
            [$employeeUser],
            $leaveApplication->status === 'approved' ? 'Approved' : $pendingStageLabel,
            $settings,
            'Leave Request Status Change'
        );

        if ($leavePolicy->requires_approval) {
            $pendingRecipients = $departmentApprovers->isNotEmpty() ? $departmentApprovers : $hrApprovers;
            $failures = array_merge($failures, $notifier->notify(
                $leaveApplication,
                $pendingRecipients->all(),
                'Pending your approval',
                $settings,
                'New Leave Request'
            ));
        }

        return $this->notificationResponse($failures, __('Leave application created successfully.'));
    }

    private function applyApplicationAccessScope($query, User $user): void
    {
        $companyIds = getCompanyAndUsersId();
        $access = app(StaffAccessService::class);

        if ($access->hasGlobalScope($user)) {
            $query->whereIn('created_by', $companyIds);
        } elseif ($access->managedDepartmentIds($user) !== null) {
            $access->scopeByEmployee($query, $user, 'employee_id', $companyIds);
        } elseif ($user->can('manage-any-leave-applications')) {
            $query->whereIn('created_by', $companyIds);
        } elseif ($user->can('manage-own-leave-applications')) {
            $query->where(function ($own) use ($user) {
                $own->where('created_by', $user->id)
                    ->orWhere('employee_id', $user->id)
                    ->orWhere('approved_by', $user->id);
            });
        } else {
            $query->whereRaw('1 = 0');
        }
    }

    public function update(Request $request, $leaveApplicationId)
    {
        $leaveApplication = LeaveApplication::where('id', $leaveApplicationId)
            ->whereIn('created_by', getCompanyAndUsersId());
        $this->applyApplicationAccessScope($leaveApplication, Auth::user());
        $leaveApplication = $leaveApplication->first();

        if ($leaveApplication) {
            try {
                $validated = $request->validate([
                    'employee_id' => 'required|exists:users,id',
                    'leave_type_id' => 'required|exists:leave_types,id',
                    'start_date' => 'required|date',
                    'end_date' => 'required|date|after_or_equal:start_date',
                    'reason' => 'required|string',
                    'attachment' => 'nullable|string',
                    'reliever_id' => 'required|exists:users,id',
                ]);

                if ((int) $validated['employee_id'] === (int) $validated['reliever_id']
                    || ! $this->relieverIsAvailable($validated['reliever_id'], $validated['start_date'], $validated['end_date'], $leaveApplication->id)) {
                    return redirect()->back()->withErrors([
                        'reliever_id' => __('Select an active employee who is not on leave during the requested dates.'),
                    ])->withInput();
                }

                // Get working days from company settings
                $globalSettings     = settings();
                $workingDaysIndices = json_decode($globalSettings['working_days'] ?? '[1,2,3,4,5]', true);

                // Calculate total working days (excluding non-working days)
                $startDate = Carbon::parse($validated['start_date']);
                $endDate   = Carbon::parse($validated['end_date']);
                $totalDays = 0;
                for ($date = $startDate->copy(); $date->lte($endDate); $date->addDay()) {
                    if (in_array($date->dayOfWeek, $workingDaysIndices)) {
                        $totalDays++;
                    }
                }
                $validated['total_days'] = $totalDays;

                // Get leave policy
                $leavePolicy = LeavePolicy::where('leave_type_id', $validated['leave_type_id'])
                    ->whereIn('created_by', getCompanyAndUsersId())
                    ->where('status', 'active')
                    ->first();

                if (! $leavePolicy) {
                    return redirect()->back()->with('error', __('No active policy found for selected leave type.'));
                }

                $validated['leave_policy_id'] = $leavePolicy->id;

                $access = app(StaffAccessService::class);
                $user = Auth::user();
                $managedDepartmentIds = $access->managedDepartmentIds($user);
                if ($managedDepartmentIds !== null
                    && ! $access->canAccessEmployee($user, (int) $validated['employee_id'], getCompanyAndUsersId())) {
                    return redirect()->back()->with('error', __('You may only manage leave applications for employees in your department.'));
                }
                if ($managedDepartmentIds === null
                    && ! $user->can('manage-any-leave-applications')
                    && (int) $validated['employee_id'] !== (int) $user->id) {
                    return redirect()->back()->with('error', __('You may only submit leave requests for yourself.'));
                }

                // Handle attachment from media library
                if ($request->has('attachment')) {
                    $validated['attachment'] = $request->attachment;
                }

                $leaveApplication->update($validated);

                return redirect()->back()->with('success', __('Leave application updated successfully'));
            } catch (\Exception $e) {
                return redirect()->back()->with('error', $e->getMessage() ?: __('Failed to update leave application'));
            }
        } else {
            return redirect()->back()->with('error', __('Leave application Not Found.'));
        }
    }

    public function destroy($leaveApplicationId)
    {
        $leaveApplication = LeaveApplication::where('id', $leaveApplicationId)
            ->whereIn('created_by', getCompanyAndUsersId());
        $this->applyApplicationAccessScope($leaveApplication, Auth::user());
        $leaveApplication = $leaveApplication->first();

        if ($leaveApplication) {
            try {
                $leaveApplication->delete();

                return redirect()->back()->with('success', __('Leave application deleted successfully'));
            } catch (\Exception $e) {
                return redirect()->back()->with('error', $e->getMessage() ?: __('Failed to delete leave application'));
            }
        } else {
            return redirect()->back()->with('error', __('Leave application Not Found.'));
        }
    }

    public function updateStatus(Request $request, $leaveApplicationId)
    {
        $validated = $request->validate([
            'status' => 'required|in:approved,rejected',
            'manager_comments' => 'nullable|string',
        ]);

        $companyIds = getCompanyAndUsersId();
        $leaveApplication = LeaveApplication::where('id', $leaveApplicationId)
            ->whereIn('created_by', $companyIds);
        $this->applyApplicationAccessScope($leaveApplication, Auth::user());
        $leaveApplication = $leaveApplication->first();

        if (!$leaveApplication) {
            return redirect()->back()->with('error', __('Leave application Not Found.'));
        }

        if ($leaveApplication->status !== 'pending') {
            return redirect()->back()->with('error', __('Only pending leave applications can be decided.'));
        }

        $workflowSettings = $this->workflowSettings();
        $approvalsExist = $leaveApplication->approvals()->exists();
        $result = null;

        try {
            DB::transaction(function () use ($leaveApplication, $validated, $approvalsExist, $workflowSettings, &$result) {
                $application = LeaveApplication::whereKey($leaveApplication->id)->lockForUpdate()->firstOrFail();

                if ($approvalsExist) {
                    $workflow = app(LeaveWorkflowService::class);
                    $stage = $workflow->currentStage($application);

                    if ($stage === 'hr' && $validated['status'] === 'approved') {
                        if (!$this->relieverIsAvailable(
                            $application->reliever_id,
                            $application->start_date,
                            $application->end_date,
                            $application->id
                        )) {
                            throw new \RuntimeException(__('Cannot approve: the selected reliever has another pending or approved leave during these dates.'));
                        }

                        $leaveBalance = LeaveBalance::where('employee_id', $application->employee_id)
                            ->where('leave_type_id', $application->leave_type_id)
                            ->where('year', now()->year)
                            ->lockForUpdate()
                            ->first();

                        if ($leaveBalance && $leaveBalance->remaining_days < $application->total_days) {
                            throw new \RuntimeException(__('Cannot approve: Insufficient leave balance. Available: :available days, Required: :required days', [
                                'available' => $leaveBalance->remaining_days,
                                'required' => $application->total_days,
                            ]));
                        }
                    }

                    $result = $workflow->decide($application, Auth::user(), $validated['status'], $validated['manager_comments'] ?? null);
                    if ($result === 'approved') {
                        $application->refresh()->createAttendanceRecords();
                    }

                    return;
                }

                if (!$this->isWorkflowHrOrAdministrator(Auth::user(), $workflowSettings)) {
                    throw new \RuntimeException(__('Only HR or a company administrator may decide legacy leave requests without approval-stage assignments.'));
                }

                if ($validated['status'] === 'approved') {
                    if (!$this->relieverIsAvailable(
                        $application->reliever_id,
                        $application->start_date,
                        $application->end_date,
                        $application->id
                    )) {
                        throw new \RuntimeException(__('Cannot approve: the selected reliever has another pending or approved leave during these dates.'));
                    }

                    $leaveBalance = LeaveBalance::where('employee_id', $application->employee_id)
                        ->where('leave_type_id', $application->leave_type_id)
                        ->where('year', now()->year)
                        ->lockForUpdate()
                        ->first();

                    if ($leaveBalance && $leaveBalance->remaining_days < $application->total_days) {
                        throw new \RuntimeException(__('Cannot approve: Insufficient leave balance. Available: :available days, Required: :required days', [
                            'available' => $leaveBalance->remaining_days,
                            'required' => $application->total_days,
                        ]));
                    }
                }

                $application->update([
                    'status' => $validated['status'],
                    'manager_comments' => $validated['manager_comments'] ?? null,
                    'approved_by' => Auth::id(),
                    'approved_at' => now(),
                ]);

                if ($validated['status'] === 'approved') {
                    $application->createAttendanceRecords();
                }
                $result = $validated['status'];
            });
        } catch (ValidationException $exception) {
            throw $exception;
        } catch (\Exception $exception) {
            return redirect()->back()->with('error', $exception->getMessage() ?: __('Failed to update leave application status.'));
        }

        $leaveApplication->refresh()->load(['employee.employee', 'leaveType', 'approver']);
        $settings = $workflowSettings ?? new LeaveWorkflowSetting([
            'email_notifications_enabled' => true,
            'sms_notifications_enabled' => false,
        ]);
        $notifier = app(LeaveWorkflowNotifier::class);
        $failures = [];

        if ($result === 'hr_pending') {
            $hrRecipients = User::whereIn('id', $leaveApplication->approvals()
                ->where('stage', 'hr')
                ->where('status', 'pending')
                ->pluck('approver_id'))
                ->whereIn('created_by', $companyIds)
                ->get();
            $failures = array_merge($failures, $notifier->notify(
                $leaveApplication,
                $hrRecipients->all(),
                'Pending your approval',
                $settings,
                'New Leave Request'
            ));
            $failures = array_merge($failures, $notifier->notify(
                $leaveApplication,
                [$leaveApplication->employee],
                'Awaiting final HR approval',
                $settings,
                'Leave Request Status Change'
            ));
        } else {
            $failures = $notifier->notify(
                $leaveApplication,
                [$leaveApplication->employee],
                ucfirst($result),
                $settings,
                'Leave Request Status Change'
            );
        }

        return $this->notificationResponse($failures, __('Leave application status updated successfully.'));
    }

    private function relieverIsAvailable($relieverId, $startDate, $endDate, $excludeApplicationId = null): bool
    {
        $reliever = User::where('id', $relieverId)
            ->where('type', 'employee')
            ->where('status', 'active')
            ->whereIn('created_by', getCompanyAndUsersId())
            ->whereHas('employee', fn ($query) => $query->where('employee_status', 'active'))
            ->first();

        if (! $reliever) {
            return false;
        }

        return ! LeaveApplication::where('employee_id', $reliever->id)
            ->whereIn('status', ['pending', 'approved'])
            ->whereDate('start_date', '<=', $endDate)
            ->whereDate('end_date', '>=', $startDate)
            ->when($excludeApplicationId, fn ($query) => $query->where('id', '!=', $excludeApplicationId))
            ->exists();
    }

    public function calendar(Request $request)
    {
        if (Auth::user()->can('manage-leave-applications')) {

            // Determine week start (Monday) — default to current week
            $weekStart = $request->filled('week_start')
                ? Carbon::parse($request->week_start)->startOfDay()
                : Carbon::now()->startOfWeek(Carbon::MONDAY);

            $weekEnd = $weekStart->copy()->endOfWeek(Carbon::SUNDAY);
            $access = app(StaffAccessService::class);
            $managedDepartmentIds = $access->managedDepartmentIds(Auth::user());

            // Build 7 day headers for the week
            $weekDays = [];
            for ($i = 0; $i < 7; $i++) {
                $day = $weekStart->copy()->addDays($i);
                $weekDays[] = [
                    'date'     => $day->format('Y-m-d'),
                    'day'     => $day->format('d'),
                    'day_name' => $day->format('D'),
                    'is_today' => $day->isToday(),
                ];
            }

            // Get all active employees
            $employeeQuery = User::whereIn('created_by', getCompanyAndUsersId())
                ->where('type', 'employee')
                ->where('status', 'active')
                ->with('employee');

            if ($managedDepartmentIds !== null) {
                $access->scopeByEmployee($employeeQuery, Auth::user(), 'id', getCompanyAndUsersId());
            } elseif (Auth::user()->can('manage-own-leave-applications') && ! Auth::user()->can('manage-any-leave-applications')) {
                $employeeQuery->where('id', Auth::id());
            }

            // Employee filter
            if ($request->filled('employee_id') && $request->employee_id !== 'all') {
                $employeeQuery->where('id', $request->employee_id);
            }

            $employees = $employeeQuery->select('id', 'name', 'avatar')->get();

            // Fetch leave applications overlapping this week
            $leaveApplications = LeaveApplication::with(['leaveType'])
                ->whereIn('employee_id', $employees->pluck('id'))
                ->where('start_date', '<=', $weekEnd->format('Y-m-d'))
                ->where('end_date', '>=', $weekStart->format('Y-m-d'))
                ->whereIn('status', ['approved', 'pending'])
                ->get();

            // Build employee rows with leave data per day
            $employeeRows = $employees->map(function ($employee) use ($leaveApplications, $weekDays) {
                $rawAvatar = $employee->getRawOriginal('avatar');
                $avatar    = check_file($rawAvatar) ? get_file($rawAvatar) : get_file('avatars/avatar.png');

                $days = [];
                foreach ($weekDays as $day) {
                    $date = $day['date'];

                    // Find leave for this employee on this date
                    $leave = $leaveApplications->first(function ($app) use ($employee, $date) {
                        return $app->employee_id === $employee->id
                            && $app->start_date->toDateString() <= $date
                            && $app->end_date->toDateString() >= $date;
                    });

                    $days[] = $leave ? [
                        'has_leave'       => true,
                        'leave_type_name' => $leave->leaveType?->name,
                        'leave_type_color'=> $leave->leaveType?->color ?? '#6b7280',
                        'status'          => $leave->status,
                        'reason'          => $leave->reason,
                        'leave_id'        => $leave->id,
                    ] : ['has_leave' => false];
                }

                return [
                    'id'          => $employee->id,
                    'name'        => $employee->name,
                    'designation' => $employee->employee?->designation?->name ?? null,
                    'avatar'      => $avatar,
                    'days'        => $days,
                ];
            });

            return Inertia::render('hr/leave-applications/calendar', [
                'employeeRows'  => $employeeRows,
                'weekDays'      => $weekDays,
                'weekStart'     => $weekStart->format('Y-m-d'),
                'weekEnd'       => $weekEnd->format('Y-m-d'),
                'monthLabel'    => $weekStart->format('F Y'),
                'employees'     => $this->getFilteredEmployees(),
                'filters'       => $request->only(['week_start', 'employee_id']),
            ]);
        } else {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }
    }

    public function export()
    {
        if (Auth::user()->can('export-leave-applications')) {
            try {
                $query = LeaveApplication::with(['employee', 'leaveType', 'approver']);
                $this->applyApplicationAccessScope($query, Auth::user());
                $leaveApplications = $query->get();

                $fileName = 'leave_applications_'.date('Y-m-d_His').'.csv';
                $headers = [
                    'Content-Type' => 'text/csv',
                    'Content-Disposition' => 'attachment; filename="'.$fileName.'"',
                ];

                $callback = function () use ($leaveApplications) {
                    $file = fopen('php://output', 'w');
                    fputcsv($file, [
                        'Employee',
                        'Leave Type',
                        'Start Date',
                        'End Date',
                        'Total Days',
                        'Reason',
                        'Status',
                        'Approved By',
                        'Approved At',
                        'Manager Comments',
                        'Applied On',
                    ]);

                    foreach ($leaveApplications as $application) {
                        fputcsv($file, [
                            $application->employee->name ?? '',
                            $application->leaveType->name ?? '',
                            $application->start_date ? date('Y-m-d', strtotime($application->start_date)) : '',
                            $application->end_date ? date('Y-m-d', strtotime($application->end_date)) : '',
                            $application->total_days ?? '',
                            $application->reason ?? '',
                            $application->status ?? '',
                            $application->approver->name ?? '',
                            $application->approved_at ?? '',
                            $application->manager_comments ?? '',
                            $application->created_at ?? '',
                        ]);
                    }
                    fclose($file);
                };

                return response()->stream($callback, 200, $headers);
            } catch (\Exception $e) {
                return response()->json(['message' => __('Failed to export leave applications: :message', ['message' => $e->getMessage()])], 500);
            }
        } else {
            return response()->json(['message' => __('Permission Denied.')], 403);
        }
    }
}
