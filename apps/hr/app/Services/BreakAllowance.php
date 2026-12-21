<?php

namespace App\Services;

use App\Models\AttendanceRecord;
use App\Models\AttendanceBreak;

class BreakAllowance
{
    public const DEFAULT_HOURS = 1.0;
    public const DEFAULT_VARIANCE_MINUTES = 15;

    public static function hours(): float
    {
        $configured = settings()['paidBreakAllowanceHours'] ?? self::DEFAULT_HOURS;

        if (! is_numeric($configured)) {
            return self::DEFAULT_HOURS;
        }

        return round(min(24, max(0, (float) $configured)), 2);
    }

    public static function varianceMinutes(): int
    {
        $configured = settings()['paidBreakVarianceMinutes'] ?? self::DEFAULT_VARIANCE_MINUTES;

        if (! is_numeric($configured)) {
            return self::DEFAULT_VARIANCE_MINUTES;
        }

        return (int) round(min(1440, max(0, (float) $configured)));
    }

    public static function minutes(?float $hours = null): int
    {
        return (int) round(max(0, min(24, $hours ?? self::hours())) * 60);
    }

    public static function seconds(?float $hours = null): int
    {
        return (int) round(max(0, min(24, $hours ?? self::hours())) * 3600);
    }

    public static function actualMinutes(AttendanceRecord $record): int
    {
        return (int) round(self::actualSeconds($record) / 60);
    }

    public static function actualSeconds(AttendanceRecord $record): int
    {
        $breaks = $record->relationLoaded('breaks')
            ? $record->breaks
            : $record->breaks()->get();

        if ($breaks->isEmpty()) {
            return max(0, (int) round((float) $record->break_hours * 3600));
        }

        return $breaks->sum(fn (AttendanceBreak $break) => self::durationSeconds($break));
    }

    public static function durationSeconds(AttendanceBreak $break): int
    {
        if (! $break->started_at) {
            return 0;
        }

        $end = $break->resumed_at ?? now();

        return max(0, $break->started_at->diffInSeconds($end));
    }

    public static function excessMinutes(int $actualMinutes, int $allowanceMinutes): int
    {
        return max(0, $actualMinutes - max(0, $allowanceMinutes));
    }

    public static function excessSeconds(int $actualSeconds, int $allowanceSeconds): int
    {
        return max(0, $actualSeconds - max(0, $allowanceSeconds));
    }

    public static function deductibleHoursForDay(int $actualSeconds, int $allowanceSeconds, int $varianceMinutes): int
    {
        $actualMinutes = intdiv(max(0, $actualSeconds), 60);
        $allowanceMinutes = intdiv(max(0, $allowanceSeconds), 60);

        if ($actualMinutes <= $allowanceMinutes + max(0, $varianceMinutes)) {
            return 0;
        }

        return (int) ceil(($actualMinutes - $allowanceMinutes) / 60);
    }

    public static function attendanceHoursForStatus(float $workedHours, int $actualBreakSeconds, int $allowanceSeconds): float
    {
        $excessSeconds = self::excessSeconds($actualBreakSeconds, $allowanceSeconds);

        return round(max(0, $workedHours) + $excessSeconds / 3600, 2);
    }

    public static function deductionAmount(
        float $basicSalary,
        int $workingDays,
        float $dailyWorkingHours,
        float $excessHours
    ): float {
        if ($workingDays <= 0 || $dailyWorkingHours <= 0) {
            return 0;
        }

        $hourlyRate = max(0, $basicSalary) / ($workingDays * $dailyWorkingHours);

        return round($hourlyRate * max(0, $excessHours), 2);
    }
}
