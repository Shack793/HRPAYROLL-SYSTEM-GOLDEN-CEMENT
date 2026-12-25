<?php

namespace App\Http\Controllers;

use App\Models\User;
use App\Models\VisitorLog;
use Illuminate\Database\Eloquent\Builder;
use Illuminate\Http\Request;
use Illuminate\Support\Carbon;
use Illuminate\Support\Facades\Auth;
use Illuminate\Support\Facades\Validator;
use Inertia\Inertia;

class VisitorLogController extends Controller
{
    public function index(Request $request)
    {
        if (!Auth::user()->can('manage-visitors')) {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }

        $query = VisitorLog::with(['host.employee', 'loggedBy'])
            ->where(function ($q) {
                if (Auth::user()->can('manage-any-visitors')) {
                    $q->whereIn('created_by', getCompanyAndUsersId());
                } elseif (Auth::user()->can('manage-own-visitors')) {
                    $q->whereIn('created_by', getCompanyAndUsersId())
                        ->where(function ($own) {
                            $own->where('logged_by', Auth::id())
                                ->orWhere('host_user_id', Auth::id());
                        });
                } else {
                    $q->whereRaw('1 = 0');
                }
            });

        $this->applyFilters($request, $query);
        $statusCounts = $this->visitorStatusCounts($query);
        $this->applySorting($request, $query);

        $visitorLogs = $query->paginate($request->per_page ?? 10);

        $employees = User::emp()
            ->with('employee')
            ->whereIn('created_by', getCompanyAndUsersId())
            ->where('status', 'active')
            ->orderBy('name')
            ->get()
            ->map(function ($user) {
                return [
                    'id' => $user->id,
                    'name' => $user->name,
                    'employee_id' => $user->employee->employee_id ?? null,
                ];
            });

        $purposes = VisitorLog::whereIn('created_by', getCompanyAndUsersId())
            ->select('purpose')
            ->distinct()
            ->pluck('purpose')
            ->values()
            ->toArray();

        return Inertia::render('hr/visitors/index', [
            'visitorLogs' => $visitorLogs,
            'employees' => $employees,
            'purposes' => $purposes,
            'statusCounts' => $statusCounts,
            'filters' => $request->all(['search', 'status', 'purpose', 'date_from', 'date_to', 'sort_field', 'sort_direction', 'per_page']),
        ]);
    }

    public function myVisitors(Request $request)
    {
        if (!Auth::user()->can('manage-own-visitors')) {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }

        $query = VisitorLog::with(['host.employee', 'loggedBy'])
            ->whereIn('created_by', getCompanyAndUsersId())
            ->where('host_user_id', Auth::id());

        $this->applyFilters($request, $query);
        $statusCounts = $this->visitorStatusCounts($query);
        $this->applySorting($request, $query);

        $visitorLogs = $query->paginate($request->per_page ?? 10);

        $purposes = VisitorLog::whereIn('created_by', getCompanyAndUsersId())
            ->where('host_user_id', Auth::id())
            ->select('purpose')
            ->distinct()
            ->pluck('purpose')
            ->values()
            ->toArray();

        return Inertia::render('hr/visitors/my-visitors', [
            'visitorLogs' => $visitorLogs,
            'purposes' => $purposes,
            'statusCounts' => $statusCounts,
            'filters' => $request->all(['search', 'status', 'purpose', 'date_from', 'date_to', 'sort_field', 'sort_direction', 'per_page']),
        ]);
    }

    public function storeMyVisitor(Request $request)
    {
        if (!Auth::user()->can('manage-own-visitors')) {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }

        $request->merge(['host_user_id' => Auth::id()]);

        return $this->store($request, true);
    }

    public function store(Request $request, bool $ownOnly = false)
    {
        if (!$ownOnly && !Auth::user()->can('create-visitors')) {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }

        if ($ownOnly) {
            $request->merge(['host_user_id' => Auth::id()]);
        }

        $validator = Validator::make($request->all(), $this->rules());

        if ($validator->fails()) {
            return redirect()->back()->withErrors($validator)->withInput();
        }

        $host = User::find($request->host_user_id);
        if (!$host || !in_array($host->created_by, getCompanyAndUsersId())) {
            return redirect()->back()->with('error', __('Invalid host selected'));
        }

        $checkIn = Carbon::parse($request->check_in_at);
        $checkOut = $request->filled('check_out_at') ? Carbon::parse($request->check_out_at) : null;
        $status = $request->status ?? ($checkOut ? 'checked_out' : 'checked_in');

        if ($checkOut && $checkOut->lt($checkIn)) {
            return redirect()->back()->with('error', __('Check-out time must be after check-in time'));
        }

        $data = $validator->validated();
        $data['logged_by'] = Auth::id();
        $data['created_by'] = creatorId();
        $data['status'] = $status;
        $data['check_in_at'] = $checkIn;
        $data['check_out_at'] = $checkOut;
        $data['duration_minutes'] = $checkOut ? (int) round($checkIn->diffInMinutes($checkOut)) : null;
        $data['number_of_visitors'] = $request->number_of_visitors ?? 1;

        VisitorLog::create($data);

        return redirect()->back()->with('success', __('Visitor logged successfully'));
    }

    public function update(Request $request, VisitorLog $visitorLog)
    {
        if (!Auth::user()->can('edit-visitors')) {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }

        if (!$this->canAccessRecord($visitorLog)) {
            return redirect()->back()->with('error', __('You do not have permission to update this visitor log'));
        }

        $validator = Validator::make($request->all(), $this->rules());

        if ($validator->fails()) {
            return redirect()->back()->withErrors($validator)->withInput();
        }

        $host = User::find($request->host_user_id);
        if (!$host || !in_array($host->created_by, getCompanyAndUsersId())) {
            return redirect()->back()->with('error', __('Invalid host selected'));
        }

        $checkIn = Carbon::parse($request->check_in_at);
        $checkOut = $request->filled('check_out_at') ? Carbon::parse($request->check_out_at) : null;
        $status = $request->status ?? $visitorLog->status;

        if ($checkOut && $checkOut->lt($checkIn)) {
            return redirect()->back()->with('error', __('Check-out time must be after check-in time'));
        }

        if ($status === 'checked_out' && !$checkOut) {
            $checkOut = now();
        }

        if ($status === 'checked_in') {
            $checkOut = null;
        }

        $data = $validator->validated();
        $data['status'] = $status;
        $data['check_in_at'] = $checkIn;
        $data['check_out_at'] = $checkOut;
        $data['duration_minutes'] = ($status === 'checked_out' && $checkOut)
            ? (int) round($checkIn->diffInMinutes($checkOut))
            : null;
        $data['number_of_visitors'] = $request->number_of_visitors ?? 1;

        $visitorLog->update($data);

        return redirect()->back()->with('success', __('Visitor log updated successfully'));
    }

    public function checkout(VisitorLog $visitorLog)
    {
        if (!Auth::user()->can('checkout-visitors')) {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }

        if (!$this->canAccessRecord($visitorLog)) {
            return redirect()->back()->with('error', __('You do not have permission to update this visitor log'));
        }

        if ($visitorLog->status !== 'checked_in') {
            return redirect()->back()->with('error', __('Only checked-in visitors can be checked out'));
        }

        $checkOut = now();
        $visitorLog->update([
            'check_out_at' => $checkOut,
            'duration_minutes' => (int) round($visitorLog->check_in_at->diffInMinutes($checkOut)),
            'status' => 'checked_out',
        ]);

        return redirect()->back()->with('success', __('Visitor checked out successfully'));
    }

    public function destroy(VisitorLog $visitorLog)
    {
        if (!Auth::user()->can('delete-visitors')) {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }

        if (!$this->canAccessRecord($visitorLog)) {
            return redirect()->back()->with('error', __('You do not have permission to delete this visitor log'));
        }

        $visitorLog->delete();

        return redirect()->back()->with('success', __('Visitor log deleted successfully'));
    }

    private function canAccessRecord(VisitorLog $visitorLog): bool
    {
        if (!in_array($visitorLog->created_by, getCompanyAndUsersId())) {
            return false;
        }

        if (Auth::user()->can('manage-any-visitors')) {
            return true;
        }

        return Auth::user()->can('manage-own-visitors')
            && ($visitorLog->logged_by === Auth::id() || $visitorLog->host_user_id === Auth::id());
    }

    private function applyFilters(Request $request, Builder $query): void
    {
        if ($request->filled('search')) {
            $search = $request->search;
            $query->where(function ($q) use ($search) {
                $q->where('visitor_name', 'like', "%{$search}%")
                    ->orWhere('visitor_phone', 'like', "%{$search}%")
                    ->orWhere('visitor_email', 'like', "%{$search}%")
                    ->orWhere('visitor_company', 'like', "%{$search}%")
                    ->orWhere('purpose', 'like', "%{$search}%")
                    ->orWhereHas('host', function ($host) use ($search) {
                        $host->where('name', 'like', "%{$search}%");
                    })
                    ->orWhereHas('loggedBy', function ($logger) use ($search) {
                        $logger->where('name', 'like', "%{$search}%");
                    });
            });
        }

        if ($request->filled('status') && $request->status !== 'all') {
            $query->where('status', $request->status);
        }

        if ($request->filled('purpose')) {
            $query->where('purpose', $request->purpose);
        }

        if ($request->filled('date_from')) {
            $query->whereDate('check_in_at', '>=', $request->date_from);
        }

        if ($request->filled('date_to')) {
            $query->whereDate('check_in_at', '<=', $request->date_to);
        }
    }

    private function visitorStatusCounts(Builder $query): array
    {
        $counts = (clone $query)->selectRaw('status, count(*) as total')->groupBy('status')->pluck('total', 'status');

        return [
            'all' => (clone $query)->count(),
            'checked_in' => (int) ($counts['checked_in'] ?? 0),
            'checked_out' => (int) ($counts['checked_out'] ?? 0),
            'cancelled' => (int) ($counts['cancelled'] ?? 0),
        ];
    }

    private function applySorting(Request $request, Builder $query): void
    {
        $allowedSortFields = ['id', 'visitor_name', 'purpose', 'check_in_at', 'check_out_at', 'duration_minutes', 'status'];

        if ($request->filled('sort_field') && in_array($request->sort_field, $allowedSortFields)) {
            $sortDirection = in_array($request->sort_direction, ['asc', 'desc']) ? $request->sort_direction : 'asc';
            $query->orderBy($request->sort_field, $sortDirection);
            return;
        }

        $query->orderByDesc('check_in_at');
    }

    private function rules(): array
    {
        return [
            'host_user_id' => 'required|exists:users,id',
            'visitor_name' => 'required|string|max:255',
            'visitor_phone' => 'nullable|string|max:50',
            'visitor_email' => 'nullable|email|max:255',
            'visitor_company' => 'nullable|string|max:255',
            'id_type' => 'nullable|string|max:100',
            'id_number' => 'nullable|string|max:100',
            'purpose' => 'required|string|max:255',
            'purpose_details' => 'nullable|string',
            'check_in_at' => 'required|date',
            'check_out_at' => 'nullable|date',
            'status' => 'nullable|in:checked_in,checked_out,cancelled',
            'badge_number' => 'nullable|string|max:100',
            'vehicle_number' => 'nullable|string|max:100',
            'number_of_visitors' => 'nullable|integer|min:1|max:1000',
            'notes' => 'nullable|string',
        ];
    }
}
