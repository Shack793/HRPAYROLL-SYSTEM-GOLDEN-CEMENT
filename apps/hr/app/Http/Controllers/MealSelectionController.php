<?php

namespace App\Http\Controllers;

use App\Models\AttendanceRecord;
use App\Models\MealMenu;
use App\Models\MealSelection;
use Carbon\Carbon;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\Auth;

class MealSelectionController extends Controller
{
    public function store(Request $request)
    {
        $employee = Auth::user();
        abort_unless($employee->type === 'employee' && $employee->can('clock-in-out'), 403);

        $validated = $request->validate([
            'selection_type' => 'required|in:menu,none',
            'meal_menu_id' => 'nullable|required_if:selection_type,menu|integer',
        ]);
        $serviceDate = Carbon::today();

        $attendance = AttendanceRecord::where('employee_id', $employee->id)
            ->whereDate('date', $serviceDate)
            ->whereNotNull('clock_in')
            ->first();

        if (! $attendance) {
            return redirect()->back()->withErrors([
                'meal_selection' => __('Clock in before submitting your meal choice.'),
            ]);
        }

        $menu = null;
        if ($validated['selection_type'] === 'menu') {
            $menu = MealMenu::whereKey($validated['meal_menu_id'])
                ->whereIn('created_by', getCompanyAndUsersId())
                ->where('is_active', true)
                ->firstOrFail();
        }

        $selection = MealSelection::where('employee_id', $employee->id)
            ->whereDate('service_date', $serviceDate)
            ->first();

        if (! $selection) {
            $selection = new MealSelection([
                'employee_id' => $employee->id,
                'service_date' => $serviceDate->toDateString(),
            ]);
        }

        $selection->fill([
            'meal_menu_id' => $menu?->id,
            'created_by' => creatorId(),
            'selection_type' => $validated['selection_type'],
            'selected_at' => now(),
        ])->save();

        return redirect()->back()->with('success', __('Your meal choice has been saved.'));
    }
}
