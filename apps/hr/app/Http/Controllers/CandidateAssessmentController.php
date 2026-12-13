<?php

namespace App\Http\Controllers;

use App\Models\CandidateAssessment;
use App\Models\Candidate;
use App\Models\HrType;
use App\Models\User;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\Auth;
use Illuminate\Support\Facades\Validator;
use Inertia\Inertia;

class CandidateAssessmentController extends Controller
{
    public function index(Request $request)
    {
        if (Auth::user()->can('manage-candidate-assessments')) {
            $query = CandidateAssessment::with(['candidate', 'conductor'])->where(function ($q) {
                if (Auth::user()->can('manage-any-candidate-assessments')) {
                    $q->whereIn('created_by',  getCompanyAndUsersId());
                } elseif (Auth::user()->can('manage-own-candidate-assessments')) {
                    $q->where('created_by', Auth::id())->orWhere('conducted_by', Auth::id());
                } else {
                    $q->whereRaw('1 = 0');
                }
            });

            if ($request->has('search') && !empty($request->search)) {
                $query->where(function ($q) use ($request) {
                    $q->where('assessment_name', 'like', '%' . $request->search . '%')
                        ->orWhereHas('candidate', function ($cq) use ($request) {
                            $cq->where('first_name', 'like', '%' . $request->search . '%')
                                ->orWhere('last_name', 'like', '%' . $request->search . '%');
                        });
                });
            }

            if ($request->has('candidate_id') && !empty($request->candidate_id) && $request->candidate_id !== 'all') {
                $query->where('candidate_id', $request->candidate_id);
            }

            $statusCounts = [
                'all'     => (clone $query)->count(),
                'Pass'    => (clone $query)->where('pass_fail_status', 'Pass')->count(),
                'Fail'    => (clone $query)->where('pass_fail_status', 'Fail')->count(),
                'Pending' => (clone $query)->where('pass_fail_status', 'Pending')->count(),
            ];

            if ($request->has('status') && !empty($request->status) && $request->status !== 'all') {
                $query->where('pass_fail_status', $request->status);
            }

            // Handle sorting
            $sortField = $request->get('sort_field');
            $sortDirection = $request->get('sort_direction', 'desc');

            // Validate sort field
            $allowedSortFields = ['assessment_name', 'assessment_date'];
            if ($sortField && in_array($sortField, $allowedSortFields)) {
                $query->orderBy($sortField, $sortDirection);
            } else {
                $query->orderBy('id', 'desc');
            }
            $assessments = $query->paginate($request->per_page ?? 10);

            $assessments->getCollection()->transform(function($assignment) {
                if ($assignment->conductor) {
                    $rawAvatar = $assignment->conductor->getRawOriginal('avatar');
                    $assignment->conductor->avatar = check_file($rawAvatar)
                        ? get_file($rawAvatar)
                        : get_file('avatars/avatar.png');
                }
                return $assignment;
            });

            $candidates = Candidate::whereIn('created_by', getCompanyAndUsersId())->where('is_employee',0)->get();

            $employees = User::with('employee')
                ->whereIn('type', ['manager', 'hr', 'employee'])
                ->whereIn('created_by', getCompanyAndUsersId())
                ->where('status', 'active')
                ->select('id', 'name')
                ->get()
                ->map(function ($user) {
                    return [
                        'id' => $user->id,
                        'name' => $user->name,
                        'employee_id' => $user->employee->employee_id ?? ''
                    ];
                });

            $assessmentTypes = HrType::active()
                ->category('assessment')
                ->whereIn('created_by', getCompanyAndUsersId())
                ->orderBy('name')
                ->get(['id', 'name']);

            return Inertia::render('hr/recruitment/candidate-assessments/index', [
                'assessments'  => $assessments,
                'candidates'   => $candidates,
                'employees'    => $employees,
                'assessmentTypes' => $assessmentTypes,
                'statusCounts' => $statusCounts,
                'filters'      => $request->all(['search', 'status', 'candidate_id', 'sort_field', 'sort_direction', 'per_page']),
            ]);
        } else {
            return redirect()->back()->with('error', __('Permission Denied.'));
        }
    }

    public function store(Request $request)
    {
        $validator = Validator::make($request->all(), [
            'candidate_id' => 'required|exists:candidates,id',
            'assessment_type_id' => 'nullable|exists:hr_types,id',
            'assessment_name' => 'nullable|string|max:255',
            'score' => 'nullable|integer|min:0',
            'max_score' => 'nullable|integer|min:1',
            'pass_fail_status' => 'required|in:Pass,Fail,Pending',
            'comments' => 'nullable|string',
            'conducted_by' => 'required|exists:users,id',
            'assessment_date' => 'required|date',
        ]);

        if ($validator->fails()) {
            return redirect()->back()->withErrors($validator)->withInput();
        }

        $assessmentType = null;
        if ($request->assessment_type_id) {
            $assessmentType = HrType::where('id', $request->assessment_type_id)
                ->category('assessment')
                ->whereIn('created_by', getCompanyAndUsersId())
                ->first();
            if (!$assessmentType) {
                return redirect()->back()->withErrors(['assessment_type_id' => __('Invalid assessment type selected')])->withInput();
            }
        }

        $assessmentName = $assessmentType?->name ?? $request->assessment_name;
        if (!$assessmentName) {
            return redirect()->back()->withErrors(['assessment_type_id' => __('Assessment type is required')])->withInput();
        }

        CandidateAssessment::create([
            'candidate_id' => $request->candidate_id,
            'assessment_type_id' => $assessmentType?->id,
            'assessment_name' => $assessmentName,
            'score' => $request->score,
            'max_score' => $request->max_score,
            'pass_fail_status' => $request->pass_fail_status,
            'comments' => $request->comments,
            'conducted_by' => $request->conducted_by,
            'assessment_date' => $request->assessment_date,
            'created_by' => creatorId(),
        ]);

        return redirect()->back()->with('success', __('Assessment created successfully'));
    }

    public function update(Request $request, CandidateAssessment $candidateAssessment)
    {
        if (!in_array($candidateAssessment->created_by, getCompanyAndUsersId())) {
            return redirect()->back()->with('error', __('You do not have permission to update this assessment'));
        }

        $validator = Validator::make($request->all(), [
            'candidate_id' => 'required|exists:candidates,id',
            'assessment_type_id' => 'nullable|exists:hr_types,id',
            'assessment_name' => 'nullable|string|max:255',
            'score' => 'nullable|integer|min:0',
            'max_score' => 'nullable|integer|min:1',
            'pass_fail_status' => 'required|in:Pass,Fail,Pending',
            'comments' => 'nullable|string',
            'conducted_by' => 'required|exists:users,id',
            'assessment_date' => 'required|date',
        ]);

        if ($validator->fails()) {
            return redirect()->back()->withErrors($validator)->withInput();
        }

        $assessmentType = null;
        if ($request->assessment_type_id) {
            $assessmentType = HrType::where('id', $request->assessment_type_id)
                ->category('assessment')
                ->whereIn('created_by', getCompanyAndUsersId())
                ->first();
            if (!$assessmentType) {
                return redirect()->back()->withErrors(['assessment_type_id' => __('Invalid assessment type selected')])->withInput();
            }
        }

        $assessmentName = $assessmentType?->name ?? $request->assessment_name;
        if (!$assessmentName) {
            return redirect()->back()->withErrors(['assessment_type_id' => __('Assessment type is required')])->withInput();
        }

        $candidateAssessment->update([
            'candidate_id' => $request->candidate_id,
            'assessment_type_id' => $assessmentType?->id,
            'assessment_name' => $assessmentName,
            'score' => $request->score,
            'max_score' => $request->max_score,
            'pass_fail_status' => $request->pass_fail_status,
            'comments' => $request->comments,
            'conducted_by' => $request->conducted_by,
            'assessment_date' => $request->assessment_date,
        ]);

        return redirect()->back()->with('success', __('Assessment updated successfully'));
    }

    public function destroy(CandidateAssessment $candidateAssessment)
    {
        if (!in_array($candidateAssessment->created_by, getCompanyAndUsersId())) {
            return redirect()->back()->with('error', __('You do not have permission to delete this assessment'));
        }

        $candidateAssessment->delete();
        return redirect()->back()->with('success', __('Assessment deleted successfully'));
    }
}
