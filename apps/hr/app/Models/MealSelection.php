<?php

namespace App\Models;

use Illuminate\Database\Eloquent\Model;

class MealSelection extends Model
{
    protected $fillable = [
        'employee_id',
        'meal_menu_id',
        'created_by',
        'service_date',
        'selection_type',
        'selected_at',
    ];

    protected $casts = [
        'service_date' => 'date',
        'selected_at' => 'datetime',
    ];

    public function employee()
    {
        return $this->belongsTo(User::class, 'employee_id');
    }

    public function menu()
    {
        return $this->belongsTo(MealMenu::class, 'meal_menu_id');
    }
}
