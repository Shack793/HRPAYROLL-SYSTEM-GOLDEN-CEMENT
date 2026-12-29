<?php

namespace App\Http\Controllers;

use App\Models\AttendanceRegularization;
use App\Models\AttendanceRecord;
use App\Models\Employee;
use App\Models\User;
use App\Services\ApprovalWorkflowService;
use App\Services\StaffAccessService;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\Auth;
use Illuminate\Support\Facades\DB;
use Inertia\Inertia;

class AttendanceRegularizationController extends Controller
{
    private function applyAccessScope($query, User $user): void
    {
        $companyIds = getCompanyAndUsersId();
        $access = app(StaffAccessService::class);

        if ($access->hasGlobalScope($user)) {
            $query->whereIn('created_by', $companyIds);
        } elseif ($access->managedDepartmentIds($user) !== null) {
            $access->scopeByEmployee($query, $user, 'employee_id', $companyIds);
        } elseif ($user->can('manage-any-attendance-regularizations')) {
            $query->whereIn('created_by', $companyIds);
        } elseif ($user->can('manage-own-attendance-regularizations')) {
            $query->where(function ($own) use ($user) {
                $own->where('created_by', $user->id)
                    ->orWhere('employee_id', $user->id)
                    ->orWhere('approved_by', $user->id);
            });
        } else {
            $query->whereRaw('1 = 0');
        }
    }

    public function index(Request $request)
    {
        if (Auth::user()->can('manage-attendance-regularizations')) {
            $access = app(StaffAccessService::class);
            $user = Auth::user();
            $workflow = app(ApprovalWorkflowService::class);

            $query = AttendanceRegularization::with(['employee.employee', 'attendanceRecord', 'approver', 'creator', 'approvalSteps.approver', 'approvalSteps.department'])
                ->whereIn('created_by', getCompanyAndUsersId());
            $this->applyAccessScope($query, $user);

            // Handle search
            if ($request->has('search') && !empty($request->search)) {
                $query->where(function ($q) use ($request) {
                    $q->where('reason', 'like', '%' . $request->search . '%')
                        ->orWhereHas('employee', function ($subQ) use ($request) {
                            $subQ->where('name', 'like', '%' . $request->search . '%');
                        });
                });
            }

            // Handle employee filter
            if ($request->has('employee_id') && !empty($request->employee_id) && $request->employee_id !== 'all') {
                $query->where('employee_id', $request->employee_id);
            }

            // Handle date range filter
            if ($request->has('date_from') && !empty($request->date_from)) {
                $query->where('date', '>=', $request->date_from);
            }
            if ($request->has('date_to') && !empty($request->date_to)) {
                $query->where('date', '<=', $request->date_to);
            }

            $statusCounts = [
                'all'      => (clone $query)->count(),
                'pending'  => (clone $query)->where('status', 'pending')->count(),
                'approved' => (clone $query)->where('status', 'approved')->count(),
                'rejected' => (clone $query)->where('status', 'rejected')->count(),
            ];

            // Handle status filter
            if ($request->has('status') && !empty($request->status) && $request->status !== 'all') {
                $query->where('status', $request->status);
            }

            // Handle sorting
            if ($request->has('sort_field') && !empty($request->sort_field)) {
                $sortField = $request->sort_field;
                $sortDirection = $request->sort_direction ?? 'asc';

                if (in_array($sortField, ['date', 'created_at'])) {
                    $query->orderBy($sortField, $sortDirection);
                } else {
                    $query->orderBy('created_at', 'desc');
                }
            } else {
                $query->orderBy('id', 'desc');
            }

            $regularizations = $query->paginate($request->per_page ?? 9);

            // Load avatar dynamically — same pattern as AttendanceRecordController
            $regularizations->getCollection()->transform(function ($record) use ($workflow, $user) {
                if ($record->employee) {
                    $rawAvatar = $record->employee->getRawOriginal('avatar');
                    $record->employee->avatar = check_file($rawAvatar)
                        ? get_file($rawAvatar)
                        : get_file('avatars/avatar.png');
                }

                $currentStage = $workflow->currentStage($record);
                $hasSteps = $record->approvalSteps->isNotEmpty();
                $record->setAttribute('current_approval_stage', $currentStage);
                $record->setAttribute('approval_steps_payload', $workflow->stepPayload($record));
                $record->setAttribute('can_decide', $record->status === 'pending'
                    && $hasSteps
                    && ($workflow->canDecide($record, $user, 'approval', 'approve-attendance-regularizations', 'approve-attendance-regularizations')
                        || $workflow->canDecide($record, $user, 'approval', 'reject-attendance-regularizations', 'reject-attendance-regularizations')));
                $record->setAttribute('can_decide_approve', $record->status === 'pending'
                    && $hasSteps
                    && $workflow->canDecide($record, $user, 'approval', 'approve-attendance-regularizations', 'approve-attendance-regularizations'));
                $record->setAttribute('can_decide_reject', $record->status === 'pending'
                    && $hasSteps
                    && $workflow->canDecide($record, $user, 'approval', 'reject-attendance-regularizations', 'reject-attendance-regularizations'));

                return $record;
            });

            $employees = $this->getFilteredEmployees();

            // Get attendance records for form dropdown
            $attendanceRecordsQuery = AttendanceRecord::whereIn('created_by', getCompanyAndUsersId())
                ->with('employee')
                ->orderBy('date', 'desc')
                ->take(50);
            if ($access->managedDepartmentIds($user) !== null) {
                $access->scopeByEmployee($attendanceRecordsQuery, $user, 'employee_id', getCompanyAndUsersId());
            } elseif ($user->can('manage-own-attendance-regularizations') && ! $user->can('manage-any-attendance-regularizations')) {
                $attendanceRecordsQuery->where('employee_id', $user->id);
            }
            $attendanceRecords = $attendanceRecordsQuery->get();

            $statsQuery = AttendanceRegularization::whereIn('created_by', getCompanyAndUsersId());
            $this->applyAccessScope($statsQuery, $user);

            $summaryStats = [
                'total'    => (clone $statsQuery)->count(),
                'pending'  => (clone $statsQuery)->where('status', 'pending')->count(),
                'approved' => (clone $statsQuery)->where('status', 'approved')->count(),
                'rejected' => (clone $statsQuery)->where('status', 'rejected')->count(),
            ];

            return Inertia::render('hr/attendance-regularizations/index', [
                'regularizations'  => $regularizations,
                'employees'        => $this->getFilteredEmployees(),
                'attendanceRecords' => $attendanceRecords,
                'statusCounts'     => $statusCounts,
                'filters'          => $request->all(['search', 'employee_id', 'status', 'date_from', 'date_to', 'sort_field', 'sort_direction', 'per_page']),
                'summaryStats'     => $summaryStats,
            ]);
        } else {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }
    }
    private function getFilteredEmployees()
    {
        // Get employees for filter dropdown (compatible with getFilteredEmployees logic)
        $access = app(StaffAccessService::class);
        $user = Auth::user();
        $employeeQuery = Employee::whereIn('created_by', getCompanyAndUsersId());

        if ($access->managedDepartmentIds($user) !== null) {
            $employeeQuery->whereIn('department_id', $access->managedDepartmentIds($user));
        } elseif ($user->can('manage-own-attendance-regularizations') && !$user->can('manage-any-attendance-regularizations')) {
            $employeeQuery->where('user_id', $user->id);
        }

        $employees = User::emp()
            ->with('employee')
            ->whereIn('created_by', getCompanyAndUsersId())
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

    public function store(Request $request)
    {
        $validated = $request->validate([
            'employee_id' => 'required|exists:users,id',
            'attendance_record_id' => 'required|exists:attendance_records,id',
            'requested_clock_in' => 'nullable|date_format:H:i',
            'requested_clock_out' => 'nullable|date_format:H:i',
            'reason' => 'required|string',
        ]);

        $validated['created_by'] = creatorId();

        $companyIds = getCompanyAndUsersId();
        $user = Auth::user();
        $access = app(StaffAccessService::class);
        $managedDepartmentIds = $access->managedDepartmentIds($user);

        if ($managedDepartmentIds !== null && ! $access->canAccessEmployee($user, (int) $validated['employee_id'], $companyIds)) {
            return redirect()->back()->with('error', __('You may only submit requests for employees in your department.'));
        }
        if ($managedDepartmentIds === null
            && ! $user->can('manage-any-attendance-regularizations')
            && (int) $validated['employee_id'] !== (int) $user->id) {
            return redirect()->back()->with('error', __('You can only submit a regularization request for yourself.'));
        }

        // Get attendance record to populate original times and date
        $attendanceRecord = AttendanceRecord::where('id', $validated['attendance_record_id'])
            ->whereIn('created_by', $companyIds)
            ->first();
        if (!$attendanceRecord) {
            return redirect()->back()->with('error', __('Attendance record not found.'));
        }
        if ((int) $attendanceRecord->employee_id !== (int) $validated['employee_id']) {
            return redirect()->back()->with('error', __('The attendance record does not belong to the selected employee.'));
        }

        $employeeRecord = Employee::where('user_id', $validated['employee_id'])
            ->whereIn('created_by', $companyIds)
            ->first();
        if (! $employeeRecord || ! $employeeRecord->department_id) {
            return redirect()->back()->with('error', __('The selected employee has no department assignment.'));
        }

        $validated['date'] = $attendanceRecord->date;
        $validated['original_clock_in'] = $attendanceRecord->clock_in;
        $validated['original_clock_out'] = $attendanceRecord->clock_out;
        $validated['status'] = 'pending';

        // Check if regularization already exists for this record
        $exists = AttendanceRegularization::where('attendance_record_id', $validated['attendance_record_id'])
            ->whereIn('created_by', $companyIds)
            ->exists();

        if ($exists) {
            return redirect()->back()->with('error', __('Regularization request already exists for this attendance record.'));
        }

        try {
            DB::transaction(function () use ($validated, $user, $employeeRecord) {
                $regularization = AttendanceRegularization::create($validated);
                $result = app(ApprovalWorkflowService::class)->createSteps(
                    $regularization,
                    'approval',
                    [(int) $employeeRecord->department_id],
                    $user,
                    'approve-attendance-regularizations',
                    'approve-attendance-regularizations',
                    null,
                    [(int) $validated['employee_id']]
                );

                if (! $result['hr_steps']) {
                    throw new \RuntimeException(__('Configure at least one active HR approver before accepting regularization requests.'));
                }
            });
        } catch (\Exception $e) {
            return redirect()->back()->with('error', $e->getMessage() ?: __('Failed to create regularization request.'));
        }

        return redirect()->back()->with('success', __('Regularization request created successfully.'));
    }

    public function update(Request $request, $regularizationId)
    {
        if (!Auth::user()->can('edit-attendance-regularizations')) {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }

        $query = AttendanceRegularization::where('id', $regularizationId)
            ->whereIn('created_by', getCompanyAndUsersId());
        $this->applyAccessScope($query, Auth::user());
        $regularization = $query->first();

        if ($regularization) {
            try {
                // Only allow updates if status is pending and no approval decision has been made
                if ($regularization->status !== 'pending') {
                    return redirect()->back()->with('error', __('Cannot update processed regularization request.'));
                }
                if ($regularization->approvalSteps()->whereIn('status', ['approved', 'rejected'])->exists()) {
                    return redirect()->back()->with('error', __('Cannot update a regularization request after an approval decision has been made.'));
                }

                $validated = $request->validate([
                    'employee_id' => 'required|exists:users,id',
                    'attendance_record_id' => 'required|exists:attendance_records,id',
                    'requested_clock_in' => 'nullable|date_format:H:i',
                    'requested_clock_out' => 'nullable|date_format:H:i',
                    'reason' => 'required|string',
                ]);

                $access = app(StaffAccessService::class);
                $user = Auth::user();
                $managedDepartmentIds = $access->managedDepartmentIds($user);
                if ($managedDepartmentIds !== null
                    && ! $access->canAccessEmployee($user, (int) $validated['employee_id'], getCompanyAndUsersId())) {
                    return redirect()->back()->with('error', __('You may only submit requests for employees in your department.'));
                }
                if ($managedDepartmentIds === null
                    && ! $user->can('manage-any-attendance-regularizations')
                    && (int) $validated['employee_id'] !== (int) $user->id) {
                    return redirect()->back()->with('error', __('You can only submit a regularization request for yourself.'));
                }
                if ((int) $validated['employee_id'] !== (int) $regularization->employee_id) {
                    return redirect()->back()->with('error', __('The employee on a regularization request cannot be changed.'));
                }

                $regularization->update($validated);

                return redirect()->back()->with('success', __('Regularization request updated successfully'));
            } catch (\Exception $e) {
                return redirect()->back()->with('error', $e->getMessage() ?: __('Failed to update regularization request'));
            }
        } else {
            return redirect()->back()->with('error', __('Regularization request Not Found.'));
        }
    }

    public function destroy($regularizationId)
    {
        if (!Auth::user()->can('delete-attendance-regularizations')) {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }

        $query = AttendanceRegularization::where('id', $regularizationId)
            ->whereIn('created_by', getCompanyAndUsersId());
        $this->applyAccessScope($query, Auth::user());
        $regularization = $query->first();

        if ($regularization) {
            try {
                // Only allow deletion if status is pending
                if ($regularization->status !== 'pending') {
                    return redirect()->back()->with('error', __('Cannot delete processed regularization request.'));
                }
                if ($regularization->approvalSteps()->whereIn('status', ['approved', 'rejected'])->exists()) {
                    return redirect()->back()->with('error', __('Cannot delete a regularization request after an approval decision has been made.'));
                }

                $regularization->delete();
                return redirect()->back()->with('success', __('Regularization request deleted successfully'));
            } catch (\Exception $e) {
                return redirect()->back()->with('error', $e->getMessage() ?: __('Failed to delete regularization request'));
            }
        } else {
            return redirect()->back()->with('error', __('Regularization request Not Found.'));
        }
    }

    public function updateStatus(Request $request, $regularizationId)
    {
        $validated = $request->validate([
            'status' => 'required|in:approved,rejected',
            'manager_comments' => 'nullable|string',
        ]);

        $permission = $validated['status'] === 'approved'
            ? 'approve-attendance-regularizations'
            : 'reject-attendance-regularizations';

        if (!Auth::user()->can($permission)) {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }

        $query = AttendanceRegularization::where('id', $regularizationId)
            ->whereIn('created_by', getCompanyAndUsersId());
        $this->applyAccessScope($query, Auth::user());
        $regularization = $query->first();

        if ($regularization) {
            try {
                if ($regularization->status !== 'pending') {
                    return redirect()->back()->with('error', __('This regularization request has already been processed.'));
                }

                $workflow = app(ApprovalWorkflowService::class);
                $hasSteps = $regularization->approvalSteps()->exists();

                if (! $hasSteps) {
                    if (! app(StaffAccessService::class)->hasGlobalScope(Auth::user())) {
                        return redirect()->back()->with('error', __('Only HR or a company administrator may decide legacy regularization requests.'));
                    }

                    $regularization->update([
                        'status' => $validated['status'],
                        'manager_comments' => $validated['manager_comments'],
                        'approved_by' => Auth::id(),
                        'approved_at' => now(),
                    ]);
                    if ($validated['status'] === 'approved') {
                        $regularization->applyToAttendanceRecord();
                    }

                    return redirect()->back()->with('success', __('Regularization request status updated successfully'));
                }

                $result = DB::transaction(function () use ($workflow, $regularization, $validated, $permission) {
                    $result = $workflow->decide(
                        $regularization,
                        Auth::user(),
                        $validated['status'],
                        $validated['manager_comments'] ?? null,
                        'approval',
                        $permission,
                        $permission
                    );

                    if ($result === 'rejected') {
                        $regularization->update([
                            'status' => 'rejected',
                            'manager_comments' => $validated['manager_comments'],
                            'approved_by' => Auth::id(),
                            'approved_at' => now(),
                        ]);
                    } elseif ($result === 'approved') {
                        $regularization->update([
                            'status' => 'approved',
                            'manager_comments' => $validated['manager_comments'],
                            'approved_by' => Auth::id(),
                            'approved_at' => now(),
                        ]);
                        $regularization->refresh()->applyToAttendanceRecord();
                    } else {
                        $regularization->update([
                            'manager_comments' => $validated['manager_comments'],
                        ]);
                    }

                    return $result;
                });

                $message = match ($result) {
                    'hr_pending' => __('Department approval recorded. Awaiting HR approval.'),
                    'department_pending' => __('Approval recorded. Awaiting other department approvals.'),
                    default => __('Regularization request status updated successfully'),
                };

                return redirect()->back()->with('success', $message);
            } catch (\Exception $e) {
                return redirect()->back()->with('error', $e->getMessage() ?: __('Failed to update regularization request status'));
            }
        } else {
            return redirect()->back()->with('error', __('Regularization request Not Found.'));
        }
    }

    public function getEmployeeAttendance($employeeId)
    {
        try {
            $access = app(StaffAccessService::class);
            $user = Auth::user();
            if ($access->managedDepartmentIds($user) !== null
                && ! $access->canAccessEmployee($user, (int) $employeeId, getCompanyAndUsersId())) {
                return response()->json(['error' => __('You do not have access to this employee.')], 403);
            }

            // Get attendance records for the last 30 days
            $query = AttendanceRecord::where('employee_id', $employeeId)
                ->whereIn('created_by', getCompanyAndUsersId())
                ->with('employee')
                ->orderBy('date', 'desc');

            if (!isDemo()) {
                $query->whereDate('date', '>=', now()->subDays(30));
            }

            $attendanceRecords = $query->get([
                    'id',
                    'employee_id',
                    'date',
                    'clock_in',
                    'clock_out',
                    'status',
                    'is_late',
                    'is_early_departure'
                ]);

            $datesForDropdown = $attendanceRecords->map(function ($record) {
                return [
                    'label' => $record->date->format('d/m/Y'),
                    'value' => $record->id,
                ];
            });


            return response()->json($datesForDropdown);
        } catch (\Exception $e) {
            return response()->json(['error' => $e->getMessage()], 500);
        }
    }
}
