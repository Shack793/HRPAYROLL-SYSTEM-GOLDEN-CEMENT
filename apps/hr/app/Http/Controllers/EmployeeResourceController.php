<?php

namespace App\Http\Controllers;

use App\Models\Department;
use App\Models\EmployeeResource;
use App\Models\Role;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\Auth;
use Illuminate\Support\Facades\Storage;
use Illuminate\Validation\Rule;
use Illuminate\Validation\ValidationException;
use Inertia\Inertia;

class EmployeeResourceController extends Controller
{
    private const MAX_FILE_SIZE_KB = 10240;

    private const ALLOWED_MIMES = [
        'pdf', 'doc', 'docx', 'odt', 'rtf', 'txt',
        'jpg', 'jpeg', 'png', 'webp',
    ];

    public function index()
    {
        $user = Auth::user();
        $isAdmin = $user->can('manage-hr-documents');
        abort_unless($isAdmin || $user->hasRole('employee'), 403);
        $resources = EmployeeResource::query()
            ->whereIn('created_by', getCompanyAndUsersId())
            ->when(! $isAdmin, fn ($query) => $query->where('status', 'published'))
            ->orderByDesc('created_at')
            ->get()
            ->filter(fn (EmployeeResource $resource) => $isAdmin || $this->canViewResource($resource, $user))
            ->values()
            ->map(fn (EmployeeResource $resource) => [
                'id' => $resource->id,
                'title' => $resource->title,
                'description' => $resource->description,
                'file_name' => $resource->file_name,
                'mime_type' => $resource->mime_type,
                'file_size' => $resource->file_size,
                'status' => $resource->status,
                'created_at' => $resource->created_at,
            ]);

        $roles = Role::query()
            ->where('guard_name', 'web')
            ->where(fn ($query) => $query->whereIn('created_by', getCompanyAndUsersId())->orWhereNull('created_by'))
            ->orderBy('name')
            ->get(['name', 'label'])
            ->unique('name')
            ->values()
            ->map(fn (Role $role) => ['name' => $role->name, 'label' => $role->label ?: $role->name]);

        $departments = Department::query()
            ->whereIn('created_by', getCompanyAndUsersId())
            ->orderBy('name')
            ->get(['id', 'name'])
            ->map(fn (Department $department) => ['id' => $department->id, 'name' => $department->name]);

        return Inertia::render('hr/resources/index', [
            'resources' => $resources,
            'roles' => $isAdmin ? $roles : [],
            'departments' => $isAdmin ? $departments : [],
            'canManage' => $isAdmin,
            'maxFileSizeMb' => self::MAX_FILE_SIZE_KB / 1024,
        ]);
    }

    public function store(Request $request)
    {
        abort_unless(Auth::user()->can('manage-hr-documents'), 403);

        $roles = Role::query()
            ->where('guard_name', 'web')
            ->where(fn ($query) => $query->whereIn('created_by', getCompanyAndUsersId())->orWhereNull('created_by'))
            ->pluck('name')
            ->unique()
            ->all();

        $departments = Department::query()
            ->whereIn('created_by', getCompanyAndUsersId())
            ->pluck('id')
            ->map(fn ($id) => (string) $id)
            ->all();

        $validated = $request->validate([
            'title' => ['required', 'string', 'max:255'],
            'description' => ['nullable', 'string', 'max:5000'],
            'file' => ['required', 'file', 'max:'.self::MAX_FILE_SIZE_KB, 'mimes:'.implode(',', self::ALLOWED_MIMES)],
            'role_names' => ['nullable', 'array'],
            'role_names.*' => ['required', 'string', 'distinct', Rule::in($roles)],
            'department_ids' => ['nullable', 'array'],
            'department_ids.*' => ['required', 'distinct', Rule::in($departments)],
            'status' => ['required', Rule::in(['draft', 'published'])],
        ]);

        if (empty($validated['role_names']) && empty($validated['department_ids'])) {
            throw ValidationException::withMessages([
                'role_names' => __('Select at least one role or department.'),
            ]);
        }

        $file = $validated['file'];
        $path = $file->store('employee-resources', 'local');
        if ($path === false) {
            throw new \RuntimeException('Unable to store the employee resource.');
        }

        EmployeeResource::create([
            'title' => $validated['title'],
            'description' => $validated['description'] ?? null,
            'file_name' => $file->getClientOriginalName(),
            'file_path' => $path,
            'mime_type' => $file->getMimeType() ?: 'application/octet-stream',
            'file_size' => $file->getSize(),
            'role_names' => $validated['role_names'] ?? [],
            'department_ids' => array_map('intval', $validated['department_ids'] ?? []),
            'status' => $validated['status'],
            'created_by' => creatorId(),
        ]);

        return redirect()->back()->with('success', __('Resource uploaded successfully.'));
    }

    public function preview(EmployeeResource $employeeResource)
    {
        $this->authorizeAccess($employeeResource);

        $mime = $employeeResource->mime_type;
        abort_unless(str_starts_with($mime, 'image/') || $mime === 'application/pdf', 415);

        return Storage::disk('local')->response(
            $employeeResource->file_path,
            $employeeResource->file_name,
            ['Content-Type' => $mime, 'X-Content-Type-Options' => 'nosniff'],
            'inline'
        );
    }

    public function download(EmployeeResource $employeeResource)
    {
        $this->authorizeAccess($employeeResource);

        return Storage::disk('local')->download($employeeResource->file_path, $employeeResource->file_name);
    }

    private function authorizeAccess(EmployeeResource $resource): void
    {
        abort_unless(in_array($resource->created_by, getCompanyAndUsersId(), true), 404);

        if (Auth::user()->can('manage-hr-documents')) {
            return;
        }

        abort_unless($resource->status === 'published', 404);
        abort_unless($this->canViewResource($resource, Auth::user()), 403);
    }

    private function canViewResource(EmployeeResource $resource, $user): bool
    {
        if (array_intersect($user->getRoleNames()->all(), $resource->role_names ?? []) !== []) {
            return true;
        }

        $departmentId = $user->employee?->department_id;

        return $departmentId !== null
            && in_array((int) $departmentId, array_map('intval', $resource->department_ids ?? []), true);
    }
}
