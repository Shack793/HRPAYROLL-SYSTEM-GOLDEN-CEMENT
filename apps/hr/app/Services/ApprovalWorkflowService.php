<?php

namespace App\Services;

use App\Models\ApprovalStep;
use App\Models\User;
use Illuminate\Database\Eloquent\Model;
use Illuminate\Support\Facades\DB;
use Illuminate\Validation\ValidationException;

class ApprovalWorkflowService
{
    public function __construct(private StaffAccessService $access)
    {
    }

    public function pendingSteps(Model $approvable, string $action = 'approval')
    {
        return $approvable->approvalSteps()
            ->where('action', $action)
            ->whereIn('status', ['pending', 'waiting']);
    }

    /**
     * Create one manager step per department manager and one HR step per HR approver.
     * Managers are skipped for any department managed by the requester (the requester cannot approve their own request).
     */
    public function createSteps(
        Model $approvable,
        string $action,
        array $departmentIds,
        User $requester,
        ?string $managerPermission = null,
        ?string $hrPermission = null,
        ?string $note = null,
        array $additionalExcludedUserIds = []
    ): array {
        $companyIds = getCompanyAndUsersId();
        $departmentIds = array_values(array_unique(array_filter(array_map('intval', $departmentIds))));
        $requesterDepartmentIds = $this->access->managedDepartmentIds($requester) ?? [];
        $excludedApprovers = array_values(array_unique(array_merge(
            [(int) $requester->id],
            array_map('intval', $additionalExcludedUserIds)
        )));

        $departmentSteps = false;
        foreach ($departmentIds as $departmentId) {
            if (in_array($departmentId, $requesterDepartmentIds, true)) {
                continue;
            }

            $managers = $this->access->managersForDepartment(
                $departmentId,
                $companyIds,
                $managerPermission,
                $excludedApprovers
            );

            foreach ($managers as $manager) {
                $approvable->approvalSteps()->create([
                    'company_id'     => (int) (getCompanyId($requester->id) ?? $requester->id),
                    'department_id'  => $departmentId,
                    'action'         => $action,
                    'stage'          => 'department',
                    'approver_id'    => $manager->id,
                    'status'         => 'pending',
                    'requested_by'   => $requester->id,
                    'request_note'   => $note,
                ]);
                $departmentSteps = true;
            }
        }

        $hrApprovers = $this->access->hrApprovers($companyIds, $excludedApprovers, $hrPermission);
        foreach ($hrApprovers as $approver) {
            $approvable->approvalSteps()->create([
                'company_id'    => (int) (getCompanyId($requester->id) ?? $requester->id),
                'action'        => $action,
                'stage'         => 'hr',
                'approver_id'   => $approver->id,
                'status'        => $departmentSteps ? 'waiting' : 'pending',
                'requested_by'  => $requester->id,
                'request_note'  => $note,
            ]);
        }

        return [
            'department_steps' => $departmentSteps,
            'hr_steps'         => $hrApprovers->isNotEmpty(),
        ];
    }

    public function hasPending(Model $approvable, string $action = 'approval'): bool
    {
        return $this->pendingSteps($approvable, $action)->exists();
    }

    public function currentStage(Model $approvable, string $action = 'approval'): ?string
    {
        $pending = $this->pendingSteps($approvable, $action)->get();

        if ($pending->contains('stage', 'department')) {
            return 'department';
        }

        if ($pending->contains('stage', 'hr')) {
            return 'hr';
        }

        return null;
    }

    public function canDecide(
        Model $approvable,
        User $actor,
        string $action = 'approval',
        ?string $managerPermission = null,
        ?string $hrPermission = null
    ): bool {
        $stage = $this->currentStage($approvable, $action);
        if (! $stage) {
            return false;
        }

        $steps = $this->pendingSteps($approvable, $action)
            ->where('stage', $stage)
            ->get();

        return $steps->contains(fn (ApprovalStep $step) => $this->actorCanDecideStep($step, $actor, $stage, $managerPermission, $hrPermission));
    }

    public function decide(
        Model $approvable,
        User $actor,
        string $decision,
        ?string $comments = null,
        string $action = 'approval',
        ?string $managerPermission = null,
        ?string $hrPermission = null
    ): string {
        return DB::transaction(function () use ($approvable, $actor, $decision, $comments, $action, $managerPermission, $hrPermission) {
            $pending = $approvable->approvalSteps()
                ->where('action', $action)
                ->whereIn('status', ['pending', 'waiting'])
                ->lockForUpdate()
                ->get();

            $stage = $pending->contains('stage', 'department')
                ? 'department'
                : ($pending->contains('stage', 'hr') ? 'hr' : null);

            if (! $stage) {
                throw ValidationException::withMessages(['status' => __('This request has no pending approval stage.')]);
            }

            $stageSteps = $pending->where('stage', $stage)->values();
            $step = $stageSteps->first(fn (ApprovalStep $candidate) => (int) $candidate->approver_id === (int) $actor->id
                && $this->actorCanDecideStep($candidate, $actor, $stage, $managerPermission, $hrPermission));

            if (! $step) {
                $step = $stageSteps->first(fn (ApprovalStep $candidate) => $this->actorCanDecideStep($candidate, $actor, $stage, $managerPermission, $hrPermission));
            }

            if (! $step) {
                throw ValidationException::withMessages(['status' => __('You are not the assigned approver for the current stage.')]);
            }

            $step->update([
                'status'      => $decision,
                'comments'    => $comments,
                'decided_at'  => now(),
            ]);

            if ($decision === 'rejected') {
                $approvable->approvalSteps()
                    ->where('action', $action)
                    ->whereIn('status', ['pending', 'waiting'])
                    ->update(['status' => 'skipped']);

                return 'rejected';
            }

            if ($stage === 'department') {
                $approvable->approvalSteps()
                    ->where('action', $action)
                    ->where('stage', 'department')
                    ->where('department_id', $step->department_id)
                    ->whereIn('status', ['pending', 'waiting'])
                    ->update(['status' => 'skipped']);

                $remainingDepartment = $approvable->approvalSteps()
                    ->where('action', $action)
                    ->where('stage', 'department')
                    ->where('status', 'pending')
                    ->exists();

                if ($remainingDepartment) {
                    return 'department_pending';
                }

                $activated = $approvable->approvalSteps()
                    ->where('action', $action)
                    ->where('stage', 'hr')
                    ->where('status', 'waiting')
                    ->update(['status' => 'pending']);

                return $activated > 0 ? 'hr_pending' : 'approved';
            }

            $approvable->approvalSteps()
                ->where('action', $action)
                ->where('stage', 'hr')
                ->whereIn('status', ['pending', 'waiting'])
                ->update(['status' => 'skipped']);

            return 'approved';
        });
    }

    private function actorCanDecideStep(
        ApprovalStep $step,
        User $actor,
        string $stage,
        ?string $managerPermission,
        ?string $hrPermission
    ): bool {
        if ($step->requested_by !== null && (int) $step->requested_by === (int) $actor->id) {
            return false;
        }

        if ($stage === 'hr') {
            if (! $this->access->hasGlobalScope($actor)) {
                return false;
            }

            return $hrPermission === null || $hrPermission === '' || $actor->can($hrPermission);
        }

        if ((int) $step->approver_id === (int) $actor->id) {
            return $managerPermission === null || $managerPermission === '' || $actor->can($managerPermission);
        }

        return $this->access->canManageDepartment($actor, $step->department_id, $managerPermission);
    }

    public function stepPayload(Model $approvable, string $action = 'approval'): array
    {
        return $approvable->approvalSteps()
            ->where('action', $action)
            ->with(['approver:id,name', 'department:id,name', 'requester:id,name'])
            ->orderByRaw("CASE stage WHEN 'department' THEN 0 ELSE 1 END")
            ->orderBy('id')
            ->get()
            ->map(fn (ApprovalStep $step) => [
                'id'            => $step->id,
                'stage'         => $step->stage,
                'department_id' => $step->department_id,
                'department'    => $step->department?->name,
                'approver'      => $step->approver?->name,
                'requested_by'  => $step->requester?->name,
                'status'        => $step->status,
                'request_note'  => $step->request_note,
                'comments'      => $step->comments,
                'decided_at'    => $step->decided_at?->toIso8601String(),
            ])
            ->all();
    }
}
