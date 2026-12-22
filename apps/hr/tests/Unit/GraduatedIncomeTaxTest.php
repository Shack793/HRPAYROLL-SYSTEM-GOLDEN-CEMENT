<?php

namespace Tests\Unit;

use App\Services\GraduatedIncomeTax;
use PHPUnit\Framework\TestCase;

class GraduatedIncomeTaxTest extends TestCase
{
    public function test_it_calculates_only_the_income_slices_in_each_monthly_band(): void
    {
        $result = GraduatedIncomeTax::calculate(
            5000,
            GraduatedIncomeTax::defaultBands(),
            'monthly',
            'monthly'
        );

        self::assertSame(854.5, $result['tax']);
        self::assertSame(5000.0, $result['taxable_income']);
        self::assertSame([
            ['taxable_income' => 588.0, 'rate' => 0, 'tax' => 0.0],
            ['taxable_income' => 80.0, 'rate' => 5.0, 'tax' => 4.0],
            ['taxable_income' => 100.0, 'rate' => 10.0, 'tax' => 10.0],
            ['taxable_income' => 2900.0, 'rate' => 17.5, 'tax' => 507.5],
            ['taxable_income' => 1332.0, 'rate' => 25.0, 'tax' => 333.0],
        ], $result['breakdown']);
    }

    public function test_annual_bands_are_prorated_for_weekly_payroll(): void
    {
        $result = GraduatedIncomeTax::calculate(
            1000,
            GraduatedIncomeTax::defaultBands('annual'),
            'annual',
            'weekly'
        );

        self::assertSame(158.73, $result['tax']);
    }
}
