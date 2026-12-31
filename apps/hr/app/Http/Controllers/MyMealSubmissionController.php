<?php

namespace App\Http\Controllers;

use App\Models\MealMenuSchedule;
use App\Models\MealSelection;
use Carbon\Carbon;
use Illuminate\Http\Request;
use Inertia\Inertia;

/** An employee's own lunch choices, newest first. The chef's full list is ChefMealSubmissionController. */
class MyMealSubmissionController extends Controller
{
    public function index(Request $request)
    {
        $validated = $request->validate([
            'per_page' => 'nullable|integer|min:1|max:100',
        ]);

        $query = MealSelection::with('menu')
            ->where('employee_id', $request->user()->id)
            ->orderByDesc('service_date');

        $row = fn (MealSelection $selection) => [
            'id' => $selection->id,
            'service_date' => $selection->service_date?->toDateString(),
            'selection_type' => $selection->selection_type,
            'menu_name' => $selection->menu?->name,
            'selected_at' => $selection->selected_at?->format('H:i'),
        ];

        $today = (clone $query)->whereDate('service_date', Carbon::today())->first();

        $submissions = $query->paginate($validated['per_page'] ?? 25)->withQueryString();
        $submissions->getCollection()->transform($row);

        $scheduledMenus = MealMenuSchedule::whereIn('created_by', getCompanyAndUsersId())
            ->whereDate('schedule_date', '>=', Carbon::today()->toDateString())
            ->with('menu:id,name')
            ->orderBy('schedule_date')
            ->orderBy('id')
            ->get()
            ->groupBy(fn (MealMenuSchedule $schedule) => $schedule->schedule_date->toDateString())
            ->map(fn ($group, $date) => [
                'date' => $date,
                'menus' => $group
                    ->map(fn (MealMenuSchedule $schedule) => $schedule->menu?->name)
                    ->filter()
                    ->unique()
                    ->values()
                    ->all(),
            ])
            ->values();

        return Inertia::render('hr/meal-menus/my-submissions', [
            'submissions' => $submissions,
            'today' => $today ? $row($today) : null,
            'scheduledMenus' => $scheduledMenus,
        ]);
    }
}
