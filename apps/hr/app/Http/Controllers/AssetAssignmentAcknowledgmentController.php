<?php

namespace App\Http\Controllers;

use App\Models\AssetAssignment;
use App\Services\AssetPolicy;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\Auth;
use Illuminate\Support\Facades\DB;
use Illuminate\Validation\ValidationException;

class AssetAssignmentAcknowledgmentController extends Controller
{
    public function acknowledge(Request $request, AssetAssignment $assetAssignment)
    {
        if ((int) $assetAssignment->employee_id !== (int) Auth::id() || $assetAssignment->checkin_date) {
            abort(404);
        }

        if ($assetAssignment->is_acknowledged) {
            return redirect()->back()->with('success', __('This asset has already been acknowledged.'));
        }

        $validated = $request->validate([
            'accepted_policy' => ['accepted'],
            'checklist_acknowledgments' => ['required', 'array'],
            'checklist_acknowledgments.*' => ['required', 'integer', 'min:0'],
        ]);

        $assetAssignment->loadMissing('asset.assetType');
        $policy = AssetPolicy::forAssignment($assetAssignment);
        $expectedIndexes = $policy['checklist'] === [] ? [] : range(0, count($policy['checklist']) - 1);
        $acknowledgedIndexes = array_values(array_unique(array_map(
            'intval',
            $validated['checklist_acknowledgments']
        )));
        sort($acknowledgedIndexes);

        if ($acknowledgedIndexes !== $expectedIndexes) {
            throw ValidationException::withMessages([
                'checklist_acknowledgments' => __('Confirm every checklist item before accepting this asset.'),
            ]);
        }

        DB::transaction(function () use ($assetAssignment, $policy) {
            $assignment = AssetAssignment::whereKey($assetAssignment->id)->lockForUpdate()->firstOrFail();

            if ((int) $assignment->employee_id !== (int) Auth::id() || $assignment->checkin_date) {
                abort(404);
            }

            if ($assignment->is_acknowledged) {
                return;
            }

            $assignment->update([
                'policy_snapshot' => $policy['policy'],
                'checklist_snapshot' => $policy['checklist'],
                'checklist_acknowledgments' => array_map(
                    fn ($item) => ['item' => $item, 'acknowledged' => true],
                    $policy['checklist']
                ),
                'is_acknowledged' => true,
                'acknowledged_at' => now(),
                'received_by' => Auth::id(),
            ]);
        });

        return redirect()->back()->with('success', __('Asset receipt and policy acknowledged.'));
    }
}
