<?php

use Illuminate\Database\Migrations\Migration;
use Illuminate\Support\Facades\DB;
use Illuminate\Support\Facades\Schema;

return new class extends Migration
{
    /**
     * The default theme is now the gold preset. Installs that still store one of the former
     * defaults (blue from the starter kit, green from the previous release) are moved to gold.
     * Custom colours (themeColor = custom) and the other presets are left alone. Safe to re-run.
     */
    public function up(): void
    {
        if (! Schema::hasTable('settings')) {
            return;
        }

        DB::table('settings')
            ->where('key', 'themeColor')
            ->whereIn('value', ['blue', 'green'])
            ->update(['value' => 'gold', 'updated_at' => now()]);
    }

    /**
     * The previous colour of each row cannot be known, so there is nothing to restore.
     */
    public function down(): void
    {
        //
    }
};
