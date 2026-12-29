<?php

namespace App\Services;

use App\Models\Employee;
use App\Models\User;
use Illuminate\Database\Eloquent\Builder;
use Illuminate\Support\Collection;

class StaffAccessService
{
    public function isCompanyOwner(User $user): bool
    {
        return $user->type === 'company'
            && $user->parentCompanyId() === null
            && ($user->hasRole('company') || ! $user->roles()->exists());
    }

    public function isHrAdmin(User $user): bool
    {
        return $user->hasRole('hr')
            || $user->type === 'hr'
            || ($user->type === 'company' && $user->parentCompanyId() !== null);
    }

    public function hasGlobalScope(User $user): bool
    {
        return $this->isHrAdmin($user) || $this->isCompanyOwner($user);
    }

    public function managedDepartmentIds(User $user): ?array
    {
        if ($this->hasGlobalScope($user)) {
            return null;
        }

        return $user->managedDepartmentIds();
    }

    public function employeeUserIdsForDepartments(array $departmentIds, ?array $companyIds = null): array
    {
        if (empty($departmentIds)) {
            return [];
        }

        $companyIds ??= getCompanyAndUsersId();

        return Employee::whereIn('created_by', $companyIds)
            ->whereIn('department_id', $departmentIds)
            ->pluck('user_id')
            ->filter()
            ->map(fn ($id) => (int) $id)
            ->unique()
            ->values()
            ->all();
    }

    public function scopeByEmployee(Builder $query, User $user, string $employeeColumn = 'employee_id', ?array $companyIds = null): Builder
    {
        $departmentIds = $this->managedDepartmentIds($user);
        if ($departmentIds === null) {
            return $query;
        }

        $employeeIds = $this->employeeUserIdsForDepartments($departmentIds, $companyIds);
        if (empty($employeeIds)) {
            return $query->whereRaw('1 = 0');
        }

        return $query->whereIn($employeeColumn, $employeeIds);
    }

    public function scopeByEmployeeRelation(Builder $query, User $user, string $relation = 'employee', ?array $companyIds = null): Builder
    {
        $departmentIds = $this->managedDepartmentIds($user);
        if ($departmentIds === null) {
            return $query;
        }

        return $query->whereHas($relation, function ($q) use ($departmentIds, $companyIds) {
            $companyIds ??= getCompanyAndUsersId();
            $q->whereIn('created_by', $companyIds)
                ->whereHas('employee', fn ($employeeQuery) => $employeeQuery->whereIn('department_id', $departmentIds));
        });
    }

    public function canAccessEmployee(User $user, int $employeeId, ?array $companyIds = null): bool
    {
        $departmentIds = $this->managedDepartmentIds($user);
        if ($departmentIds === null) {
            return true;
        }

        $companyIds ??= getCompanyAndUsersId();

        return Employee::where('user_id', $employeeId)
            ->whereIn('created_by', $companyIds)
            ->whereIn('department_id', $departmentIds)
            ->exists();
    }

    public function canManageDepartment(User $user, $departmentId, ?string $permission = null): bool
    {
        $departmentIds = $this->managedDepartmentIds($user);
        if ($departmentIds === null || ! in_array((int) $departmentId, $departmentIds, true)) {
            return false;
        }

        return $permission === null || $permission === '' || $user->can($permission);
    }

    public function managersForDepartment(
        int $departmentId,
        ?array $companyIds = null,
        ?string $permission = null,
        array $excludeIds = []
    ): Collection {
        $companyIds ??= getCompanyAndUsersId();

        return User::whereIn('created_by', $companyIds)
            ->where('status', 'active')
            ->with('roles')
            ->get()
            ->filter(function (User $user) use ($departmentId, $permission, $excludeIds) {
                if (in_array((int) $user->id, array_map('intval', $excludeIds), true)) {
                    return false;
                }

                return $this->canManageDepartment($user, $departmentId, $permission);
            })
            ->values();
    }

    public function hrApprovers(?array $companyIds = null, array $excludeIds = [], ?string $permission = null): Collection
    {
        $companyIds ??= getCompanyAndUsersId();
        $excluded = array_map('intval', $excludeIds);

        return User::whereIn('created_by', $companyIds)
            ->whereIn('type', ['hr', 'company'])
            ->where('status', 'active')
            ->with('roles')
            ->get()
            ->filter(function (User $user) use ($excluded, $permission) {
                if (in_array((int) $user->id, $excluded, true)) {
                    return false;
                }
                if (! $this->hasGlobalScope($user)) {
                    return false;
                }

                return $permission === null || $permission === '' || $user->can($permission);
            })
            ->values();
    }

    public function departmentIdForEmployee(int $employeeUserId): ?int
    {
        $departmentId = Employee::where('user_id', $employeeUserId)->value('department_id');

        return $departmentId === null ? null : (int) $departmentId;
    }
}
