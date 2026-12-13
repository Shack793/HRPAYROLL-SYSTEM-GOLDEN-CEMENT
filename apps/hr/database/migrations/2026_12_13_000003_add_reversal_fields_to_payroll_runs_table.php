<?php

use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\Schema;

return new class extends Migration
{
    public function up(): void
    {
        if (Schema::hasTable('payroll_runs')) {
            Schema::table('payroll_runs', function (Blueprint $table) {
                if (!Schema::hasColumn('payroll_runs', 'reversed_at')) {
                    $table->timestamp('reversed_at')->nullable();
                }
                if (!Schema::hasColumn('payroll_runs', 'reversed_by')) {
                    $table->foreignId('reversed_by')->nullable()->constrained('users')->nullOnDelete();
                }
                if (!Schema::hasColumn('payroll_runs', 'reversal_reason')) {
                    $table->text('reversal_reason')->nullable();
                }
            });
        }
    }

    public function down(): void
    {
        if (Schema::hasTable('payroll_runs')) {
            Schema::table('payroll_runs', function (Blueprint $table) {
                if (Schema::hasColumn('payroll_runs', 'reversed_by')) {
                    $table->dropConstrainedForeignId('reversed_by');
                }
                if (Schema::hasColumn('payroll_runs', 'reversed_at')) {
                    $table->dropColumn('reversed_at');
                }
                if (Schema::hasColumn('payroll_runs', 'reversal_reason')) {
                    $table->dropColumn('reversal_reason');
                }
            });
        }
    }
};
