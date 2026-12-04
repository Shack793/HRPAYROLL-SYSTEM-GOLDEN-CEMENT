<?php

namespace App\Support;

use Illuminate\Support\Facades\DB;

/**
 * Driver-aware SQL fragments for date parts, so raw selects work on MySQL, PostgreSQL and SQLite.
 */
class SqlDate
{
    public static function month(string $column): string
    {
        return self::part('MONTH', '%m', $column);
    }

    public static function year(string $column): string
    {
        return self::part('YEAR', '%Y', $column);
    }

    private static function part(string $mysqlFunction, string $sqliteFormat, string $column): string
    {
        return match (DB::connection()->getDriverName()) {
            'pgsql' => "EXTRACT({$mysqlFunction} FROM {$column})::int",
            'sqlite' => "CAST(strftime('{$sqliteFormat}', {$column}) AS INTEGER)",
            default => "{$mysqlFunction}({$column})",
        };
    }
}
