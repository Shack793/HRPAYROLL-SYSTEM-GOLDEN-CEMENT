<?php

namespace App\Models;

use Illuminate\Database\Eloquent\Model;

class EmployeeFaceDescriptor extends Model
{
    protected $fillable = [
        'user_id',
        'descriptor',
        'image_path',
        'sample_count',
        'created_by',
    ];

    protected $casts = [
        'descriptor' => 'array',
        'sample_count' => 'integer',
    ];
}
