<?php

namespace App\Http\Controllers;

use App\Models\AttendanceFaceVerification;
use App\Models\EmployeeFaceDescriptor;
use App\Services\WorkAreaNetwork;
use Illuminate\Http\JsonResponse;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\Auth;
use Illuminate\Support\Facades\Log;
use Illuminate\Support\Facades\Storage;
use Illuminate\Support\Str;

class AttendanceFaceController extends Controller
{
    private const DESCRIPTOR_LENGTH = 128;

    private const MATCH_THRESHOLD = 0.5;

    private const MAX_IMAGE_BYTES = 4 * 1024 * 1024;

    public function status(Request $request): JsonResponse
    {
        $enrollment = EmployeeFaceDescriptor::where('user_id', Auth::id())->first();

        return response()->json([
            'enrolled' => (bool) $enrollment,
            'sampleCount' => $enrollment?->sample_count ?? 0,
            'imageUrl' => $enrollment?->image_path ? getImagePath($enrollment->image_path) : null,
            'networkEnabled' => WorkAreaNetwork::isEnabled(),
            'networkMode' => WorkAreaNetwork::mode(),
            'networkAllowed' => WorkAreaNetwork::allowedFrom($request->ip(), Auth::user()),
            'networkExempt' => WorkAreaNetwork::isExempt(Auth::user()),
            'ip' => $request->ip(),
        ]);
    }

    public function enroll(Request $request): JsonResponse
    {
        if ($response = $this->requireWorkAreaNetwork($request)) {
            return $response;
        }

        if ($response = $this->ensureEmployee()) {
            return $response;
        }

        $validated = $request->validate([
            'descriptor' => ['required', 'array', 'size:'.self::DESCRIPTOR_LENGTH],
            'descriptor.*' => ['numeric'],
            'image' => ['required', 'string'],
        ]);

        $imagePath = $this->storeFaceImage($validated['image'], 'face/enrollments');
        if (! $imagePath) {
            return response()->json(['message' => __('Could not read the captured face image. Please try again.')], 422);
        }

        $descriptor = array_map('floatval', $validated['descriptor']);
        $existing = EmployeeFaceDescriptor::where('user_id', Auth::id())->first();

        if ($existing && is_array($existing->descriptor) && count($existing->descriptor) === self::DESCRIPTOR_LENGTH) {
            $previousCount = max(1, (int) $existing->sample_count);
            $merged = [];
            foreach ($descriptor as $index => $value) {
                $merged[$index] = (($existing->descriptor[$index] * $previousCount) + $value) / ($previousCount + 1);
            }
            $descriptor = $merged;
            $sampleCount = $previousCount + 1;
        } else {
            $sampleCount = 1;
        }

        EmployeeFaceDescriptor::updateOrCreate(
            ['user_id' => Auth::id()],
            [
                'descriptor' => $descriptor,
                'image_path' => $imagePath,
                'sample_count' => $sampleCount,
                'created_by' => creatorId(),
            ]
        );

        if ($existing?->image_path && $existing->image_path !== $imagePath) {
            $this->deleteFaceImage($existing->image_path);
        }

        return response()->json([
            'success' => true,
            'message' => __('Face profile saved successfully.'),
            'sampleCount' => $sampleCount,
            'imageUrl' => getImagePath($imagePath),
        ]);
    }

    public function verify(Request $request): JsonResponse
    {
        if ($response = $this->requireWorkAreaNetwork($request)) {
            return $response;
        }

        if ($response = $this->ensureEmployee()) {
            return $response;
        }

        $validated = $request->validate([
            'descriptor' => ['required', 'array', 'size:'.self::DESCRIPTOR_LENGTH],
            'descriptor.*' => ['numeric'],
            'image' => ['required', 'string'],
            'action' => ['required', 'in:clock-in,clock-out'],
        ]);

        $enrollment = EmployeeFaceDescriptor::where('user_id', Auth::id())->first();
        if (! $enrollment || ! is_array($enrollment->descriptor)) {
            return response()->json(['message' => __('Register your face before using face verification.')], 409);
        }

        $imagePath = $this->storeFaceImage($validated['image'], 'face/verifications');
        if (! $imagePath) {
            return response()->json(['message' => __('Could not read the captured face image. Please try again.')], 422);
        }

        $distance = $this->euclideanDistance(
            array_map('floatval', $enrollment->descriptor),
            array_map('floatval', $validated['descriptor'])
        );
        $matched = $distance <= self::MATCH_THRESHOLD;

        $verification = AttendanceFaceVerification::create([
            'user_id' => Auth::id(),
            'action' => $validated['action'],
            'image_path' => $imagePath,
            'distance' => round($distance, 4),
            'matched' => $matched,
            'ip_address' => $request->ip(),
            'created_by' => creatorId(),
        ]);

        if (! $matched) {
            Log::notice('Attendance face verification rejected', [
                'user_id' => Auth::id(),
                'distance' => round($distance, 4),
                'verification_id' => $verification->id,
            ]);

            return response()->json([
                'message' => __('Face does not match the registered profile. Please try again.'),
                'distance' => round($distance, 4),
                'verificationId' => $verification->id,
            ], 422);
        }

        session()->put('attendance_face_verified', [
            'user_id' => Auth::id(),
            'action' => $validated['action'],
            'verification_id' => $verification->id,
            'expires_at' => now()->addSeconds(60)->timestamp,
        ]);

        return response()->json([
            'success' => true,
            'distance' => round($distance, 4),
            'imageUrl' => getImagePath($imagePath),
            'verificationId' => $verification->id,
        ]);
    }

    public function destroy(): JsonResponse
    {
        $enrollment = EmployeeFaceDescriptor::where('user_id', Auth::id())->first();

        if ($enrollment) {
            if ($enrollment->image_path) {
                $this->deleteFaceImage($enrollment->image_path);
            }
            $enrollment->delete();
        }

        return response()->json(['success' => true, 'message' => __('Face profile removed.')]);
    }

    private function requireWorkAreaNetwork(Request $request): ?JsonResponse
    {
        if (! WorkAreaNetwork::isEnabled()) {
            return null;
        }

        if (! WorkAreaNetwork::allowedFrom($request->ip(), Auth::user())) {
            return response()->json([
                'message' => __('Connect to an allowed work-area network to use face verification.'),
            ], 403);
        }

        return null;
    }

    private function ensureEmployee(): ?JsonResponse
    {
        if (! Auth::user()?->employee()->exists()) {
            return response()->json(['message' => __('Only employees can use attendance face verification.')], 403);
        }

        return null;
    }

    private function storeFaceImage(string $dataUrl, string $folder): ?string
    {
        if (! preg_match('#^data:image/(jpeg|jpg|png);base64,#i', $dataUrl)) {
            return null;
        }

        $binary = base64_decode(substr($dataUrl, strpos($dataUrl, ',') + 1), true);
        if ($binary === false || $binary === '' || strlen($binary) > self::MAX_IMAGE_BYTES) {
            return null;
        }

        if (@getimagesizefromstring($binary) === false) {
            return null;
        }

        if (\App\Rules\SafeUpload::hasActiveContent($binary)) {
            return null;
        }

        $extension = stripos($dataUrl, 'image/png') !== false ? 'png' : 'jpg';
        $filename = $folder.'/'.Auth::id().'_'.now()->format('YmdHis').'_'.Str::lower(Str::random(8)).'.'.$extension;

        if (! Storage::disk('public')->put('media/'.$filename, $binary)) {
            return null;
        }

        return $filename;
    }

    private function deleteFaceImage(?string $path): void
    {
        if (! $path) {
            return;
        }

        Storage::disk('public')->delete('media/'.$path);
    }

    private function euclideanDistance(array $left, array $right): float
    {
        $sum = 0.0;
        foreach ($left as $index => $value) {
            $delta = $value - ($right[$index] ?? 0.0);
            $sum += $delta * $delta;
        }

        return sqrt($sum);
    }
}
