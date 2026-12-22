<?php

namespace App\Http\Controllers;

use App\Models\SalaryComponent;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\Auth;
use Illuminate\Support\Facades\Validator;
use Inertia\Inertia;

class SalaryComponentController extends Controller
{
    public function index(Request $request)
    {
        if (Auth::user()->can('manage-salary-components')) {
            $query = SalaryComponent::with(['creator'])->where(function ($q) {
                if (Auth::user()->can('manage-any-salary-components')) {
                    $q->whereIn('created_by',  getCompanyAndUsersId());
                } elseif (Auth::user()->can('manage-own-salary-components')) {
                    $q->where('created_by', Auth::id());
                } else {
                    $q->whereRaw('1 = 0');
                }
            });

            // Handle search
            if ($request->has('search') && !empty($request->search)) {
                $query->where(function ($q) use ($request) {
                    $q->where('name', 'like', '%' . $request->search . '%')
                        ->orWhere('description', 'like', '%' . $request->search . '%');
                });
            }

            // Handle type filter
            if ($request->has('type') && !empty($request->type) && $request->type !== 'all') {
                $query->where('type', $request->type);
            }

            // Handle calculation type filter
            if ($request->has('calculation_type') && !empty($request->calculation_type) && $request->calculation_type !== 'all') {
                $query->where('calculation_type', $request->calculation_type);
            }

            // Handle status filter
            if ($request->has('status') && !empty($request->status) && $request->status !== 'all') {
                $query->where('status', $request->status);
            }

            // Handle sorting
            if ($request->has('sort_field') && !empty($request->sort_field)) {
                $sortField = $request->sort_field;
                $sortDirection = $request->sort_direction ?? 'asc';
                
                if ($sortField === 'name') {
                    $query->orderBy('name', $sortDirection);
                } else {
                    $query->orderBy('id', 'desc');
                }
            } else {
                $query->orderBy('id', 'desc');
            }

            $salaryComponents = $query->paginate($request->per_page ?? 10);

            return Inertia::render('hr/salary-components/index', [
                'salaryComponents' => $salaryComponents,
                'filters' => $request->all(['search', 'type', 'calculation_type', 'status', 'sort_field', 'sort_direction', 'per_page']),
            ]);
        } else {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }
    }

    public function store(Request $request)
    {
        $validated = $this->validateComponent($request);

        $validated['created_by'] = creatorId();
        $validated['status'] = $validated['status'] ?? 'active';
        $validated['is_taxable'] = $validated['is_taxable'] ?? true;
        $validated['is_mandatory'] = $validated['is_mandatory'] ?? false;
        $validated['is_graduated_tax'] = (bool) ($validated['is_graduated_tax'] ?? false);
        $validated['is_income_tax'] = $validated['is_graduated_tax']
            ? true
            : (bool) ($validated['is_income_tax'] ?? false);

        if ($validated['is_graduated_tax']) {
            $validated['type'] = 'deduction';
            $validated['calculation_type'] = 'fixed';
            $validated['default_amount'] = 0;
            $validated['percentage_of_basic'] = null;
            $validated['tax_bands'] = $this->normalizeTaxBands($validated['tax_bands']);
        } else {
            $validated['tax_bands'] = null;
            $validated['tax_year'] = null;
            $validated['tax_band_period'] = 'monthly';
            if ($validated['calculation_type'] === 'fixed') {
                $validated['percentage_of_basic'] = null;
            } else {
                $validated['default_amount'] = 0;
            }
        }

        // Check if component with same name already exists
        $exists = SalaryComponent::where('name', $validated['name'])
            ->whereIn('created_by', getCompanyAndUsersId())
            ->exists();

        if ($exists) {
            return redirect()->back()->with('error', __('Salary component with this name already exists.'));
        }

        SalaryComponent::create($validated);

        return redirect()->back()->with('success', __('Salary component created successfully.'));
    }

    public function update(Request $request, $salaryComponentId)
    {
        $salaryComponent = SalaryComponent::where('id', $salaryComponentId)
            ->whereIn('created_by', getCompanyAndUsersId())
            ->first();

        if ($salaryComponent) {
            try {
                $validated = $this->validateComponent($request);
                $validated['is_graduated_tax'] = (bool) ($validated['is_graduated_tax'] ?? false);
                $validated['is_income_tax'] = $validated['is_graduated_tax']
                    ? true
                    : (bool) ($validated['is_income_tax'] ?? false);

                if ($validated['is_graduated_tax']) {
                    $validated['type'] = 'deduction';
                    $validated['calculation_type'] = 'fixed';
                    $validated['default_amount'] = 0;
                    $validated['percentage_of_basic'] = null;
                    $validated['tax_bands'] = $this->normalizeTaxBands($validated['tax_bands']);
                } else {
                    $validated['tax_bands'] = null;
                    $validated['tax_year'] = null;
                    $validated['tax_band_period'] = 'monthly';
                    if ($validated['calculation_type'] === 'fixed') {
                        $validated['percentage_of_basic'] = null;
                    } else {
                        $validated['default_amount'] = 0;
                    }
                }

                // Check if component with same name already exists (excluding current)
                $exists = SalaryComponent::where('name', $validated['name'])
                    ->whereIn('created_by', getCompanyAndUsersId())
                    ->where('id', '!=', $salaryComponentId)
                    ->exists();

                if ($exists) {
                    return redirect()->back()->with('error', __('Salary component with this name already exists.'));
                }

                $salaryComponent->update($validated);

                return redirect()->back()->with('success', __('Salary component updated successfully'));
            } catch (\Exception $e) {
                return redirect()->back()->with('error', $e->getMessage() ?: __('Failed to update salary component'));
            }
        } else {
            return redirect()->back()->with('error', __('Salary component Not Found.'));
        }
    }

    public function destroy($salaryComponentId)
    {
        $salaryComponent = SalaryComponent::where('id', $salaryComponentId)
            ->whereIn('created_by', getCompanyAndUsersId())
            ->first();

        if ($salaryComponent) {
            try {
                $salaryComponent->delete();
                return redirect()->back()->with('success', __('Salary component deleted successfully'));
            } catch (\Exception $e) {
                return redirect()->back()->with('error', $e->getMessage() ?: __('Failed to delete salary component'));
            }
        } else {
            return redirect()->back()->with('error', __('Salary component Not Found.'));
        }
    }

    public function toggleStatus($salaryComponentId)
    {
        $salaryComponent = SalaryComponent::where('id', $salaryComponentId)
            ->whereIn('created_by', getCompanyAndUsersId())
            ->first();

        if ($salaryComponent) {
            try {
                $salaryComponent->status = $salaryComponent->status === 'active' ? 'inactive' : 'active';
                $salaryComponent->save();

                return redirect()->back()->with('success', __('Salary component status updated successfully'));
            } catch (\Exception $e) {
                return redirect()->back()->with('error', $e->getMessage() ?: __('Failed to update salary component status'));
            }
        } else {
            return redirect()->back()->with('error', __('Salary component Not Found.'));
        }
    }

    private function validateComponent(Request $request): array
    {
        $validator = Validator::make($request->all(), [
            'name' => 'required|string|max:255',
            'description' => 'nullable|string',
            'type' => 'required|in:earning,deduction',
            'calculation_type' => 'required|in:fixed,percentage',
            'default_amount' => 'required_if:calculation_type,fixed|nullable|numeric|min:0',
            'percentage_of_basic' => 'required_if:calculation_type,percentage|nullable|numeric|min:0|max:100',
            'is_taxable' => 'sometimes|boolean',
            'is_mandatory' => 'sometimes|boolean',
            'is_graduated_tax' => 'sometimes|boolean',
            'is_income_tax' => 'sometimes|boolean',
            'tax_band_period' => 'required_if:is_graduated_tax,1|in:monthly,annual',
            'tax_year' => 'required_if:is_graduated_tax,1|integer|min:2000|max:2100',
            'tax_bands' => 'required_if:is_graduated_tax,1|array|min:2',
            'tax_bands.*.limit' => 'nullable|numeric|min:0',
            'tax_bands.*.rate' => 'required_with:tax_bands|numeric|min:0|max:100',
            'status' => 'nullable|in:active,inactive',
        ]);

        $validator->after(function ($validator) use ($request) {
            if (! filter_var($request->input('is_graduated_tax', false), FILTER_VALIDATE_BOOLEAN)) {
                return;
            }

            if ($request->input('type') !== 'deduction') {
                $validator->errors()->add('type', __('Graduated income tax must be a deduction.'));
            }

            $bands = $request->input('tax_bands', []);
            if (! is_array($bands) || count($bands) < 2) {
                return;
            }

            $previousRate = -1;
            foreach (array_values($bands) as $index => $band) {
                $limit = $band['limit'] ?? null;
                $rate = isset($band['rate']) && is_numeric($band['rate']) ? (float) $band['rate'] : null;
                $isLast = $index === count($bands) - 1;

                if ($isLast && $limit !== null && $limit !== '') {
                    $validator->errors()->add("tax_bands.{$index}.limit", __('The last tax band must be unlimited.'));
                } elseif (! $isLast && (! is_numeric($limit) || (float) $limit <= 0)) {
                    $validator->errors()->add("tax_bands.{$index}.limit", __('Each tax band before the last needs a positive income limit.'));
                }

                if ($rate !== null && $rate < $previousRate) {
                    $validator->errors()->add("tax_bands.{$index}.rate", __('Tax rates must not decrease between bands.'));
                }

                if ($rate !== null) {
                    $previousRate = $rate;
                }
            }
        });

        return $validator->validate();
    }

    private function normalizeTaxBands(array $bands): array
    {
        return array_values(array_map(fn ($band) => [
            'limit' => isset($band['limit']) && $band['limit'] !== '' ? round((float) $band['limit'], 2) : null,
            'rate' => round((float) $band['rate'], 4),
        ], $bands));
    }
}
