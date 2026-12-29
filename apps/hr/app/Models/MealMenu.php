<?php

namespace App\Models;

use Carbon\Carbon;

class MealMenu extends BaseModel
{
    protected $fillable = [
        'name',
        'description',
        'image_path',
        'is_active',
        'created_by',
        'created_by_user_id',
    ];

    protected $casts = [
        'is_active' => 'boolean',
    ];

    public function selections()
    {
        return $this->hasMany(MealSelection::class);
    }

    public function creator()
    {
        return $this->belongsTo(User::class, 'created_by_user_id');
    }

    public function schedules()
    {
        return $this->hasMany(MealMenuSchedule::class);
    }

    public static function availableForDate(Carbon|string $date, array $companyIds)
    {
        $day = $date instanceof Carbon ? $date->copy() : Carbon::parse($date);
        $activeMenus = fn () => static::query()
            ->whereIn('created_by', $companyIds)
            ->where('is_active', true)
            ->orderBy('name');

        $dayMenuIds = MealMenuSchedule::query()
            ->whereIn('created_by', $companyIds)
            ->where('schedule_scope', 'day')
            ->whereDate('schedule_date', $day->toDateString())
            ->pluck('meal_menu_id')
            ->unique()
            ->values();

        if ($dayMenuIds->isNotEmpty()) {
            $menus = $activeMenus()->whereIn('id', $dayMenuIds)->get();
            if ($menus->isNotEmpty()) {
                return $menus;
            }
        }

        $weekStart = $day->copy()->startOfWeek(Carbon::MONDAY)->toDateString();
        $weekMenuIds = MealMenuSchedule::query()
            ->whereIn('created_by', $companyIds)
            ->where('schedule_scope', 'week')
            ->whereDate('schedule_date', $weekStart)
            ->pluck('meal_menu_id')
            ->unique()
            ->values();

        if ($weekMenuIds->isNotEmpty()) {
            $menus = $activeMenus()->whereIn('id', $weekMenuIds)->get();
            if ($menus->isNotEmpty()) {
                return $menus;
            }
        }

        return $activeMenus()->get();
    }
}
