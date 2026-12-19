<?php

use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\Schema;

return new class extends Migration
{
    public function up(): void
    {
        Schema::table('payroll_entries', function (Blueprint $table) {
            $table->decimal('break_allowance_hours', 5, 2)->default(1);
            $table->decimal('break_overage_hours', 8, 2)->default(0);
            $table->decimal('break_deduction_amount', 10, 2)->default(0);
        });
    }

    public function down(): void
    {
        Schema::table('payroll_entries', function (Blueprint $table) {
            $table->dropColumn([
                'break_allowance_hours',
                'break_overage_hours',
                'break_deduction_amount',
            ]);
        });
    }
};
