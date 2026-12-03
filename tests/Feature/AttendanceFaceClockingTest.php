<?php

use App\Models\User;
use Database\Seeders\PermissionSeeder;

beforeEach(function () {
    app(PermissionSeeder::class)->run();
    $this->user = User::factory()->create();
    $this->user->givePermissionTo('clock-in-out');
});

test('clock-in without face verification fails cleanly before saving attendance', function () {
    $this->actingAs($this->user)
        ->from('/')
        ->post(route('hr.attendance.clock-in'), ['employee_id' => $this->user->id])
        ->assertRedirect('/')
        ->assertSessionHas('error', __('Verify your face with the webcam while connected to an allowed work-area network.'));
});

test('clock-out consumes a matching face verification before checking the attendance record', function () {
    $verification = [
        'user_id' => $this->user->id,
        'action' => 'clock-out',
        'verification_id' => 42,
        'expires_at' => now()->addMinute()->timestamp,
    ];

    $this->actingAs($this->user)
        ->withSession(['attendance_face_verified' => $verification])
        ->from('/')
        ->post(route('hr.attendance.clock-out'), ['employee_id' => $this->user->id])
        ->assertRedirect('/')
        ->assertSessionHas('error', __('Must clock in first.'))
        ->assertSessionMissing('attendance_face_verified');
});
