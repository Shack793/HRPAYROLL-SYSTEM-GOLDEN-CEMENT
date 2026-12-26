<?php

namespace App\Models;

class Role extends BaseSpatieRole
{
    protected $fillable = [
        'name',
        'label',
        'description',
        'department_ids',
        'is_active',
        'guard_name',
        'created_by'
    ];

    protected function casts(): array
    {
        return [
            'department_ids' => 'array',
        ];
    }

    protected $appends = ['is_system_role'];

    public function creator()
    {
        return $this->belongsTo(User::class, 'created_by');
    }

    /**
     * Check if this is a system role that shouldn't be deleted
     *
     * @return bool
     */
    public function getIsSystemRoleAttribute()
    {
        $systemRoles = ['superadmin', 'super-admin', 'company'];
        return in_array(strtolower($this->name), $systemRoles);
    }
}