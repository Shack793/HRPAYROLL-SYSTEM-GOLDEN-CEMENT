<?php

namespace App\Services;

class GraduatedIncomeTax
{
    public static function defaultBands(string $period = 'monthly'): array
    {
        $monthlyBands = [
            ['limit' => 588, 'rate' => 0],
            ['limit' => 80, 'rate' => 5],
            ['limit' => 100, 'rate' => 10],
            ['limit' => 2900, 'rate' => 17.5],
            ['limit' => 16000, 'rate' => 25],
            ['limit' => 30332, 'rate' => 30],
            ['limit' => null, 'rate' => 35],
        ];

        if ($period === 'annual') {
            foreach ($monthlyBands as &$band) {
                if ($band['limit'] !== null) {
                    $band['limit'] *= 12;
                }
            }
            unset($band);
        }

        return $monthlyBands;
    }

    public static function calculate(
        float $taxableIncome,
        array $bands,
        string $bandPeriod,
        string $payrollFrequency
    ): array {
        $periodsPerYear = match ($payrollFrequency) {
            'weekly' => 52,
            'biweekly' => 26,
            default => 12,
        };
        $scale = $bandPeriod === 'annual' ? 1 / $periodsPerYear : 12 / $periodsPerYear;
        $remainingIncome = max(0, $taxableIncome);
        $tax = 0.0;
        $breakdown = [];

        foreach ($bands as $band) {
            $limit = isset($band['limit']) && $band['limit'] !== ''
                ? (float) $band['limit'] * $scale
                : null;
            $rate = max(0, min(100, (float) ($band['rate'] ?? 0)));
            $incomeInBand = $limit === null
                ? $remainingIncome
                : min($remainingIncome, $limit);
            $bandTax = $incomeInBand * $rate / 100;

            if ($incomeInBand > 0) {
                $breakdown[] = [
                    'taxable_income' => round($incomeInBand, 2),
                    'rate' => $rate,
                    'tax' => round($bandTax, 2),
                ];
            }

            $tax += $bandTax;
            $remainingIncome -= $incomeInBand;

            if ($remainingIncome <= 0) {
                break;
            }
        }

        return [
            'taxable_income' => round(max(0, $taxableIncome), 2),
            'tax' => round($tax, 2),
            'breakdown' => $breakdown,
        ];
    }
}
