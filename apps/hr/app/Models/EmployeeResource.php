<?php

namespace App\Models;

use Illuminate\Database\Eloquent\Model;

class EmployeeResource extends Model
{
    protected $fillable = [
        'title',
        'description',
        'file_name',
        'file_path',
        'mime_type',
        'file_size',
        'role_names',
        'department_ids',
        'status',
        'created_by',
    ];

    protected function casts(): array
    {
        return [
            'file_size' => 'integer',
            'role_names' => 'array',
            'department_ids' => 'array',
        ];
    }
}
