<?php

namespace App\Http\Controllers;

use App\Models\MealMenu;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\Auth;
use Illuminate\Support\Facades\Storage;
use Inertia\Inertia;
use RuntimeException;

class MealMenuController extends Controller
{
    public function index()
    {
        $menus = MealMenu::whereIn('created_by', getCompanyAndUsersId())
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

        return Inertia::render('hr/meal-menus/index', ['menus' => $menus]);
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
