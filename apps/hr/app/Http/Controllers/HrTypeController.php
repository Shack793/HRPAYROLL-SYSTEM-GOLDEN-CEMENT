<?php

namespace App\Http\Controllers;

use App\Models\HrType;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\Auth;
use Illuminate\Support\Facades\Validator;
use Inertia\Inertia;

class HrTypeController extends Controller
{
    public function index(Request $request)
    {
        if (!Auth::user()->can('manage-hr-types')) {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }

        $category = $request->get('category', 'assessment');
        if (!array_key_exists($category, HrType::CATEGORIES)) {
            $category = 'assessment';
        }

        $query = HrType::where('category', $category)
            ->where(function ($q) {
                if (Auth::user()->can('manage-any-hr-types')) {
                    $q->whereIn('created_by', getCompanyAndUsersId());
                } elseif (Auth::user()->can('manage-own-hr-types')) {
                    $q->where('created_by', Auth::id());
                } else {
                    $q->whereRaw('1 = 0');
                }
            });

        if ($request->filled('search')) {
            $search = $request->search;
            $query->where(function ($q) use ($search) {
                $q->where('name', 'like', "%{$search}%")
                    ->orWhere('description', 'like', "%{$search}%");
            });
        }

        if ($request->filled('status') && $request->status !== 'all') {
            $query->where('status', $request->status);
        }

        $sortField = $request->get('sort_field', 'created_at');
        $sortDirection = $request->get('sort_direction', 'desc');
        $allowedSortFields = ['name', 'created_at', 'id'];
        if (!in_array($sortField, $allowedSortFields, true)) {
            $sortField = 'created_at';
        }
        if (!in_array($sortDirection, ['asc', 'desc'], true)) {
            $sortDirection = 'desc';
        }

        $hrTypes = $query->orderBy($sortField, $sortDirection)->paginate($request->per_page ?? 10);

        $counts = [];
        foreach (array_keys(HrType::CATEGORIES) as $key) {
            $counts[$key] = HrType::where('category', $key)
                ->whereIn('created_by', getCompanyAndUsersId())
                ->count();
        }

        return Inertia::render('hr/hr-types/index', [
            'hrTypes' => $hrTypes,
            'categories' => collect(HrType::CATEGORIES)->map(fn ($label, $key) => [
                'value' => $key,
                'label' => $label,
                'count' => $counts[$key] ?? 0,
            ])->values(),
            'filters' => $request->all(['category', 'search', 'status', 'sort_field', 'sort_direction', 'per_page']),
        ]);
    }

    public function store(Request $request)
    {
        if (!Auth::user()->can('create-hr-types')) {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }

        $validator = Validator::make($request->all(), [
            'category' => 'required|string|in:'.implode(',', array_keys(HrType::CATEGORIES)),
            'name' => 'required|string|max:255',
            'description' => 'nullable|string',
            'status' => 'nullable|string|in:active,inactive',
        ]);

        if ($validator->fails()) {
            return redirect()->back()->withErrors($validator)->withInput();
        }

        $exists = HrType::where('category', $request->category)
            ->whereIn('created_by', getCompanyAndUsersId())
            ->get(['name'])
            ->contains(fn ($type) => mb_strtolower(trim((string) $type->name)) === mb_strtolower(trim((string) $request->name)));

        if ($exists) {
            return redirect()->back()->with('error', __('This type already exists for the selected category.'));
        }

        HrType::create([
            'category' => $request->category,
            'name' => $request->name,
            'description' => $request->description,
            'status' => $request->status ?? 'active',
            'created_by' => creatorId(),
        ]);

        return redirect()->back()->with('success', __('HR type created successfully'));
    }

    public function update(Request $request, $hrTypeId)
    {
        if (!Auth::user()->can('edit-hr-types')) {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }

        $hrType = HrType::where('id', $hrTypeId)
            ->whereIn('created_by', getCompanyAndUsersId())
            ->first();

        if (!$hrType) {
            return redirect()->back()->with('error', __('HR type not found.'));
        }

        $validator = Validator::make($request->all(), [
            'category' => 'required|string|in:'.implode(',', array_keys(HrType::CATEGORIES)),
            'name' => 'required|string|max:255',
            'description' => 'nullable|string',
            'status' => 'nullable|string|in:active,inactive',
        ]);

        if ($validator->fails()) {
            return redirect()->back()->withErrors($validator)->withInput();
        }

        $exists = HrType::where('category', $request->category)
            ->whereIn('created_by', getCompanyAndUsersId())
            ->where('id', '!=', $hrType->id)
            ->get(['name'])
            ->contains(fn ($type) => mb_strtolower(trim((string) $type->name)) === mb_strtolower(trim((string) $request->name)));

        if ($exists) {
            return redirect()->back()->with('error', __('This type already exists for the selected category.'));
        }

        $hrType->update([
            'category' => $request->category,
            'name' => $request->name,
            'description' => $request->description,
            'status' => $request->status ?? 'active',
        ]);

        return redirect()->back()->with('success', __('HR type updated successfully'));
    }

    public function destroy($hrTypeId)
    {
        if (!Auth::user()->can('delete-hr-types')) {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }

        $hrType = HrType::where('id', $hrTypeId)
            ->whereIn('created_by', getCompanyAndUsersId())
            ->first();

        if (!$hrType) {
            return redirect()->back()->with('error', __('HR type not found.'));
        }

        $inUse = match ($hrType->category) {
            'assessment' => $hrType->candidateAssessments()->exists(),
            'warning' => $hrType->warnings()->exists(),
            'termination' => $hrType->terminations()->exists(),
            'complaint' => $hrType->complaints()->exists(),
            default => false,
        };

        if ($inUse) {
            return redirect()->back()->with('error', __('Cannot delete this type because it is used by existing records. Deactivate it instead.'));
        }

        $hrType->delete();

        return redirect()->back()->with('success', __('HR type deleted successfully'));
    }

    public function toggleStatus($hrTypeId)
    {
        if (!Auth::user()->can('edit-hr-types')) {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }

        $hrType = HrType::where('id', $hrTypeId)
            ->whereIn('created_by', getCompanyAndUsersId())
            ->first();

        if (!$hrType) {
            return redirect()->back()->with('error', __('HR type not found.'));
        }

        $hrType->update([
            'status' => $hrType->status === 'active' ? 'inactive' : 'active',
        ]);

        return redirect()->back()->with('success', __('HR type status updated successfully'));
    }
}
