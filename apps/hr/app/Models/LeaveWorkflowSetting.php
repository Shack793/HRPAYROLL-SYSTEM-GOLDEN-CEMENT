<?php

namespace App\Models;

use Illuminate\Database\Eloquent\Model;

class LeaveWorkflowSetting extends Model
{
    protected $fillable = [
        'company_id',
        'hr_approver_ids',
        'email_notifications_enabled',
        'sms_notifications_enabled',
        'twilio_account_sid',
        'twilio_auth_token',
        'twilio_from_number',
    ];

    protected $casts = [
        'hr_approver_ids' => 'array',
        'email_notifications_enabled' => 'boolean',
        'sms_notifications_enabled' => 'boolean',
        'twilio_auth_token' => 'encrypted',
    ];
}
