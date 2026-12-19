<?php

namespace Tests\Unit;

use App\Models\AttendanceBreak;
use App\Models\AttendanceRecord;
use App\Services\BreakAllowance;
use Carbon\Carbon;
use Tests\TestCase;

class BreakAllowanceTest extends TestCase
{
    public function test_it_sums_multiple_breaks_and_counts_only_minutes_above_the_daily_allowance(): void
    {
        $record = new AttendanceRecord();
        $record->setRelation('breaks', collect([
            new AttendanceBreak([
                'started_at' => Carbon::parse('2026-12-19 10:00:00'),
                'resumed_at' => Carbon::parse('2026-12-19 10:30:00'),
            ]),
            new AttendanceBreak([
                'started_at' => Carbon::parse('2026-12-19 13:00:00'),
                'resumed_at' => Carbon::parse('2026-12-19 13:45:00'),
            ]),
        ]));

        $actualMinutes = BreakAllowance::actualMinutes($record);

        self::assertSame(75, $actualMinutes);
        self::assertSame(15, BreakAllowance::excessMinutes($actualMinutes, 60));
        self::assertSame(1, BreakAllowance::excessSeconds(3601, 3600));
    }

    public function test_it_applies_excess_to_attendance_status_and_calculates_the_hourly_deduction(): void
    {
        self::assertSame(8.0, BreakAllowance::attendanceHoursForStatus(7, 7200, 3600));
        self::assertSame(30.0, BreakAllowance::deductionAmount(2400, 20, 8, 2));
    }

    public function test_it_applies_grace_and_rounds_break_deductions_up_to_full_hours_per_day(): void
    {
        $allowanceSeconds = 3600;
        $varianceMinutes = 15;

        self::assertSame(0, BreakAllowance::deductibleHoursForDay(75 * 60, $allowanceSeconds, $varianceMinutes));
        self::assertSame(1, BreakAllowance::deductibleHoursForDay(76 * 60, $allowanceSeconds, $varianceMinutes));
        self::assertSame(1, BreakAllowance::deductibleHoursForDay(120 * 60, $allowanceSeconds, $varianceMinutes));
        self::assertSame(2, BreakAllowance::deductibleHoursForDay(121 * 60, $allowanceSeconds, $varianceMinutes));
    }
}
