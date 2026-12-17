<?php

namespace Database\Seeders;

use App\Models\AttendancePolicy;
use App\Models\Shift;
use App\Models\User;
use App\Services\HrAccountSync;
use Illuminate\Database\Seeder;
use Illuminate\Support\Facades\Hash;
use Illuminate\Support\Str;

class PlatformAdminSeeder extends Seeder
{
    public const EMAIL = 'platformadmin@pms.local';

    public function run(): void
    {
        $company = HrAccountSync::company();
        if ($company === null) {
            return;
        }

        $this->ensureDefaultAttendance($company);

        $admin = User::firstOrCreate(
            ['email' => self::EMAIL],
            [
                'name' => 'Platform Administrator',
                'type' => 'employee',
                'password' => Hash::make(Str::random(64)),
                'lang' => 'en',
                'status' => 'active',
                'email_verified_at' => now(),
                'created_by' => $company->id,
            ]
        );

        HrAccountSync::syncRoles($admin, ['hr_admin', 'employee']);
    }

    private function ensureDefaultAttendance(User $company): void
    {
        if (! Shift::where('created_by', $company->id)->where('status', 'active')->exists()) {
            $shift = Shift::firstOrCreate(
                ['name' => 'Morning Shift', 'created_by' => $company->id],
                [
                    'start_time' => '08:00:00',
                    'end_time' => '17:00:00',
                    'break_duration' => 60,
                    'break_start_time' => '12:00:00',
                    'break_end_time' => '13:00:00',
                    'grace_period' => 15,
                    'is_night_shift' => false,
                    'status' => 'active',
                    'created_by' => $company->id,
                ]
            );

            if ($shift->status !== 'active') {
                $shift->update(['status' => 'active']);
            }
        }

        if (! AttendancePolicy::where('created_by', $company->id)->where('status', 'active')->exists()) {
            $policy = AttendancePolicy::firstOrCreate(
                ['name' => 'Standard Attendance Policy', 'created_by' => $company->id],
                [
                    'description' => 'Default attendance policy',
                    'late_arrival_grace' => 15,
                    'early_departure_grace' => 15,
                    'overtime_rate_per_hour' => 150.00,
                    'status' => 'active',
                    'created_by' => $company->id,
                ]
            );

            if ($policy->status !== 'active') {
                $policy->update(['status' => 'active']);
            }
        }
    }
}
