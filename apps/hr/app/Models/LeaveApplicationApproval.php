<?php

namespace App\Models;

use Illuminate\Database\Eloquent\Model;

class LeaveApplicationApproval extends Model
{
    protected $fillable = [
        'leave_application_id',
        'stage',
        'approver_id',
        'status',
        'comments',
        'decided_at',
    ];

    protected $casts = [
        'decided_at' => 'datetime',
    ];

    public function leaveApplication()
    {
        return $this->belongsTo(LeaveApplication::class);
    }

    public function approver()
    {
        return $this->belongsTo(User::class, 'approver_id');
    }
}
