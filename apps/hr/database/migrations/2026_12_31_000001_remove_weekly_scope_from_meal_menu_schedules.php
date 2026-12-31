<?php

use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\DB;
use Illuminate\Support\Facades\Schema;

return new class extends Migration
{
    public function up(): void
    {
        DB::table('meal_menu_schedules')->where('schedule_scope', 'week')->delete();

        Schema::table('meal_menu_schedules', function (Blueprint $table) {
            $table->dropUnique('meal_menu_schedules_unique');
            $table->dropIndex('meal_menu_schedules_lookup');
        });

        Schema::table('meal_menu_schedules', function (Blueprint $table) {
            $table->dropColumn('schedule_scope');
        });

        Schema::table('meal_menu_schedules', function (Blueprint $table) {
            $table->unique(['meal_menu_id', 'schedule_date'], 'meal_menu_schedules_unique');
            $table->index(['created_by', 'schedule_date'], 'meal_menu_schedules_lookup');
        });
    }

    public function down(): void
    {
        Schema::table('meal_menu_schedules', function (Blueprint $table) {
            $table->dropUnique('meal_menu_schedules_unique');
            $table->dropIndex('meal_menu_schedules_lookup');
        });

        Schema::table('meal_menu_schedules', function (Blueprint $table) {
            $table->string('schedule_scope', 10)->default('day')->after('meal_menu_id');
        });

        DB::table('meal_menu_schedules')->whereNull('schedule_scope')->update(['schedule_scope' => 'day']);

        Schema::table('meal_menu_schedules', function (Blueprint $table) {
            $table->unique(['meal_menu_id', 'schedule_scope', 'schedule_date'], 'meal_menu_schedules_unique');
            $table->index(['created_by', 'schedule_scope', 'schedule_date'], 'meal_menu_schedules_lookup');
        });
    }
};
