<?php

namespace App\Http\Controllers;

use App\Models\Employee;
use App\Models\PayrollEntry;
use App\Models\Payslip;
use App\Models\User;
use App\Services\StaffAccessService;
use Carbon\Carbon;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\Auth;
use Illuminate\Support\Facades\Storage;
use Inertia\Inertia;

class PayslipController extends Controller
{
    private function applyEmployeeVisibilityScope($query, $user): void
    {
        $access = app(StaffAccessService::class);

        if (! $access->hasGlobalScope($user) && ! $user->can('manage-any-payslips')) {
            $query->whereHas('payrollEntry.payrollRun', function ($runQuery) {
                $runQuery->whereIn('status', ['published', 'paid']);
            });
        }
    }

    public function index(Request $request)
    {
        if (Auth::user()->can('manage-payslips')) {
            $access = app(StaffAccessService::class);
            $user = Auth::user();
            $companyIds = getCompanyAndUsersId();
            $managedDepartmentIds = $access->managedDepartmentIds($user);
            $query = Payslip::with(['employee.employee', 'payrollEntry.payrollRun', 'creator'])
                ->whereIn('created_by', $companyIds);
            $this->applyEmployeeVisibilityScope($query, $user);

            if ($managedDepartmentIds !== null) {
                $access->scopeByEmployee($query, $user, 'employee_id', $companyIds);
            } elseif (! $user->can('manage-any-payslips') && $user->can('manage-own-payslips')) {
                $query->where('employee_id', $user->id);
            } elseif (! $user->can('manage-any-payslips')) {
                $query->whereRaw('1 = 0');
            }

            // Handle search
            if ($request->has('search') && !empty($request->search)) {
                $query->where(function ($q) use ($request) {
                    $q->where('payslip_number', 'like', '%' . $request->search . '%')
                        ->orWhereHas('employee', function ($subQ) use ($request) {
                            $subQ->where('name', 'like', '%' . $request->search . '%');
                        });
                });
            }

            // Handle employee filter
            if ($request->has('employee_id') && !empty($request->employee_id) && $request->employee_id !== 'all') {
                $query->where('employee_id', $request->employee_id);
            }

            // Handle selected_month filter (defaults to previous month)
            $selectedMonth = $request->selected_month ?? Carbon::now()->format('Y-m');
            [$year, $month] = explode('-', $selectedMonth);
            $monthStart = Carbon::createFromDate($year, $month, 1)->startOfMonth()->format('Y-m-d');
            $monthEnd = Carbon::createFromDate($year, $month, 1)->endOfMonth()->format('Y-m-d');
            $monthLabel = Carbon::createFromDate($year, $month, 1)->format('F Y');

            // Handle date range filter (manual override takes priority over month)
            if ($request->has('date_from') && !empty($request->date_from)) {
                $query->where('pay_period_start', '>=', $request->date_from);
            } elseif (!$request->has('date_from')) {
                $query->where('pay_period_start', '>=', $monthStart);
            }
            if ($request->has('date_to') && !empty($request->date_to)) {
                $query->where('pay_period_end', '<=', $request->date_to);
            } elseif (!$request->has('date_to')) {
                $query->where('pay_period_end', '<=', $monthEnd);
            }

            // Status counts
            $statusCounts = [
                'all' => (clone $query)->count(),
                'generated' => (clone $query)->where('status', 'generated')->count(),
                'downloaded' => (clone $query)->where('status', 'downloaded')->count(),
            ];

            // Handle status filter
            if ($request->has('status') && !empty($request->status) && $request->status !== 'all') {
                $query->where('status', $request->status);
            }

            // Handle sorting
            if ($request->has('sort_field') && !empty($request->sort_field)) {
                $sortField = $request->sort_field;
                $sortDirection = $request->sort_direction ?? 'asc';

                if (in_array($sortField, ['pay_date', 'created_at'])) {
                    $query->orderBy($sortField, $sortDirection);
                } else {
                    $query->orderBy('pay_date', 'desc');
                }
            } else {
                $query->orderBy('pay_date', 'desc');
            }

            $payslips = $query->paginate($request->per_page ?? 10);

            // Append avatar and employee_id to each payslip
            $payslips->getCollection()->transform(function ($payslip) {
                if ($payslip->employee) {
                    $avatarPath = $payslip->employee->avatar;
                    $payslip->employee->avatar = $avatarPath && check_file($avatarPath)
                        ? get_file($avatarPath)
                        : get_file('avatars/avatar.png');
                    $payslip->employee->emp_id = $payslip->employee->employee->employee_id ?? null;
                }
                return $payslip;
            });
            // Get employees for filter dropdown
            $employeeQuery = Employee::whereIn('created_by', $companyIds);
            if ($managedDepartmentIds !== null) {
                $employeeQuery->whereIn('department_id', $managedDepartmentIds);
            } elseif (! $user->can('manage-any-payslips') && $user->can('manage-own-payslips')) {
                $employeeQuery->where('user_id', $user->id);
            }
            $employees = User::where('type', 'employee')
                ->whereIn('created_by', $companyIds)
                ->whereIn('id', $employeeQuery->pluck('user_id'))
                ->get(['id', 'name']);

            return Inertia::render('hr/payslips/index', [
                'payslips' => $payslips,
                'statusCounts' => $statusCounts,
                'employees' => $employees,
                'filters' => $request->all(['search', 'employee_id', 'status', 'date_from', 'date_to', 'sort_field', 'sort_direction', 'per_page', 'selected_month']),
                'monthLabel' => $monthLabel,
                'selectedMonth' => $selectedMonth,
            ]);
        } else {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }
    }

    public function generate(Request $request)
    {
        $validated = $request->validate([
            'payroll_entry_ids' => 'required|array',
            'payroll_entry_ids.*' => 'exists:payroll_entries,id',
        ]);

        $generatedCount = 0;
        $errors = [];
        $access = app(StaffAccessService::class);
        $user = Auth::user();
        $managedDepartmentIds = $access->managedDepartmentIds($user);

        foreach ($validated['payroll_entry_ids'] as $entryId) {
            try {
                $entryQuery = PayrollEntry::whereIn('created_by', getCompanyAndUsersId());
                if ($managedDepartmentIds !== null) {
                    $access->scopeByEmployee($entryQuery, $user, 'employee_id', getCompanyAndUsersId());
                } elseif (! $user->can('manage-any-payslips') && $user->can('manage-own-payslips')) {
                    $entryQuery->where('employee_id', $user->id);
                }
                $payrollEntry = $entryQuery->with('payrollRun')->find($entryId);

                if (!$payrollEntry || !in_array($payrollEntry->payrollRun?->status, ['completed', 'published', 'paid'], true)) {
                    continue;
                }

                // Check if payslip already exists
                $exists = Payslip::where('payroll_entry_id', $entryId)->exists();
                if ($exists) {
                    continue;
                }

                $payslipNumber = Payslip::generatePayslipNumber(
                    $payrollEntry->employee_id,
                    $payrollEntry->payrollRun->pay_date
                );

                $payslip = Payslip::create([
                    'payroll_entry_id' => $entryId,
                    'employee_id' => $payrollEntry->employee_id,
                    'payslip_number' => $payslipNumber,
                    'pay_period_start' => $payrollEntry->payrollRun->pay_period_start,
                    'pay_period_end' => $payrollEntry->payrollRun->pay_period_end,
                    'pay_date' => $payrollEntry->payrollRun->pay_date,
                    'status' => 'generated',
                    'created_by' => creatorId(),
                ]);

                // Generate PDF
                $payslip->generatePDF();
                $generatedCount++;
            } catch (\Exception $e) {
                $errors[] = "Failed to generate payslip for entry ID {$entryId}: " . $e->getMessage();
            }
        }

        if ($generatedCount > 0) {
            $message = "Generated {$generatedCount} payslip(s) successfully.";
            if (!empty($errors)) {
                $message .= ' Some errors occurred: ' . implode(', ', $errors);
            }

            return redirect()->back()->with('success', __($message));
        } else {
            return redirect()->back()->with('error', __('No payslips were generated. :errors', ['errors' => implode(', ', $errors)]));
        }
    }

    // public function download($payslipId)
    // {
    //     $payslip = Payslip::where('id', $payslipId)
    //         ->whereIn('created_by', getCompanyAndUsersId())
    //         ->first();

    //     if (!$payslip) {
    //         return redirect()->back()->with('error', __('Payslip not found.'));
    //     }

    //     if (!$payslip->file_path || !Storage::disk('public')->exists($payslip->file_path)) {
    //         // Generate PDF if not exists
    //         try {
    //             $payslip->generatePDF();
    //         } catch (\Exception $e) {
    //             return redirect()->back()->with('error', __('Failed to generate payslip PDF: :message', ['message' => $e->getMessage()]));
    //         }
    //     }

    //     $payslip->markAsDownloaded();

    //     return Storage::disk('public')->download($payslip->file_path, 'payslip-' . $payslip->payslip_number . '.pdf');
    // }

    public function download($payslipId)
    {
        try {
            $access = app(StaffAccessService::class);
            $user = Auth::user();
            $companyIds = getCompanyAndUsersId();
            $query = Payslip::with(['employee', 'payrollEntry.payrollRun', 'payrollEntry.employee.employee'])
                ->where('id', $payslipId)
                ->whereIn('created_by', $companyIds);

            if ($access->managedDepartmentIds($user) !== null) {
                $access->scopeByEmployee($query, $user, 'employee_id', $companyIds);
            } elseif (! $user->can('manage-any-payslips')) {
                $query->where('employee_id', $user->id);
            }

            $payslip = $query->first();

            if (!$payslip) {
                return response()->json(['error' => __('Payslip not found.')], 404);
            }

            $payrollEntry = $payslip->payrollEntry;
            $access = app(StaffAccessService::class);
            if (! $access->hasGlobalScope($user) && ! $user->can('manage-any-payslips')) {
                if (! in_array($payrollEntry?->payrollRun?->status, ['published', 'paid'], true)) {
                    return response()->json(['error' => __('This payslip has not been published yet.')], 403);
                }
            }
            $companySettings = settings();
            $companyUser = User::find(getCompanyId(Auth::user()->id));

            if ($companyUser) {
                $companySettings = array_merge($companySettings, [
                    'companyEmail' => $companyUser->email ?? null,
                ]);
            }

            $data = [
                'payslip' => $payslip,
                'payrollEntry' => $payrollEntry,
                'employee' => $payrollEntry->employee,
                'payrollRun' => $payrollEntry->payrollRun,
                'earnings' => $payrollEntry->earnings_breakdown ?? [],
                'deductions' => $payrollEntry->deductions_breakdown ?? [],
                'employeeData' => $payrollEntry->employee->employee,
                'companySettings' => $companySettings,
                'themeColor' => (function ($settings) {
                    $themeColorMap = [
                        'gold' => '#8f611a',
                        'blue' => '#3b82f6',
                        'green' => '#10b77f',
                        'purple' => '#8b5cf6',
                        'orange' => '#f97316',
                        'red' => '#ef4444',
                    ];
                    $themeColor = $settings['themeColor'] ?? 'gold';
                    if ($themeColor === 'custom') {
                        return $settings['customColor'] ?? '#8f611a';
                    }
                    return $themeColorMap[$themeColor] ?? '#8f611a';
                })($companySettings),
            ];

            $payslip->markAsDownloaded();

            return view('payslips.template', $data);
        } catch (\Exception $e) {
            return response()->json(['error' => __('Failed to download payslip: :message', ['message' => $e->getMessage()])], 500);
        }
    }

    public function bulkGenerate(Request $request)
    {
        $validated = $request->validate([
            'payroll_run_id' => 'required|exists:payroll_runs,id',
        ]);

        try {
            $payrollRun = \App\Models\PayrollRun::where('id', $validated['payroll_run_id'])
                ->whereIn('created_by', getCompanyAndUsersId())
                ->first();
            if (! $payrollRun) {
                return redirect()->back()->with('error', __('Payroll run not found.'));
            }
            if (! in_array($payrollRun->status, ['completed', 'published', 'paid'], true)) {
                return redirect()->back()->with('error', __('Payslips can only be generated for completed, published or paid payroll runs.'));
            }

            $entryQuery = PayrollEntry::where('payroll_run_id', $validated['payroll_run_id'])
                ->whereIn('created_by', getCompanyAndUsersId());
            $access = app(StaffAccessService::class);
            $user = Auth::user();
            if ($access->managedDepartmentIds($user) !== null) {
                $access->scopeByEmployee($entryQuery, $user, 'employee_id', getCompanyAndUsersId());
            } elseif (! $user->can('manage-any-payslips') && $user->can('manage-own-payslips')) {
                $entryQuery->where('employee_id', $user->id);
            } elseif (! $user->can('manage-any-payslips')) {
                $entryQuery->whereRaw('1 = 0');
            }
            $payrollEntries = $entryQuery->get();

            $generatedCount = 0;

            foreach ($payrollEntries as $entry) {
                // Check if payslip already exists
                $exists = Payslip::where('payroll_entry_id', $entry->id)->exists();
                if ($exists) {
                    continue;
                }

                $payslipNumber = Payslip::generatePayslipNumber(
                    $entry->employee_id,
                    $entry->payrollRun->pay_date
                );

                Payslip::create([
                    'payroll_entry_id' => $entry->id,
                    'employee_id' => $entry->employee_id,
                    'payslip_number' => $payslipNumber,
                    'pay_period_start' => $entry->payrollRun->pay_period_start,
                    'pay_period_end' => $entry->payrollRun->pay_period_end,
                    'pay_date' => $entry->payrollRun->pay_date,
                    'status' => 'generated',
                    'created_by' => creatorId(),
                ]);

                // Generate PDF
                // $payslip->generatePDF();
                $generatedCount++;
            }

            return redirect()->back()->with('success', __('Generated :count payslips successfully.', ['count' => $generatedCount]));
        } catch (\Exception $e) {
            return redirect()->back()->with('error', __('Failed to generate payslips: :message', ['message' => $e->getMessage()]));
        }
    }
}
