<?php

use Illuminate\Database\Migrations\Migration;
use Illuminate\Support\Facades\DB;

return new class extends Migration
{
    private array $permissions = [
        'manage-ip-restriction-settings',
        'create-ip-restriction',
        'edit-ip-restriction',
        'delete-ip-restriction',
    ];

    public function up(): void
    {
        $permissionIds = DB::table('permissions')->whereIn('name', $this->permissions)->pluck('id');
        $roleIds = DB::table('roles')->where('name', 'hr')->pluck('id');

        $rows = [];
        foreach ($roleIds as $roleId) {
            foreach ($permissionIds as $permissionId) {
                $rows[] = ['role_id' => $roleId, 'permission_id' => $permissionId];
            }
        }

        if ($rows !== []) {
            DB::table('role_has_permissions')->insertOrIgnore($rows);
        }
    }

    public function down(): void
    {
        $permissionIds = DB::table('permissions')->whereIn('name', $this->permissions)->pluck('id');
        $roleIds = DB::table('roles')->where('name', 'hr')->pluck('id');

        DB::table('role_has_permissions')
            ->whereIn('role_id', $roleIds)
            ->whereIn('permission_id', $permissionIds)
            ->delete();
    }
};
