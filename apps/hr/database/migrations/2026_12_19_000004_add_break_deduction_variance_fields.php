<?php

use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\Schema;

return new class extends Migration
{
    public function up(): void
    {
        Schema::table('payroll_entries', function (Blueprint $table) {
            $table->unsignedSmallInteger('break_variance_minutes')->default(15);
            $table->decimal('break_deductible_hours', 8, 2)->default(0);
        });
    }

    public function down(): void
    {
        Schema::table('payroll_entries', function (Blueprint $table) {
            $table->dropColumn(['break_variance_minutes', 'break_deductible_hours']);
        });
    }
};
