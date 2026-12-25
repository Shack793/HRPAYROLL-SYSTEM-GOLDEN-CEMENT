<?php

namespace App\Services;

use App\Models\LeaveApplication;
use App\Models\User;
use Illuminate\Validation\ValidationException;

class LeaveWorkflowService
{
    public function createApprovals(LeaveApplication $application, int $departmentApproverId, array $hrApproverIds): void
    {
        $application->approvals()->create([
            'stage' => 'department',
            'approver_id' => $departmentApproverId,
            'status' => 'pending',
        ]);

        foreach ($hrApproverIds as $approverId) {
            $application->approvals()->create([
                'stage' => 'hr',
                'approver_id' => $approverId,
                'status' => 'waiting',
            ]);
        }
    }

    public function currentStage(LeaveApplication $application): ?string
    {
        return $application->approvals()
            ->where('status', 'pending')
            ->orderByRaw("CASE stage WHEN 'department' THEN 0 ELSE 1 END")
            ->value('stage');
    }

    public function decide(LeaveApplication $application, User $actor, string $decision, ?string $comments): string
    {
        $currentStage = $this->currentStage($application);
        if (!$currentStage) {
            throw ValidationException::withMessages(['status' => __('This leave request has no pending approval stage.')]);
        }

        $approval = $application->approvals()
            ->where('stage', $currentStage)
            ->where('approver_id', $actor->id)
            ->where('status', 'pending')
            ->lockForUpdate()
            ->first();

        if (!$approval) {
            throw ValidationException::withMessages(['status' => __('You are not the assigned approver for the current leave stage.')]);
        }

        $approval->update([
            'status' => $decision,
            'comments' => $comments,
            'decided_at' => now(),
        ]);

        $application->update([
            'manager_comments' => $comments,
            'approved_by' => $decision === 'rejected' || $currentStage === 'hr' ? $actor->id : null,
            'approved_at' => $decision === 'rejected' || $currentStage === 'hr' ? now() : null,
            'status' => $decision === 'rejected' ? 'rejected' : $application->status,
        ]);

        if ($decision === 'rejected') {
            $application->approvals()
                ->whereIn('status', ['waiting', 'pending'])
                ->update(['status' => 'skipped']);

            return 'rejected';
        }

        if ($currentStage === 'department') {
            $application->approvals()
                ->where('stage', 'hr')
                ->where('status', 'waiting')
                ->update(['status' => 'pending']);

            return 'hr_pending';
        }

        $application->approvals()
            ->where('stage', 'hr')
            ->where('status', 'pending')
            ->update(['status' => 'skipped']);
        $application->update([
            'status' => 'approved',
            'approved_by' => $actor->id,
            'approved_at' => now(),
        ]);

        return 'approved';
    }
}
