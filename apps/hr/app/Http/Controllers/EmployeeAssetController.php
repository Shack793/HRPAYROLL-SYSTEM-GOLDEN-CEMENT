<?php

namespace App\Http\Controllers;

use App\Models\AssetAssignment;
use App\Services\AssetPolicy;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\Auth;
use Inertia\Inertia;

class EmployeeAssetController extends Controller
{
    public function index(Request $request)
    {
        $employee = Auth::user();
        abort_unless($employee && $employee->type === 'employee', 404);

        $validated = $request->validate([
            'search' => 'nullable|string|max:255',
            'status' => 'nullable|in:all,awaiting_acceptance,acknowledged',
            'per_page' => 'nullable|integer|min:1|max:100',
        ]);

        $employeeAssignments = AssetAssignment::query()
            ->where('employee_id', $employee->id)
            ->whereNull('checkin_date');

        $statusCounts = [
            'all' => (clone $employeeAssignments)->count(),
            'awaiting_acceptance' => (clone $employeeAssignments)->where('is_acknowledged', false)->count(),
            'acknowledged' => (clone $employeeAssignments)->where('is_acknowledged', true)->count(),
        ];

        $assignmentsQuery = (clone $employeeAssignments)->with(['asset.assetType']);
        $search = trim($validated['search'] ?? '');
        if ($search !== '') {
            $assignmentsQuery->whereHas('asset', function ($assetQuery) use ($search) {
                $assetQuery->where(function ($query) use ($search) {
                    $query->where('name', 'like', "%{$search}%")
                        ->orWhere('asset_code', 'like', "%{$search}%")
                        ->orWhere('serial_number', 'like', "%{$search}%")
                        ->orWhereHas('assetType', fn ($typeQuery) => $typeQuery->where('name', 'like', "%{$search}%"));
                });
            });
        }

        if (($validated['status'] ?? 'all') === 'awaiting_acceptance') {
            $assignmentsQuery->where('is_acknowledged', false);
        } elseif (($validated['status'] ?? 'all') === 'acknowledged') {
            $assignmentsQuery->where('is_acknowledged', true);
        }

        $assignments = $assignmentsQuery
            ->orderByDesc('checkout_date')
            ->orderByDesc('id')
            ->paginate($validated['per_page'] ?? 10)
            ->withQueryString();

        $assignments->getCollection()->transform(function (AssetAssignment $assignment) {
            $policy = AssetPolicy::forAssignment($assignment);

            return [
                'id' => $assignment->id,
                'checkout_date' => $assignment->checkout_date?->toDateString(),
                'expected_return_date' => $assignment->expected_return_date?->toDateString(),
                'checkout_condition' => $assignment->checkout_condition,
                'is_acknowledged' => $assignment->is_acknowledged,
                'acknowledged_at' => $assignment->acknowledged_at,
                'policy' => $policy['policy'],
                'checklist' => $policy['checklist'],
                'asset' => $assignment->asset ? [
                    'name' => $assignment->asset->name,
                    'asset_code' => $assignment->asset->asset_code,
                    'serial_number' => $assignment->asset->serial_number,
                    'type' => $assignment->asset->assetType?->name,
                ] : null,
            ];
        });

        return Inertia::render('hr/my-assets', [
            'assignments' => $assignments,
            'statusCounts' => $statusCounts,
            'filters' => [
                'search' => $search,
                'status' => $validated['status'] ?? 'all',
                'per_page' => $validated['per_page'] ?? 10,
            ],
        ]);
    }
}
