<?php

use App\Http\Controllers\AttendanceRecordController;
use App\Models\User;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\Auth;

uses(Tests\TestCase::class);

test('clock-in consumes only an unexpired matching face verification', function () {
    $user = new User;
    $user->setAttribute('id', 123);
    Auth::login($user);

    session()->put('attendance_face_verified', [
        'user_id' => 123,
        'action' => 'clock-in',
        'verification_id' => 42,
        'expires_at' => now()->addMinute()->timestamp,
    ]);

    $method = new \ReflectionMethod(AttendanceRecordController::class, 'consumeFaceAttendanceVerification');
    $method->setAccessible(true);
    $controller = app(AttendanceRecordController::class);

    expect($method->invoke($controller, Request::create('/attendance/clock-in', 'POST'), 'clock-in', 123))->toBe(42)
        ->and(session()->has('attendance_face_verified'))->toBeFalse();
});

test('clock-in rejects a face verification for a different action', function () {
    $user = new User;
    $user->setAttribute('id', 123);
    Auth::login($user);

    session()->put('attendance_face_verified', [
        'user_id' => 123,
        'action' => 'clock-out',
        'verification_id' => 42,
        'expires_at' => now()->addMinute()->timestamp,
    ]);

    $method = new \ReflectionMethod(AttendanceRecordController::class, 'consumeFaceAttendanceVerification');
    $method->setAccessible(true);

    expect($method->invoke(
        app(AttendanceRecordController::class),
        Request::create('/attendance/clock-in', 'POST'),
        'clock-in',
        123,
    ))->toBeNull();
});
