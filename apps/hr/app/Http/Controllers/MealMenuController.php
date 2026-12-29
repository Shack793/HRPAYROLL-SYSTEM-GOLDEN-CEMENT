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
        $scheduleWeekStart = $scheduleDate->copy()->startOfWeek(Carbon::MONDAY);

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
            ->where('schedule_scope', 'day')
            ->whereDate('schedule_date', $scheduleDate->toDateString())
            ->pluck('meal_menu_id')
            ->map(fn ($id) => (int) $id)
            ->unique()
            ->values();

        $weekMenuIds = MealMenuSchedule::whereIn('created_by', $companyIds)
            ->where('schedule_scope', 'week')
            ->whereDate('schedule_date', $scheduleWeekStart->toDateString())
            ->pluck('meal_menu_id')
            ->map(fn ($id) => (int) $id)
            ->unique()
            ->values();

        return Inertia::render('hr/meal-menus/index', [
            'menus' => $menus,
            'scheduleDate' => $scheduleDate->toDateString(),
            'scheduleWeekStart' => $scheduleWeekStart->toDateString(),
            'dayMenuIds' => $dayMenuIds,
            'weekMenuIds' => $weekMenuIds,
        ]);
    }

    public function schedule(Request $request)
    {
        $validated = $request->validate([
            'date' => 'required|date_format:Y-m-d',
            'scope' => 'required|in:day,week',
            'meal_menu_ids' => 'nullable|array',
            'meal_menu_ids.*' => 'integer|distinct',
        ]);
        $companyIds = getCompanyAndUsersId();
        $date = Carbon::createFromFormat('Y-m-d', $validated['date'])->startOfDay();
        $scheduleDate = $validated['scope'] === 'week'
            ? $date->copy()->startOfWeek(Carbon::MONDAY)->toDateString()
            : $date->toDateString();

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

        DB::transaction(function () use ($companyIds, $scheduleDate, $validated, $menuIds) {
            MealMenuSchedule::whereIn('created_by', $companyIds)
                ->where('schedule_scope', $validated['scope'])
                ->whereDate('schedule_date', $scheduleDate)
                ->delete();

            foreach ($menuIds as $menuId) {
                MealMenuSchedule::create([
                    'meal_menu_id' => $menuId,
                    'schedule_scope' => $validated['scope'],
                    'schedule_date' => $scheduleDate,
                    'created_by' => creatorId(),
                    'created_by_user_id' => Auth::id(),
                ]);
            }
        });

        if ($menuIds->isEmpty()) {
            $message = __('Schedule cleared. All active menus are available by default.');
        } elseif ($validated['scope'] === 'week') {
            $message = __('Weekly menu selection saved for the week of :date.', ['date' => $scheduleDate]);
        } else {
            $message = __('Menu selection saved for :date.', ['date' => $scheduleDate]);
        }

        return redirect()->back()->with('success', $message);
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
