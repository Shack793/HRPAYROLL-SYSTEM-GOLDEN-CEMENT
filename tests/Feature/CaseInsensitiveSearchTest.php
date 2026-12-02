<?php

use App\Models\User;
use Illuminate\Support\Facades\DB;

it('matches like searches regardless of case', function () {
    User::factory()->create(['name' => 'Alexandra Johnson', 'type' => 'company']);

    expect(User::where('name', 'like', '%ALEXANDRA%')->count())->toBe(1)
        ->and(User::where('name', 'like', '%johnson')->count())->toBe(1)
        ->and(User::where('name', 'not like', '%ALEXANDRA%')->count())->toBe(0)
        ->and(User::where('name', 'LIKE', '%aLeXaNdRa%')->count())->toBe(1)
        ->and(User::where('name', 'x')->orWhere('name', 'like', '%JOHNSON%')->count())->toBe(1);
});

it('compiles like as ilike on pgsql only', function () {
    $sql = DB::table('users')->where('name', 'like', '%a%')->toSql();

    if (DB::connection()->getDriverName() === 'pgsql') {
        expect($sql)->toContain('ilike');
    } else {
        expect($sql)->not->toContain('ilike');
    }
});

it('keeps explicitly case-sensitive like searches case-sensitive', function () {
    User::factory()->create(['name' => 'Alexandra Johnson', 'type' => 'company']);

    if (DB::connection()->getDriverName() === 'sqlite') {
        $this->markTestSkipped('SQLite does not support case-sensitive like.');
    }

    expect(User::whereLike('name', '%ALEXANDRA%', caseSensitive: true)->count())->toBe(0);
});
