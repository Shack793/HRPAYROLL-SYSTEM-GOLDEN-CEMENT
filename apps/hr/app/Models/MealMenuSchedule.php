<?php

namespace App\Models;

class MealMenuSchedule extends BaseModel
{
    protected $fillable = [
        'meal_menu_id',
        'schedule_scope',
        'schedule_date',
        'created_by',
        'created_by_user_id',
    ];

    protected $casts = [
        'schedule_date' => 'date',
    ];

    public function menu()
    {
        return $this->belongsTo(MealMenu::class, 'meal_menu_id');
    }

    public function creator()
    {
        return $this->belongsTo(User::class, 'created_by_user_id');
    }
}
