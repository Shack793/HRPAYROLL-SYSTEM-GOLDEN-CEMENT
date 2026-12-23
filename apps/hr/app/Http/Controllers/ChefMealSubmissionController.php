<?php

namespace App\Http\Controllers;

use App\Models\MealSelection;
use App\Models\MealMenu;
use Carbon\Carbon;
use Illuminate\Http\Request;
use Inertia\Inertia;

class ChefMealSubmissionController extends Controller
{
    public function index(Request $request)
    {
        $validated = $request->validate([
            'date' => 'nullable|date_format:Y-m-d',
            'per_page' => 'nullable|integer|min:1|max:100',
        ]);
        $serviceDate = $validated['date'] ?? Carbon::today()->toDateString();

        $query = MealSelection::with(['employee.employee.department', 'menu'])
            ->whereIn('created_by', getCompanyAndUsersId())
            ->whereDate('service_date', $serviceDate)
            ->orderBy('selection_type')
            ->orderBy('employee_id');

        $dailyResponses = (clone $query)->get();
        $menuCounts = MealMenu::whereIn('created_by', getCompanyAndUsersId())
            ->orderBy('name')
            ->get(['id', 'name'])
            ->map(fn (MealMenu $menu) => [
                'name' => $menu->name,
                'count' => $dailyResponses
                    ->where('selection_type', 'menu')
                    ->where('meal_menu_id', $menu->id)
                    ->count(),
            ])
            ->values();

        $submissions = $query->paginate($validated['per_page'] ?? 25)->withQueryString();
        $submissions->getCollection()->transform(fn (MealSelection $selection) => [
                'id' => $selection->id,
                'employee_id' => $selection->employee_id,
                'employee_name' => $selection->employee?->name,
                'employee_number' => $selection->employee?->employee?->employee_id,
                'department' => $selection->employee?->employee?->department?->name,
                'selection_type' => $selection->selection_type,
                'menu_name' => $selection->menu?->name,
                'selected_at' => $selection->selected_at?->format('H:i'),
            ]);

        return Inertia::render('hr/meal-menus/submissions', [
            'submissions' => $submissions,
            'menuCounts' => $menuCounts,
            'noneCount' => $dailyResponses->where('selection_type', 'none')->count(),
            'date' => $serviceDate,
        ]);
    }
}
