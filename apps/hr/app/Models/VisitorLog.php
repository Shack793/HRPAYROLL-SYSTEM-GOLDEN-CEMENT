<?php

namespace App\Models;

use Illuminate\Database\Eloquent\Factories\HasFactory;

class VisitorLog extends BaseModel
{
    use HasFactory;

    protected $fillable = [
        'host_user_id',
        'logged_by',
        'visitor_name',
        'visitor_phone',
        'visitor_email',
        'visitor_company',
        'id_type',
        'id_number',
        'purpose',
        'purpose_details',
        'check_in_at',
        'check_out_at',
        'duration_minutes',
        'status',
        'badge_number',
        'vehicle_number',
        'number_of_visitors',
        'notes',
        'created_by',
    ];

    protected $casts = [
        'check_in_at' => 'datetime',
        'check_out_at' => 'datetime',
        'duration_minutes' => 'integer',
        'number_of_visitors' => 'integer',
    ];

    public function host()
    {
        return $this->belongsTo(User::class, 'host_user_id');
    }

    public function loggedBy()
    {
        return $this->belongsTo(User::class, 'logged_by');
    }

    public function creator()
    {
        return $this->belongsTo(User::class, 'created_by');
    }
}
