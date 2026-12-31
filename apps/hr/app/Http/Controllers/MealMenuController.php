<?php

namespace App\Http\Controllers;

use App\Models\MealMenu;
use App\Models\MealMenuSchedule;
use Carbon\Carbon;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\Auth;
use Illuminate\Support\Facades\DB;
use Illuminate\Support\Facades\Storage;
use Illuminate\Validation\ValidationException;
use Inertia\Inertia;
use RuntimeException;

class MealMenuController extends Controller
{
    public function index(Request $request)
    {
        $validated = $request->validate([
            'schedule_date' => 'nullable|date_format:Y-m-d',
        ]);
        $companyIds = getCompanyAndUsersId();
        $scheduleDate = Carbon::parse($validated['schedule_date'] ?? Carbon::today()->toDateString());

        $menus = MealMenu::whereIn('created_by', $companyIds)
            ->with('creator:id,name')
            ->orderByDesc('is_active')
            ->orderBy('name')
            ->get()
            ->map(fn (MealMenu $menu) => [
                'id' => $menu->id,
                'name' => $menu->name,
                'description' => $menu->description,
                'image_url' => $menu->image_path ? Storage::disk('public')->url($menu->image_path) : null,
                'is_active' => $menu->is_active,
                'created_by_name' => $menu->creator?->name,
            ]);

        $dayMenuIds = MealMenuSchedule::whereIn('created_by', $companyIds)
            ->whereDate('schedule_date', $scheduleDate->toDateString())
            ->pluck('meal_menu_id')
            ->map(fn ($id) => (int) $id)
            ->unique()
            ->values();

        $schedules = MealMenuSchedule::whereIn('created_by', $companyIds)
            ->with('menu:id,name,is_active')
            ->orderBy('schedule_date')
            ->orderBy('id')
            ->get()
            ->groupBy(fn (MealMenuSchedule $schedule) => $schedule->schedule_date->toDateString())
            ->map(fn ($group, $date) => [
                'date' => $date,
                'menus' => $group
                    ->map(fn (MealMenuSchedule $schedule) => [
                        'id' => $schedule->menu?->id,
                        'name' => $schedule->menu?->name ?? __('Unavailable menu'),
                        'is_active' => (bool) $schedule->menu?->is_active,
                    ])
                    ->filter(fn ($menu) => $menu['id'] !== null)
                    ->unique('id')
                    ->values()
                    ->all(),
            ])
            ->values();

        return Inertia::render('hr/meal-menus/index', [
            'menus' => $menus,
            'scheduleDate' => $scheduleDate->toDateString(),
            'dayMenuIds' => $dayMenuIds,
            'schedules' => $schedules,
        ]);
    }

    public function schedule(Request $request)
    {
        $validated = $request->validate([
            'date' => 'nullable|date_format:Y-m-d',
            'dates' => 'nullable|array|min:1|max:366',
            'dates.*' => 'date_format:Y-m-d',
            'start_date' => 'nullable|date_format:Y-m-d',
            'end_date' => 'nullable|date_format:Y-m-d|after_or_equal:start_date',
            'meal_menu_ids' => 'nullable|array',
            'meal_menu_ids.*' => 'integer|distinct',
        ]);
        $companyIds = getCompanyAndUsersId();
        $dates = collect();

        if (! empty($validated['dates'])) {
            $dates = collect($validated['dates']);
        } elseif (! empty($validated['start_date'])) {
            $start = Carbon::createFromFormat('Y-m-d', $validated['start_date'])->startOfDay();
            $end = Carbon::createFromFormat('Y-m-d', $validated['end_date'] ?? $validated['start_date'])->startOfDay();
            for ($day = $start->copy(); $day->lte($end); $day->addDay()) {
                $dates->push($day->toDateString());
            }
        } elseif (! empty($validated['date'])) {
            $dates->push($validated['date']);
        }

        $dates = $dates
            ->map(fn ($date) => Carbon::parse($date)->toDateString())
            ->unique()
            ->sort()
            ->values();

        if ($dates->isEmpty()) {
            throw ValidationException::withMessages([
                'dates' => __('Select at least one date to schedule.'),
            ]);
        }

        if ($dates->count() > 366) {
            throw ValidationException::withMessages([
                'dates' => __('You can schedule at most 366 days at once.'),
            ]);
        }

        $menuIds = collect($validated['meal_menu_ids'] ?? [])
            ->map(fn ($id) => (int) $id)
            ->unique()
            ->values();

        if ($menuIds->isNotEmpty()) {
            $validMenuCount = MealMenu::whereIn('id', $menuIds)
                ->whereIn('created_by', $companyIds)
                ->where('is_active', true)
                ->count();

            if ($validMenuCount !== $menuIds->count()) {
                throw ValidationException::withMessages([
                    'meal_menu_ids' => __('Select only active meal menus from your company.'),
                ]);
            }
        }

        DB::transaction(function () use ($companyIds, $dates, $menuIds) {
            foreach ($dates as $scheduleDate) {
                MealMenuSchedule::whereIn('created_by', $companyIds)
                    ->whereDate('schedule_date', $scheduleDate)
                    ->delete();
            }

            foreach ($dates as $scheduleDate) {
                foreach ($menuIds as $menuId) {
                    MealMenuSchedule::create([
                        'meal_menu_id' => $menuId,
                        'schedule_date' => $scheduleDate,
                        'created_by' => creatorId(),
                        'created_by_user_id' => Auth::id(),
                    ]);
                }
            }
        });

        if ($menuIds->isEmpty()) {
            $message = __('Menu schedule cleared for :count day(s). All active menus are available by default.', ['count' => $dates->count()]);
        } elseif ($dates->count() === 1) {
            $message = __('Menu selection saved for :date.', ['date' => $dates->first()]);
        } else {
            $message = __('Menu selection saved for :count days (:start to :end).', [
                'count' => $dates->count(),
                'start' => $dates->first(),
                'end' => $dates->last(),
            ]);
        }

        return redirect()->back()->with('success', $message);
    }

    public function destroySchedule(Request $request)
    {
        $validated = $request->validate([
            'date' => 'required|date_format:Y-m-d',
        ]);

        MealMenuSchedule::whereIn('created_by', getCompanyAndUsersId())
            ->whereDate('schedule_date', $validated['date'])
            ->delete();

        return redirect()->back()->with('success', __('Menu schedule removed for :date.', ['date' => $validated['date']]));
    }

    public function store(Request $request)
    {
        $validated = $request->validate([
            'name' => 'required|string|max:255',
            'description' => 'nullable|string|max:4000',
            'image' => 'nullable|image|mimes:jpg,jpeg,png,webp|max:5120',
            'is_active' => 'sometimes|boolean',
        ]);

        $imagePath = $request->file('image')?->store('meal-menus', 'public');
        if ($request->hasFile('image') && ! $imagePath) {
            throw new RuntimeException(__('Unable to store the meal menu image.'));
        }

        try {
            MealMenu::create([
                'name' => $validated['name'],
                'description' => $validated['description'] ?? null,
                'image_path' => $imagePath,
                'is_active' => $request->boolean('is_active', true),
                'created_by' => creatorId(),
                'created_by_user_id' => Auth::id(),
            ]);
        } catch (\Throwable $exception) {
            if ($imagePath) {
                Storage::disk('public')->delete($imagePath);
            }

            throw $exception;
        }

        return redirect()->back()->with('success', __('Meal menu added successfully.'));
    }

    public function update(Request $request, MealMenu $mealMenu)
    {
        $mealMenu = $this->findCompanyMenu($mealMenu->id);
        $validated = $request->validate([
            'name' => 'required|string|max:255',
            'description' => 'nullable|string|max:4000',
            'image' => 'nullable|image|mimes:jpg,jpeg,png,webp|max:5120',
            'is_active' => 'sometimes|boolean',
        ]);

        $oldImagePath = $mealMenu->image_path;
        $newImagePath = $request->file('image')?->store('meal-menus', 'public');
        if ($request->hasFile('image') && ! $newImagePath) {
            throw new RuntimeException(__('Unable to store the meal menu image.'));
        }

        try {
            $mealMenu->update([
                'name' => $validated['name'],
                'description' => $validated['description'] ?? null,
                'image_path' => $newImagePath ?? $oldImagePath,
                'is_active' => $request->boolean('is_active', $mealMenu->is_active),
            ]);
        } catch (\Throwable $exception) {
            if ($newImagePath) {
                Storage::disk('public')->delete($newImagePath);
            }

            throw $exception;
        }

        if ($newImagePath && $oldImagePath) {
            Storage::disk('public')->delete($oldImagePath);
        }

        return redirect()->back()->with('success', __('Meal menu updated successfully.'));
    }

    public function toggleStatus(MealMenu $mealMenu)
    {
        $mealMenu = $this->findCompanyMenu($mealMenu->id);
        $mealMenu->update(['is_active' => ! $mealMenu->is_active]);

        return redirect()->back()->with('success', __('Meal menu status updated.'));
    }

    private function findCompanyMenu(int $menuId): MealMenu
    {
        return MealMenu::whereKey($menuId)
            ->whereIn('created_by', getCompanyAndUsersId())
            ->firstOrFail();
    }
}
