<?php

namespace App\Models;

use Illuminate\Database\Eloquent\Model;
use Illuminate\Database\Eloquent\Relations\BelongsTo;

class AttendanceFaceVerification extends Model
{
    protected $fillable = [
        'user_id',
        'attendance_record_id',
        'action',
        'image_path',
        'distance',
        'matched',
        'ip_address',
        'created_by',
    ];

    protected $casts = [
        'distance' => 'float',
        'matched' => 'boolean',
    ];

    public function user(): BelongsTo
    {
        return $this->belongsTo(User::class);
    }
}
