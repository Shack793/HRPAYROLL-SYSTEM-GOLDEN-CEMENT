<?php

use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\Schema;

return new class extends Migration
{
    public function up(): void
    {
        Schema::create('meal_menu_schedules', function (Blueprint $table) {
            $table->id();
            $table->foreignId('meal_menu_id')->constrained('meal_menus')->cascadeOnDelete();
            $table->string('schedule_scope', 10);
            $table->date('schedule_date');
            $table->foreignId('created_by')->constrained('users')->cascadeOnDelete();
            $table->foreignId('created_by_user_id')->nullable()->constrained('users')->nullOnDelete();
            $table->timestamps();

            $table->unique(['meal_menu_id', 'schedule_scope', 'schedule_date'], 'meal_menu_schedules_unique');
            $table->index(['created_by', 'schedule_scope', 'schedule_date'], 'meal_menu_schedules_lookup');
        });
    }

    public function down(): void
    {
        Schema::dropIfExists('meal_menu_schedules');
    }
};
