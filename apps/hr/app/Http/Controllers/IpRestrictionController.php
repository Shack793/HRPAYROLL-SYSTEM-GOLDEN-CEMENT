<?php

namespace App\Http\Controllers;

use App\Models\IpRestriction;
use App\Services\IpNetworkMatcher;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\Auth;
use Illuminate\Validation\Rule;

class IpRestrictionController extends Controller
{
    public function updateMode(Request $request)
    {
        if (! Auth::user()->can('manage-ip-restriction-settings')) {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }

        $validated = $request->validate([
            'ipRestrictionEnabled' => ['required', 'boolean'],
        ]);

        updateSetting('ipRestrictionEnabled', $validated['ipRestrictionEnabled'] ? 1 : 0);

        return redirect()->back()->with('success', __('Attendance network restriction updated successfully.'));
    }

    public function updateBreakMode(Request $request)
    {
        if (! Auth::user()->can('manage-ip-restriction-settings')) {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }

        $validated = $request->validate([
            'breakAnyNetworkEnabled' => ['required', 'boolean'],
        ]);

        updateSetting('breakAnyNetworkEnabled', $validated['breakAnyNetworkEnabled'] ? 1 : 0);

        return redirect()->back()->with('success', __('Break network restriction updated successfully.'));
    }

    public function updateBreakAllowance(Request $request)
    {
        if (! Auth::user()->can('manage-ip-restriction-settings')) {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }

        $validated = $request->validate([
            'paidBreakAllowanceHours' => ['required', 'numeric', 'min:0', 'max:24'],
        ]);

        updateSetting('paidBreakAllowanceHours', round((float) $validated['paidBreakAllowanceHours'], 2));

        return redirect()->back()->with('success', __('Paid break allowance updated successfully.'));
    }

    public function updateBreakVariance(Request $request)
    {
        if (! Auth::user()->can('manage-ip-restriction-settings')) {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }

        $validated = $request->validate([
            'paidBreakVarianceMinutes' => ['required', 'integer', 'min:0', 'max:1440'],
        ]);

        updateSetting('paidBreakVarianceMinutes', $validated['paidBreakVarianceMinutes']);

        return redirect()->back()->with('success', __('Break deduction variance updated successfully.'));
    }

    public function store(Request $request)
    {
        if (Auth::user()->can('create-ip-restriction')) {

            $request->validate([
                'ip_address' => [
                    'required',
                    'string',
                    'max:50',
                    Rule::unique('ip_restrictions', 'ip_address'),
                    fn ($attribute, $value, $fail) => IpNetworkMatcher::isValid($value) ?: $fail(__('Enter a valid IP address or CIDR network.')),
                ],
            ]);

            IpRestriction::create([
                'ip_address' => $request->ip_address,
                'created_by' => Auth::id(),
            ]);

            return redirect()->back()->with('success', __('IP Address Added Successfully.'));
        } else {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }
    }

    public function update(Request $request, IpRestriction $ipRestriction)
    {
        if (Auth::user()->can('edit-ip-restriction')) {
            $request->validate([
                'ip_address' => [
                    'required',
                    'string',
                    'max:50',
                    Rule::unique('ip_restrictions', 'ip_address')->ignore($ipRestriction->id),
                    fn ($attribute, $value, $fail) => IpNetworkMatcher::isValid($value) ?: $fail(__('Enter a valid IP address or CIDR network.')),
                ],
            ]);

            $ipRestriction->update([
                'ip_address' => $request->ip_address,
            ]);

            return redirect()->back()->with('success', __('IP Address Update Successfully.'));
        } else {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }
    }

    public function destroy(IpRestriction $ipRestriction)
    {
        if (Auth::user()->can('delete-ip-restriction')) {
            $ipRestriction->delete();

            return redirect()->back()->with('success', __('IP Address Delete Successfully.'));
        } else {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }
    }
}
