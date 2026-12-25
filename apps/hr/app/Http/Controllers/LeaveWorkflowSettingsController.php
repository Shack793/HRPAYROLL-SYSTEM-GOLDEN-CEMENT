<?php

namespace App\Http\Controllers;

use App\Models\LeaveWorkflowSetting;
use App\Models\User;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\Auth;
use Inertia\Inertia;

class LeaveWorkflowSettingsController extends Controller
{
    public function index()
    {
        if (!$this->mayManageSettings()) {
            return redirect()->back()->with('error', __('Only HR or the company administrator may configure leave workflow settings.'));
        }

        $companyIds = getCompanyAndUsersId();
        $settings = LeaveWorkflowSetting::where('company_id', $this->companyId())->first();
        $approvers = User::whereIn('created_by', $companyIds)
            ->where('status', 'active')
            ->get(['id', 'name', 'email'])
            ->filter(fn (User $user) => $this->isHrApproverCandidate($user))
            ->values();

        return Inertia::render('hr/leave-workflow-settings/index', [
            'hrApprovers' => $approvers,
            'settings' => [
                'hr_approver_ids' => array_map('intval', $settings?->hr_approver_ids ?? []),
                'email_notifications_enabled' => $settings?->email_notifications_enabled ?? true,
                'sms_notifications_enabled' => $settings?->sms_notifications_enabled ?? false,
                'twilio_account_sid' => $settings?->twilio_account_sid ?? '',
                'twilio_from_number' => $settings?->twilio_from_number ?? '',
                'twilio_auth_token_configured' => (bool) $settings?->twilio_auth_token,
            ],
        ]);
    }

    public function update(Request $request)
    {
        if (!$this->mayManageSettings()) {
            return redirect()->back()->with('error', __('Only HR or the company administrator may configure leave workflow settings.'));
        }

        $submittedToken = $request->input('twilio_auth_token');
        $request->merge(['twilio_auth_token' => null]);

        $validated = $request->validate([
            'hr_approver_ids' => 'required|array|min:1',
            'hr_approver_ids.*' => 'required|integer|distinct',
            'email_notifications_enabled' => 'required|boolean',
            'sms_notifications_enabled' => 'required|boolean',
            'twilio_account_sid' => 'nullable|string|max:64',
            'twilio_from_number' => 'nullable|string|max:32',
        ]);

        if ($submittedToken !== null && $submittedToken !== ''
            && (!is_string($submittedToken) || strlen($submittedToken) > 255)) {
            return redirect()->back()->withErrors([
                'twilio_auth_token' => __('The Twilio auth token must be a string of at most 255 characters.'),
            ]);
        }

        $companyIds = getCompanyAndUsersId();
        $selectedApprovers = User::whereIn('id', $validated['hr_approver_ids'])
            ->whereIn('created_by', $companyIds)
            ->where('status', 'active')
            ->get()
            ->filter(fn (User $user) => $this->isHrApproverCandidate($user));

        if ($selectedApprovers->count() !== count(array_unique(array_map('intval', $validated['hr_approver_ids'])))) {
            return redirect()->back()->with('error', __('Every selected HR approver must be an active user in this company with leave-approval permission.'));
        }

        $companyId = $this->companyId();
        $settings = LeaveWorkflowSetting::firstOrNew(['company_id' => $companyId]);
        $token = $submittedToken;
        $hasToken = $token !== null && $token !== '' ? true : (bool) $settings->twilio_auth_token;
        $sid = $validated['twilio_account_sid'] ?? null;
        $from = $validated['twilio_from_number'] ?? null;

        if ($validated['sms_notifications_enabled'] && (!$sid || !$hasToken || !$from)) {
            return redirect()->back()->withErrors([
                'twilio_auth_token' => __('Enter the Twilio Account SID, auth token, and sender number before enabling SMS.'),
            ]);
        }

        $settings->fill([
            'hr_approver_ids' => $selectedApprovers->pluck('id')->map(fn ($id) => (int) $id)->values()->all(),
            'email_notifications_enabled' => $validated['email_notifications_enabled'],
            'sms_notifications_enabled' => $validated['sms_notifications_enabled'],
            'twilio_account_sid' => $validated['twilio_account_sid'] ?? null,
            'twilio_from_number' => $validated['twilio_from_number'] ?? null,
        ]);

        if ($token !== null && $token !== '') {
            $settings->twilio_auth_token = $token;
        }

        $settings->save();

        return redirect()->back()->with('success', __('Leave workflow settings saved successfully.'));
    }

    private function companyId(): int
    {
        return (int) (getCompanyId(Auth::id()) ?? creatorId());
    }

    private function mayManageSettings(): bool
    {
        $user = Auth::user();

        return $user->can('manage-leave-policies')
            && ($user->hasRole('company') || $user->hasRole('hr') || ($user->type === 'company' && !$user->roles()->exists()));
    }

    private function isHrApproverCandidate(User $user): bool
    {
        return $user->can('approve-leave-applications')
            && ($user->hasRole('hr')
                || $user->hasRole('company')
                || ($user->type === 'company' && !$user->roles()->exists()));
    }
}
