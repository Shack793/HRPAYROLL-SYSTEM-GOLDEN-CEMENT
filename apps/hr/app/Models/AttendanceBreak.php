<?php

namespace App\Models;

use Illuminate\Database\Eloquent\Model;
use Illuminate\Database\Eloquent\Relations\BelongsTo;

class AttendanceBreak extends Model
{
    protected $fillable = [
        'attendance_record_id',
        'started_at',
        'start_ip',
        'start_user_agent',
        'resumed_at',
        'resume_ip',
        'resume_user_agent',
    ];

    protected function casts(): array
    {
        return [
            'started_at' => 'datetime',
            'resumed_at' => 'datetime',
        ];
    }

    public function attendanceRecord(): BelongsTo
    {
        return $this->belongsTo(AttendanceRecord::class);
    }
}
