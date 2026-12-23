<?php

namespace App\Models;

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
}
