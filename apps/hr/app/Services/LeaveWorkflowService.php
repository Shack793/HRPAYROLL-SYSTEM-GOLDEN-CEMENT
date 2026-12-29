<?php

namespace App\Services;

use App\Models\LeaveApplication;
use App\Models\LeaveApplicationApproval;
use App\Models\User;
use Illuminate\Support\Facades\DB;
use Illuminate\Validation\ValidationException;

class LeaveWorkflowService
{
    public function createApprovals(LeaveApplication $application, int|array $departmentApproverIds, array $hrApproverIds): void
    {
        $departmentIds = is_array($departmentApproverIds)
            ? array_values(array_unique(array_filter(array_map('intval', $departmentApproverIds))))
            : [(int) $departmentApproverIds];

        foreach ($departmentIds as $approverId) {
            $application->approvals()->firstOrCreate(
                [
                    'stage' => 'department',
                    'approver_id' => $approverId,
                ],
                [
                    'status' => 'pending',
                ]
            );
        }

        $hasDepartmentStage = $departmentIds !== [];

        foreach (array_values(array_unique(array_map('intval', $hrApproverIds))) as $approverId) {
            if ($approverId <= 0) {
                continue;
            }

            $application->approvals()->firstOrCreate(
                [
                    'stage' => 'hr',
                    'approver_id' => $approverId,
                ],
                [
                    'status' => $hasDepartmentStage ? 'waiting' : 'pending',
                ]
            );
        }
    }

    public function currentStage(LeaveApplication $application): ?string
    {
        $pending = $application->approvals()
            ->whereIn('status', ['pending', 'waiting'])
            ->get();

        if ($pending->contains('stage', 'department') && $pending->where('stage', 'department')->where('status', 'pending')->isNotEmpty()) {
            return 'department';
        }

        if ($pending->where('stage', 'hr')->where('status', 'pending')->isNotEmpty()) {
            return 'hr';
        }

        return null;
    }

    public function canDecide(LeaveApplication $application, User $actor): bool
    {
        $stage = $this->currentStage($application);
        if (! $stage) {
            return false;
        }

        return $this->findDecidableApproval($application, $actor, $stage) !== null;
    }

    public function decide(LeaveApplication $application, User $actor, string $decision, ?string $comments): string
    {
        return DB::transaction(function () use ($application, $actor, $decision, $comments) {
            $lockedApplication = LeaveApplication::whereKey($application->id)->lockForUpdate()->firstOrFail();

            $pending = $lockedApplication->approvals()
                ->whereIn('status', ['pending', 'waiting'])
                ->lockForUpdate()
                ->get();

            $stage = $pending->where('stage', 'department')->where('status', 'pending')->isNotEmpty()
                ? 'department'
                : ($pending->where('stage', 'hr')->where('status', 'pending')->isNotEmpty() ? 'hr' : null);

            if (! $stage) {
                throw ValidationException::withMessages(['status' => __('This leave request has no pending approval stage.')]);
            }

            $approval = $this->findDecidableApproval($lockedApplication, $actor, $stage, $pending);

            if (! $approval) {
                throw ValidationException::withMessages(['status' => __('You are not the assigned approver for the current leave stage.')]);
            }

            $approval->update([
                'status' => $decision,
                'comments' => $comments,
                'decided_at' => now(),
            ]);

            $lockedApplication->update([
                'manager_comments' => $comments,
                'approved_by' => $decision === 'rejected' || $stage === 'hr' ? $actor->id : null,
                'approved_at' => $decision === 'rejected' || $stage === 'hr' ? now() : null,
                'status' => $decision === 'rejected' ? 'rejected' : $lockedApplication->status,
            ]);

            if ($decision === 'rejected') {
                $lockedApplication->approvals()
                    ->whereIn('status', ['waiting', 'pending'])
                    ->update(['status' => 'skipped']);

                return 'rejected';
            }

            if ($stage === 'department') {
                $lockedApplication->approvals()
                    ->where('stage', 'department')
                    ->where('status', 'pending')
                    ->update(['status' => 'skipped']);

                $activated = $lockedApplication->approvals()
                    ->where('stage', 'hr')
                    ->where('status', 'waiting')
                    ->update(['status' => 'pending']);

                if ($activated > 0) {
                    return 'hr_pending';
                }

                $lockedApplication->update([
                    'status' => 'approved',
                    'approved_by' => $actor->id,
                    'approved_at' => now(),
                ]);

                return 'approved';
            }

            $lockedApplication->approvals()
                ->where('stage', 'hr')
                ->where('status', 'pending')
                ->update(['status' => 'skipped']);
            $lockedApplication->update([
                'status' => 'approved',
                'approved_by' => $actor->id,
                'approved_at' => now(),
            ]);

            return 'approved';
        });
    }

    private function findDecidableApproval(LeaveApplication $application, User $actor, string $stage, $pending = null): ?LeaveApplicationApproval
    {
        $rows = $pending
            ? $pending->where('stage', $stage)->where('status', 'pending')
            : $application->approvals()->where('stage', $stage)->where('status', 'pending')->get();

        if ((int) $actor->id === (int) $application->employee_id) {
            return null;
        }

        if ($stage === 'hr') {
            $access = app(StaffAccessService::class);
            if ($access->hasGlobalScope($actor)) {
                return $rows->firstWhere('approver_id', $actor->id) ?? $rows->first();
            }

            $assigned = $rows->firstWhere('approver_id', $actor->id);

            return $assigned && $actor->can('approve-leave-applications') ? $assigned : null;
        }

        $assigned = $rows->firstWhere('approver_id', $actor->id);
        if ($assigned) {
            return $assigned;
        }

        $departmentId = $application->employee?->employee?->department_id;
        $access = app(StaffAccessService::class);
        if ($departmentId && $access->canManageDepartment($actor, $departmentId, 'approve-leave-applications')) {
            return $rows->first();
        }

        return null;
    }
}
