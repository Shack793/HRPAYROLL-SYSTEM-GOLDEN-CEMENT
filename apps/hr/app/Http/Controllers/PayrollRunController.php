<?php

namespace App\Http\Controllers;

use App\Models\Employee;
use App\Models\EmployeeSalary;
use App\Models\PayrollEntry;
use App\Models\PayrollRun;
use App\Models\Payslip;
use App\Services\ApprovalWorkflowService;
use App\Services\StaffAccessService;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\Auth;
use Illuminate\Support\Facades\DB;
use Illuminate\Support\Facades\Storage;
use Illuminate\Support\Facades\Validator;
use Illuminate\Validation\ValidationException;
use Inertia\Inertia;
use Carbon\Carbon;

class PayrollRunController extends Controller
{
    private function applyRunAccessScope($query, $user): void
    {
        $companyIds = getCompanyAndUsersId();
        $access = app(StaffAccessService::class);
        $managedDepartmentIds = $access->managedDepartmentIds($user);

        if ($access->hasGlobalScope($user)) {
            $query->whereIn('created_by', $companyIds);
        } elseif ($managedDepartmentIds !== null) {
            $employeeIds = $access->employeeUserIdsForDepartments($managedDepartmentIds, $companyIds);
            $query->where(function ($q) use ($employeeIds, $user) {
                $q->where('created_by', $user->id);
                if (! empty($employeeIds)) {
                    $q->orWhereHas('payrollEntries', function ($entryQuery) use ($employeeIds) {
                        $entryQuery->whereIn('employee_id', $employeeIds);
                    });
                }
            });
        } elseif ($user->can('manage-any-payroll-runs')) {
            $query->whereIn('created_by', $companyIds);
        } elseif ($user->can('manage-own-payroll-runs')) {
            $query->where('created_by', $user->id);
        } else {
            $query->whereRaw('1 = 0');
        }
    }

    private function departmentIdsForRun(PayrollRun $payrollRun): array
    {
        $employeeIds = PayrollEntry::where('payroll_run_id', $payrollRun->id)
            ->pluck('employee_id')
            ->unique()
            ->values()
            ->all();

        if (empty($employeeIds)) {
            return [];
        }

        return Employee::whereIn('user_id', $employeeIds)
            ->whereIn('created_by', getCompanyAndUsersId())
            ->pluck('department_id')
            ->filter()
            ->map(fn ($id) => (int) $id)
            ->unique()
            ->values()
            ->all();
    }

    private function eligibleEmployeesQuery($user)
    {
        $companyIds = getCompanyAndUsersId();
        $access = app(StaffAccessService::class);
        $managedDepartmentIds = $access->managedDepartmentIds($user);
        $salaryEmployeeIds = EmployeeSalary::where('is_active', true)
            ->pluck('employee_id')
            ->all();

        return \App\Models\User::query()
            ->with(['employee.department:id,name'])
            ->where('type', 'employee')
            ->whereIn('created_by', $companyIds)
            ->whereIn('id', $salaryEmployeeIds)
            ->whereHas('employee', function ($query) use ($managedDepartmentIds) {
                $query->whereIn('employee_status', ['active', 'probation'])
                    ->where('base_salary', '>', 0);
                if ($managedDepartmentIds !== null) {
                    $query->whereIn('department_id', $managedDepartmentIds);
                }
            })
            ->orderBy('name');
    }

    public function index(Request $request)
    {
        if (Auth::user()->can('manage-payroll-runs')) {
            $pivotDate = !empty($request->selected_date) ? Carbon::parse($request->selected_date) : Carbon::today();
            $monthLabel = $pivotDate->format('F Y');

            $months = [];
            for ($m = 1; $m <= 12; $m++) {
                $monthDate = Carbon::createFromDate($pivotDate->year, $m, 1);
                $months[] = [
                    'date'             => $monthDate->format('Y-m-d'),
                    'month_code'       => $monthDate->format('Y-m'),
                    'month_num'        => $monthDate->format('m'),
                    'month_name'       => $monthDate->format('M'),
                    'full_name'        => $monthDate->format('F'),
                    'is_current_month' => $monthDate->format('Y-m') === Carbon::today()->format('Y-m'),
                ];
            }

            $query = PayrollRun::with(['creator']);
            $this->applyRunAccessScope($query, Auth::user());

            // Handle search
            if ($request->has('search') && ! empty($request->search)) {
                $query->where(function ($q) use ($request) {
                    $q->where('title', 'like', '%'.$request->search.'%')
                        ->orWhere('notes', 'like', '%'.$request->search.'%');
                });
            }

            // Handle month filter
            $startOfMonth = $pivotDate->copy()->startOfMonth()->format('Y-m-d');
            $endOfMonth   = $pivotDate->copy()->endOfMonth()->format('Y-m-d');
            $query->where(function ($q) use ($startOfMonth, $endOfMonth) {
                $q->whereBetween('pay_period_start', [$startOfMonth, $endOfMonth])
                    ->orWhereBetween('pay_period_end', [$startOfMonth, $endOfMonth])
                    ->orWhereBetween('pay_date', [$startOfMonth, $endOfMonth]);
            });

            // Handle date range filter
            if ($request->has('date_from') && ! empty($request->date_from)) {
                $query->where('pay_period_start', '>=', $request->date_from);
            }
            if ($request->has('date_to') && ! empty($request->date_to)) {
                $query->where('pay_period_end', '<=', $request->date_to);
            }
            $counts = (clone $query)->selectRaw('status, count(*) as total')->groupBy('status')->pluck('total', 'status');

            $statusCounts = [
                'all'        => (clone $query)->count(),
                'draft'      => (int) ($counts['draft'] ?? 0),
                'processing' => (int) ($counts['processing'] ?? 0),
                'completed'  => (int) ($counts['completed'] ?? 0),
                'published'  => (int) ($counts['published'] ?? 0),
                'paid'       => (int) ($counts['paid'] ?? 0),
                'cancelled'  => (int) ($counts['cancelled'] ?? 0),
            ];

            // Handle status filter
            if ($request->has('status') && ! empty($request->status) && $request->status !== '_empty_') {
                $query->where('status', $request->status);
            }

            // Handle sorting
            if ($request->has('sort_field') && ! empty($request->sort_field)) {
                $sortField = $request->sort_field;
                $sortDirection = $request->sort_direction ?? 'asc';

                if ($sortField === 'pay_date') {
                    $query->orderBy('pay_date', $sortDirection);
                } else {
                    $query->orderBy('pay_period_start', 'desc');
                }
            } else {
                $query->orderBy('id', 'desc');
            }

            $payrollRuns = $query->paginate($request->per_page ?? 10);
            $workflow = app(ApprovalWorkflowService::class);
            $user = Auth::user();
            $payrollRuns->getCollection()->transform(function ($run) use ($workflow, $user) {
                $approvalStage = $workflow->currentStage($run, 'approval');
                $reversalStage = $workflow->currentStage($run, 'reversal');
                $run->setAttribute('current_approval_stage', $approvalStage);
                $run->setAttribute('has_pending_reversal', $reversalStage !== null);
                $run->setAttribute('can_decide_approval_approve', $run->status === 'processing' && $approvalStage !== null
                    && $workflow->canDecide($run, $user, 'approval', 'manage-payroll-runs', 'manage-payroll-runs'));
                $run->setAttribute('can_decide_approval_reject', $run->status === 'processing' && $approvalStage !== null
                    && $workflow->canDecide($run, $user, 'approval', 'manage-payroll-runs', 'manage-payroll-runs'));
                $run->setAttribute('can_decide_reversal_approve', $reversalStage !== null
                    && $workflow->canDecide($run, $user, 'reversal', 'reverse-payroll-runs', 'manage-payroll-runs'));
                $run->setAttribute('can_decide_reversal_reject', $reversalStage !== null
                    && $workflow->canDecide($run, $user, 'reversal', 'reverse-payroll-runs', 'manage-payroll-runs'));
                return $run;
            });

            return Inertia::render('hr/payroll-runs/index', [
                'payrollRuns'   => $payrollRuns,
                'statusCounts'  => $statusCounts,
                'hasSampleFile' => file_exists(storage_path('uploads/sample/sample-payroll-run.xlsx')),
                'filters'       => $request->all(['search', 'status', 'date_from', 'date_to', 'sort_field', 'sort_direction', 'per_page', 'selected_date']),
                'monthLabel'    => $monthLabel,
                'selectedDate'  => $pivotDate->copy()->startOfMonth()->format('Y-m-d'),
                'months'        => $months,
            ]);
        } else {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }
    }

    public function show($payrollRunId)
    {
        if (Auth::user()->can('view-payroll-runs')) {
            $query = PayrollRun::where('id', $payrollRunId)
                ->whereIn('created_by', getCompanyAndUsersId())
                ->with(['payrollEntries.employee.employee']);
            $this->applyRunAccessScope($query, Auth::user());
            $payrollRun = $query->first();

            if (! $payrollRun) {
                return redirect()->back()->with('error', __('Payroll run not found.'));
            }

            $access = app(StaffAccessService::class);
            $user = Auth::user();
            $managedDepartmentIds = $access->managedDepartmentIds($user);

            $entries = $payrollRun->payrollEntries;
            if ($managedDepartmentIds !== null) {
                $employeeIds = $access->employeeUserIdsForDepartments($managedDepartmentIds, getCompanyAndUsersId());
                $entries = $entries->whereIn('employee_id', $employeeIds)->values();
                $payrollRun->setRelation('payrollEntries', $entries);
                $payrollRun->setAttribute('employee_count', $entries->count());
                $payrollRun->setAttribute('total_gross_pay', $entries->sum('gross_pay'));
                $payrollRun->setAttribute('total_deductions', $entries->sum('total_deductions'));
                $payrollRun->setAttribute('total_net_pay', $entries->sum('net_pay'));
                $payrollRun->setAttribute('is_department_scoped', true);
            }

            // Process employee avatars
            foreach ($payrollRun->payrollEntries as $entry) {
                if ($entry->employee) {
                    $entry->employee->avatar = check_file($entry->employee->avatar)
                        ? get_file($entry->employee->avatar)
                        : get_file('avatars/avatar.png');
                }
            }

            $workflow = app(ApprovalWorkflowService::class);
            $approvalStage = $workflow->currentStage($payrollRun, 'approval');
            $reversalStage = $workflow->currentStage($payrollRun, 'reversal');
            $payrollRun->setAttribute('current_approval_stage', $approvalStage);
            $payrollRun->setAttribute('approval_steps_payload', $workflow->stepPayload($payrollRun, 'approval'));
            $payrollRun->setAttribute('reversal_steps_payload', $workflow->stepPayload($payrollRun, 'reversal'));
            $payrollRun->setAttribute('has_pending_reversal', $reversalStage !== null);
            $payrollRun->setAttribute('can_decide_approval_approve', $payrollRun->status === 'processing' && $approvalStage !== null
                && $workflow->canDecide($payrollRun, $user, 'approval', 'manage-payroll-runs', 'manage-payroll-runs'));
            $payrollRun->setAttribute('can_decide_approval_reject', $payrollRun->status === 'processing' && $approvalStage !== null
                && $workflow->canDecide($payrollRun, $user, 'approval', 'manage-payroll-runs', 'manage-payroll-runs'));
            $payrollRun->setAttribute('can_decide_reversal_approve', $reversalStage !== null
                && $workflow->canDecide($payrollRun, $user, 'reversal', 'reverse-payroll-runs', 'manage-payroll-runs'));
            $payrollRun->setAttribute('can_decide_reversal_reject', $reversalStage !== null
                && $workflow->canDecide($payrollRun, $user, 'reversal', 'reverse-payroll-runs', 'manage-payroll-runs'));
            $payrollRun->setAttribute('can_publish', $payrollRun->status === 'completed' && $user->can('manage-payroll-runs'));
            $payrollRun->setAttribute('can_mark_paid', $payrollRun->status === 'published' && $user->can('manage-payroll-runs'));
            $payrollRun->setAttribute('can_process', $payrollRun->status === 'draft' && $user->can('process-payroll-runs'));

            $eligibleEmployees = [];
            if ($payrollRun->status === 'draft') {
                $eligibleEmployees = $this->eligibleEmployeesQuery($user)
                    ->get()
                    ->map(function ($employee) {
                        return [
                            'id' => $employee->id,
                            'name' => $employee->name,
                            'employee_id' => $employee->employee?->employee_id,
                            'department' => $employee->employee?->department?->name,
                            'base_salary' => (float) ($employee->employee?->base_salary ?? 0),
                        ];
                    })
                    ->values()
                    ->all();
            }

            return Inertia::render('hr/payroll-runs/show', [
                'payrollRun' => $payrollRun,
                'eligibleEmployees' => $eligibleEmployees,
            ]);
        } else {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }
    }

    public function store(Request $request)
    {
        if (Auth::user()->can('create-payroll-runs')) {
            $validated = $request->validate([
                'title' => 'required|string|max:255',
                'payroll_frequency' => 'required|in:weekly,biweekly,monthly',
                'pay_period_start' => 'required|date',
                'pay_period_end' => 'required|date|after:pay_period_start',
                'pay_date' => 'required|date|after_or_equal:pay_period_end',
                'notes' => 'nullable|string',
            ]);

            $validated['created_by'] = creatorId();
            $validated['status'] = 'draft';

            // Check if payroll run already exists for this period
            $exists = PayrollRun::where('pay_period_start', $validated['pay_period_start'])
                ->where('pay_period_end', $validated['pay_period_end'])
                ->whereIn('created_by', getCompanyAndUsersId())
                ->exists();

            if ($exists) {
                return redirect()->back()->with('error', __('Payroll run already exists for this period.'));
            }

            PayrollRun::create($validated);

            return redirect()->back()->with('success', __('Payroll run created successfully.'));
        } else {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }
    }

    public function update(Request $request, $payrollRunId)
    {
        if (Auth::user()->can('edit-payroll-runs')) {
            $query = PayrollRun::where('id', $payrollRunId)
                ->whereIn('created_by', getCompanyAndUsersId());
            $this->applyRunAccessScope($query, Auth::user());
            $payrollRun = $query->first();

            if ($payrollRun) {
                try {
                    $validated = $request->validate([
                        'title' => 'required|string|max:255',
                        'payroll_frequency' => 'required|in:weekly,biweekly,monthly',
                        'pay_period_start' => 'required|date',
                        'pay_period_end' => 'required|date|after:pay_period_start',
                        'pay_date' => 'required|date|after_or_equal:pay_period_end',
                        'notes' => 'nullable|string',
                    ]);

                    // Only allow updates if status is draft
                    if ($payrollRun->status !== 'draft') {
                        return redirect()->back()->with('error', __('Cannot update processed payroll run.'));
                    }

                    $payrollRun->update($validated);

                    return redirect()->back()->with('success', __('Payroll run updated successfully'));
                } catch (\Exception $e) {
                    return redirect()->back()->with('error', $e->getMessage() ?: __('Failed to update payroll run'));
                }
            } else {
                return redirect()->back()->with('error', __('Payroll run Not Found.'));
            }
        } else {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }
    }

    public function destroy($payrollRunId)
    {
        if (Auth::user()->can('delete-payroll-runs')) {
            $query = PayrollRun::where('id', $payrollRunId)
                ->whereIn('created_by', getCompanyAndUsersId());
            $this->applyRunAccessScope($query, Auth::user());
            $payrollRun = $query->first();

            if ($payrollRun) {
                try {
                    // Only allow deletion if status is draft
                    if ($payrollRun->status !== 'draft') {
                        return redirect()->back()->with('error', __('Cannot delete processed payroll run.'));
                    }

                    $payrollRun->delete();

                    return redirect()->back()->with('success', __('Payroll run deleted successfully'));
                } catch (\Exception $e) {
                    return redirect()->back()->with('error', $e->getMessage() ?: __('Failed to delete payroll run'));
                }
            } else {
                return redirect()->back()->with('error', __('Payroll run Not Found.'));
            }
        } else {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }
    }

    public function process(Request $request, $payrollRunId)
    {
        if (Auth::user()->can('process-payroll-runs')) {
            $validated = $request->validate([
                'employee_ids' => 'required|array|min:1',
                'employee_ids.*' => 'integer|exists:users,id',
            ], [
                'employee_ids.required' => __('Select at least one employee before running payroll.'),
                'employee_ids.min' => __('Select at least one employee before running payroll.'),
            ]);

            $query = PayrollRun::where('id', $payrollRunId)
                ->whereIn('created_by', getCompanyAndUsersId());
            $this->applyRunAccessScope($query, Auth::user());
            $payrollRun = $query->first();

            if ($payrollRun) {
                try {
                    if ($payrollRun->status !== 'draft') {
                        return redirect()->back()->with('error', __('Payroll run is not in draft status.'));
                    }

                    $user = Auth::user();
                    $eligibleIds = $this->eligibleEmployeesQuery($user)
                        ->whereIn('id', $validated['employee_ids'])
                        ->pluck('id')
                        ->map(fn ($id) => (int) $id)
                        ->all();

                    if (empty($eligibleIds)) {
                        return redirect()->back()->with('error', __('No eligible employees were selected for this payroll run.'));
                    }

                    DB::transaction(function () use ($payrollRunId, $user, $eligibleIds) {
                        $lockedRun = PayrollRun::whereKey($payrollRunId)->lockForUpdate()->firstOrFail();
                        if ($lockedRun->status !== 'draft') {
                            throw new \RuntimeException(__('Payroll run is not in draft status.'));
                        }

                        $lockedRun->approvalSteps()->where('action', 'approval')->delete();
                        $success = $lockedRun->processPayroll($eligibleIds, false);
                        if (! $success) {
                            throw new \RuntimeException(__('Failed to process payroll run'));
                        }

                        $entryCount = PayrollEntry::where('payroll_run_id', $lockedRun->id)->count();
                        if ($entryCount === 0) {
                            throw new \RuntimeException(__('No payroll entries were generated for this run.'));
                        }

                        $departmentIds = $this->departmentIdsForRun($lockedRun);
                        $result = app(ApprovalWorkflowService::class)->createSteps(
                            $lockedRun,
                            'approval',
                            $departmentIds,
                            $user,
                            'manage-payroll-runs',
                            'manage-payroll-runs'
                        );

                        if (! $result['hr_steps']) {
                            throw new \RuntimeException(__('Configure at least one active HR approver before processing payroll runs.'));
                        }
                    });

                    return redirect()->back()->with('success', __('Payroll run processed and sent for approval.'));
                } catch (\Exception $e) {
                    return redirect()->back()->with('error', $e->getMessage() ?: __('Failed to process payroll run'));
                }
            } else {
                return redirect()->back()->with('error', __('Payroll run Not Found.'));
            }
        } else {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }
    }

    public function publish($payrollRunId)
    {
        if (! Auth::user()->can('manage-payroll-runs')) {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }

        $query = PayrollRun::where('id', $payrollRunId)
            ->whereIn('created_by', getCompanyAndUsersId());
        $this->applyRunAccessScope($query, Auth::user());
        $payrollRun = $query->first();

        if (! $payrollRun) {
            return redirect()->back()->with('error', __('Payroll run not found.'));
        }

        if ($payrollRun->status !== 'completed') {
            return redirect()->back()->with('error', __('Only completed payroll runs can be published.'));
        }

        try {
            DB::transaction(function () use ($payrollRun) {
                $lockedRun = PayrollRun::whereKey($payrollRun->id)->lockForUpdate()->firstOrFail();
                if ($lockedRun->status !== 'completed') {
                    throw new \RuntimeException(__('Only completed payroll runs can be published.'));
                }

                $lockedRun->update([
                    'status' => 'published',
                    'published_at' => now(),
                    'published_by' => Auth::id(),
                ]);

                $entries = PayrollEntry::where('payroll_run_id', $lockedRun->id)
                    ->whereIn('created_by', getCompanyAndUsersId())
                    ->get();

                foreach ($entries as $entry) {
                    if (Payslip::where('payroll_entry_id', $entry->id)->exists()) {
                        continue;
                    }

                    Payslip::create([
                        'payroll_entry_id' => $entry->id,
                        'employee_id' => $entry->employee_id,
                        'payslip_number' => Payslip::generatePayslipNumber($entry->employee_id, $lockedRun->pay_date),
                        'pay_period_start' => $lockedRun->pay_period_start->format('Y-m-d'),
                        'pay_period_end' => $lockedRun->pay_period_end->format('Y-m-d'),
                        'pay_date' => $lockedRun->pay_date->format('Y-m-d'),
                        'status' => 'generated',
                        'created_by' => $entry->created_by ?? creatorId(),
                    ]);
                }
            });
        } catch (\Exception $e) {
            return redirect()->back()->with('error', $e->getMessage() ?: __('Failed to publish payroll run.'));
        }

        return redirect()->back()->with('success', __('Payroll run published successfully. Employees can now view their payslips.'));
    }

    public function markPaid(Request $request)
    {
        if (! Auth::user()->can('manage-payroll-runs')) {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }

        $validated = $request->validate([
            'payroll_run_ids' => 'required|array|min:1',
            'payroll_run_ids.*' => 'integer|exists:payroll_runs,id',
        ], [
            'payroll_run_ids.required' => __('Select at least one published payroll run to mark as paid.'),
            'payroll_run_ids.min' => __('Select at least one published payroll run to mark as paid.'),
        ]);

        $query = PayrollRun::whereIn('id', $validated['payroll_run_ids'])
            ->whereIn('created_by', getCompanyAndUsersId())
            ->where('status', 'published');
        $this->applyRunAccessScope($query, Auth::user());
        $runs = $query->get();

        if ($runs->isEmpty()) {
            return redirect()->back()->with('error', __('Select at least one published payroll run to mark as paid.'));
        }

        try {
            DB::transaction(function () use ($runs) {
                foreach ($runs as $run) {
                    $run->update([
                        'status' => 'paid',
                        'paid_at' => now(),
                        'paid_by' => Auth::id(),
                    ]);
                }
            });
        } catch (\Exception $e) {
            return redirect()->back()->with('error', $e->getMessage() ?: __('Failed to mark payroll runs as paid.'));
        }

        return redirect()->back()->with('success', __(':count payroll run(s) marked as paid.', ['count' => $runs->count()]));
    }

    public function reverse(Request $request, $payrollRunId)
    {
        if (!Auth::user()->can('reverse-payroll-runs')) {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }

        $validator = Validator::make($request->all(), [
            'reversal_reason' => 'required|string|max:2000',
        ]);

        if ($validator->fails()) {
            return redirect()->back()->withErrors($validator)->withInput();
        }

        try {
            DB::transaction(function () use ($payrollRunId, $request) {
                $query = PayrollRun::where('id', $payrollRunId)
                    ->whereIn('created_by', getCompanyAndUsersId())
                    ->with('payrollEntries');
                $this->applyRunAccessScope($query, Auth::user());
                $payrollRun = $query->lockForUpdate()->first();

                if (!$payrollRun) {
                    throw new \RuntimeException(__('Payroll run not found.'));
                }

                if (!in_array($payrollRun->status, ['completed', 'processing', 'published'], true)) {
                    throw new \RuntimeException(__('Only processing, completed or published payroll runs can be reversed.'));
                }

                $hasPendingReversal = $payrollRun->approvalSteps()
                    ->where('action', 'reversal')
                    ->whereIn('status', ['pending', 'waiting'])
                    ->exists();
                if ($hasPendingReversal) {
                    throw new \RuntimeException(__('A reversal request is already awaiting approval for this payroll run.'));
                }

                $departmentIds = $this->departmentIdsForRun($payrollRun);
                $result = app(ApprovalWorkflowService::class)->createSteps(
                    $payrollRun,
                    'reversal',
                    $departmentIds,
                    Auth::user(),
                    'reverse-payroll-runs',
                    'manage-payroll-runs',
                    $request->reversal_reason
                );

                if (! $result['hr_steps']) {
                    throw new \RuntimeException(__('Configure at least one active HR approver before requesting a payroll reversal.'));
                }
            });
        } catch (\Exception $e) {
            return redirect()->back()->with('error', $e->getMessage() ?: __('Failed to submit reversal request.'));
        }

        return redirect()->back()->with('success', __('Payroll reversal request submitted for approval.'));
    }

    private function applyReversal(PayrollRun $payrollRun, string $reason, int $actorId): array
    {
        $payslips = Payslip::whereHas('payrollEntry', function ($query) use ($payrollRun) {
            $query->where('payroll_run_id', $payrollRun->id);
        })->get();

        $filePaths = $payslips->pluck('file_path')->filter()->values()->all();

        if ($payslips->isNotEmpty()) {
            Payslip::whereIn('id', $payslips->pluck('id'))->delete();
        }
        PayrollEntry::where('payroll_run_id', $payrollRun->id)->delete();

        $payrollRun->update([
            'status' => 'draft',
            'total_gross_pay' => 0,
            'total_deductions' => 0,
            'total_net_pay' => 0,
            'employee_count' => 0,
            'reversed_at' => now(),
            'reversed_by' => $actorId,
            'reversal_reason' => $reason,
            'published_at' => null,
            'published_by' => null,
            'paid_at' => null,
            'paid_by' => null,
        ]);

        return $filePaths;
    }

    public function decideApproval(Request $request, $payrollRunId)
    {
        if (! Auth::user()->can('manage-payroll-runs')) {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }

        $validated = $request->validate([
            'status' => 'required|in:approved,rejected',
            'manager_comments' => 'nullable|string|max:2000',
        ]);

        $query = PayrollRun::where('id', $payrollRunId)
            ->whereIn('created_by', getCompanyAndUsersId());
        $this->applyRunAccessScope($query, Auth::user());
        $payrollRun = $query->first();

        if (! $payrollRun) {
            return redirect()->back()->with('error', __('Payroll run not found.'));
        }

        if ($payrollRun->status !== 'processing') {
            return redirect()->back()->with('error', __('Only processing payroll runs can be approved.'));
        }

        try {
            $result = DB::transaction(function () use ($payrollRun, $validated) {
                $lockedRun = PayrollRun::whereKey($payrollRun->id)->lockForUpdate()->firstOrFail();
                $result = app(ApprovalWorkflowService::class)->decide(
                    $lockedRun,
                    Auth::user(),
                    $validated['status'],
                    $validated['manager_comments'] ?? null,
                    'approval',
                    'manage-payroll-runs',
                    'manage-payroll-runs'
                );

                if ($result === 'rejected') {
                    $lockedRun->update(['status' => 'draft']);
                } elseif ($result === 'approved') {
                    $lockedRun->finalizeProcessing();
                }

                return $result;
            });
        } catch (ValidationException $exception) {
            return redirect()->back()->with('error', $exception->getMessage());
        } catch (\Exception $e) {
            return redirect()->back()->with('error', $e->getMessage() ?: __('Failed to update payroll approval.'));
        }

        $message = match ($result) {
            'hr_pending' => __('Department approval recorded. Awaiting HR approval.'),
            'department_pending' => __('Approval recorded. Awaiting other department approvals.'),
            'rejected' => __('Payroll run rejected and returned to draft.'),
            'approved' => __('Payroll run approved and completed.'),
            default => __('Payroll approval updated.'),
        };

        return redirect()->back()->with('success', $message);
    }

    public function decideReversal(Request $request, $payrollRunId)
    {
        if (! Auth::user()->can('manage-payroll-runs')) {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }

        $validated = $request->validate([
            'status' => 'required|in:approved,rejected',
            'manager_comments' => 'nullable|string|max:2000',
        ]);

        $query = PayrollRun::where('id', $payrollRunId)
            ->whereIn('created_by', getCompanyAndUsersId());
        $this->applyRunAccessScope($query, Auth::user());
        $payrollRun = $query->first();

        if (! $payrollRun) {
            return redirect()->back()->with('error', __('Payroll run not found.'));
        }

        $reason = $payrollRun->approvalSteps()
            ->where('action', 'reversal')
            ->whereNotNull('request_note')
            ->orderByDesc('id')
            ->value('request_note') ?: __('Payroll reversal');

        try {
            $transactionResult = DB::transaction(function () use ($payrollRun, $validated, $reason) {
                $lockedRun = PayrollRun::whereKey($payrollRun->id)->lockForUpdate()->firstOrFail();
                if (! in_array($lockedRun->status, ['completed', 'processing', 'published'], true)) {
                    throw new \RuntimeException(__('Only processing, completed or published payroll runs can be reversed.'));
                }

                $result = app(ApprovalWorkflowService::class)->decide(
                    $lockedRun,
                    Auth::user(),
                    $validated['status'],
                    $validated['manager_comments'] ?? null,
                    'reversal',
                    'reverse-payroll-runs',
                    'manage-payroll-runs'
                );

                $filePaths = [];
                if ($result === 'approved') {
                    $filePaths = $this->applyReversal($lockedRun, $reason, (int) Auth::id());
                }

                return ['result' => $result, 'file_paths' => $filePaths];
            });
        } catch (ValidationException $exception) {
            return redirect()->back()->with('error', $exception->getMessage());
        } catch (\Exception $e) {
            return redirect()->back()->with('error', $e->getMessage() ?: __('Failed to update payroll reversal approval.'));
        }

        foreach ($transactionResult['file_paths'] ?? [] as $filePath) {
            Storage::disk('public')->delete($filePath);
        }

        $message = match ($transactionResult['result']) {
            'hr_pending' => __('Department reversal approval recorded. Awaiting HR approval.'),
            'department_pending' => __('Reversal approval recorded. Awaiting other department approvals.'),
            'rejected' => __('Payroll reversal request rejected.'),
            'approved' => __('Payroll run reversed successfully. You can now edit and process it again.'),
            default => __('Payroll reversal approval updated.'),
        };

        return redirect()->back()->with('success', $message);
    }

    public function destroyEntry($payrollEntryId)
    {
        $payrollEntry = PayrollEntry::where('id', $payrollEntryId)
            ->whereHas('payrollRun', function ($q) {
                $q->whereIn('created_by', getCompanyAndUsersId());
            })
            ->with('payrollRun')
            ->first();

        if (! $payrollEntry) {
            return redirect()->back()->with('error', __('Payroll entry not found.'));
        }

        $access = app(StaffAccessService::class);
        $managedDepartmentIds = $access->managedDepartmentIds(Auth::user());
        if ($managedDepartmentIds !== null
            && ! $access->canAccessEmployee(Auth::user(), (int) $payrollEntry->employee_id, getCompanyAndUsersId())) {
            return redirect()->back()->with('error', __('You may only manage payroll entries for employees in your department.'));
        }

        try {
            $payrollRun = $payrollEntry->payrollRun;

            // Delete associated payslip if exists
            Payslip::where('payroll_entry_id', $payrollEntry->id)->delete();

            $payrollEntry->delete();

            if ($payrollRun) {
                $payrollRun->calculateTotals();
                $payrollRun->update([
                    'status' => 'draft',
                    'published_at' => null,
                    'published_by' => null,
                    'paid_at' => null,
                    'paid_by' => null,
                ]);
            }

            return redirect()->back()->with('success', __('Payroll entry deleted successfully'));
        } catch (\Exception $e) {
            return redirect()->back()->with('error', __('Failed to delete payroll entry'));
        }
    }

    public function export()
    {
        if (Auth::user()->can('export-payroll-runs')) {
            try {
                $query = PayrollRun::whereIn('created_by', getCompanyAndUsersId());
                $this->applyRunAccessScope($query, Auth::user());
                $payrollRuns = $query->get();

                $fileName = 'payroll_runs_'.date('Y-m-d_His').'.csv';
                $headers = [
                    'Content-Type' => 'text/csv',
                    'Content-Disposition' => 'attachment; filename="'.$fileName.'"',
                ];

                $callback = function () use ($payrollRuns) {
                    $file = fopen('php://output', 'w');
                    fputcsv($file, ['Title', 'Payroll Frequency', 'Pay Period Start', 'Pay Period End', 'Pay Date', 'Status', 'Notes']);

                    foreach ($payrollRuns as $run) {
                        fputcsv($file, [
                            $run->title,
                            $run->payroll_frequency,
                            \Carbon\Carbon::parse($run->pay_period_start)->format('Y-m-d'),
                            \Carbon\Carbon::parse($run->pay_period_end)->format('Y-m-d'),
                            \Carbon\Carbon::parse($run->pay_date)->format('Y-m-d'),
                            $run->status,
                            $run->notes ?? '',
                        ]);
                    }
                    fclose($file);
                };

                return response()->stream($callback, 200, $headers);
            } catch (\Exception $e) {
                return response()->json(['message' => __('Failed to export payroll runs')], 500);
            }
        } else {
            return response()->json(['message' => __('Permission Denied.')], 403);
        }
    }

    public function downloadTemplate()
    {
        $filePath = storage_path('uploads/sample/sample-payroll-run.xlsx');
        if (! file_exists($filePath)) {
            return response()->json(['error' => __('Template file not available')], 404);
        }

        return response()->download($filePath, 'sample-payroll-run.xlsx');
    }

    public function parseFile(Request $request)
    {
        if (Auth::user()->can('import-payroll-runs')) {
            $rules = ['file' => ['required', 'mimes:csv,txt,xlsx,xls', new \App\Rules\SafeUpload()]];
            $validator = \Illuminate\Support\Facades\Validator::make($request->all(), $rules);

            if ($validator->fails()) {
                return response()->json(['message' => $validator->getMessageBag()->first()]);
            }

            try {
                $file = $request->file('file');
                $spreadsheet = \PhpOffice\PhpSpreadsheet\IOFactory::load($file->getRealPath());
                $worksheet = $spreadsheet->getActiveSheet();
                $highestColumn = $worksheet->getHighestColumn();
                $highestRow = $worksheet->getHighestRow();
                $headers = [];

                for ($col = 'A'; $col <= $highestColumn; $col++) {
                    $value = $worksheet->getCell($col.'1')->getValue();
                    if ($value) {
                        $headers[] = (string) $value;
                    }
                }

                $previewData = [];
                for ($row = 2; $row <= $highestRow; $row++) {
                    $rowData = [];
                    $colIndex = 0;
                    for ($col = 'A'; $col <= $highestColumn; $col++) {
                        if ($colIndex < count($headers)) {
                            $rowData[$headers[$colIndex]] = (string) $worksheet->getCell($col.$row)->getValue();
                        }
                        $colIndex++;
                    }
                    $previewData[] = $rowData;
                }

                return response()->json(['excelColumns' => $headers, 'previewData' => $previewData]);
            } catch (\Exception $e) {
                return response()->json(['message' => __('Failed to parse file')]);
            }
        } else {
            return response()->json(['message' => __('Permission denied.')], 403);
        }
    }

    public function fileImport(Request $request)
    {
        if (Auth::user()->can('import-payroll-runs')) {
            $rules = ['data' => 'required|array'];
            $validator = Validator::make($request->all(), $rules);

            if ($validator->fails()) {
                return redirect()->back()->with('error', $validator->getMessageBag()->first());
            }

            try {
                $data = $request->data;
                $imported = 0;
                $skipped = 0;

                foreach ($data as $row) {
                    try {
                        if (empty($row['title']) || empty($row['pay_period_start']) || empty($row['pay_period_end']) || empty($row['pay_date'])) {
                            $skipped++;
                            continue;
                        }

                        // Validate dates
                        if ($row['pay_period_end'] <= $row['pay_period_start']) {
                            $skipped++;
                            continue;
                        }

                        if ($row['pay_date'] < $row['pay_period_end']) {
                            $skipped++;
                            continue;
                        }

                        // Check if payroll run already exists for this period
                        $exists = PayrollRun::where('pay_period_start', $row['pay_period_start'])
                            ->where('pay_period_end', $row['pay_period_end'])
                            ->whereIn('created_by', getCompanyAndUsersId())
                            ->exists();

                        if ($exists) {
                            $skipped++;
                            continue;
                        }

                        PayrollRun::create([
                            'title' => $row['title'],
                            'payroll_frequency' => $row['payroll_frequency'] ?? 'monthly',
                            'pay_period_start' => $row['pay_period_start'],
                            'pay_period_end' => $row['pay_period_end'],
                            'pay_date' => $row['pay_date'],
                            'status' => $row['status'] ?? 'draft',
                            'notes' => $row['notes'] ?? null,
                            'created_by' => creatorId(),
                        ]);

                        $imported++;
                    } catch (\Exception $e) {
                        $skipped++;
                    }
                }

                return redirect()->back()->with('success',
                    __('Import completed: :added payroll runs added, :skipped payroll runs skipped', [
                        'added' => $imported,
                        'skipped' => $skipped,
                    ])
                );
            } catch (\Exception $e) {
                return redirect()->back()->with('error', __('Failed to import'));
            }
        } else {
            return redirect()->back()->with('error', __('Permission denied.'));
        }
    }
}
