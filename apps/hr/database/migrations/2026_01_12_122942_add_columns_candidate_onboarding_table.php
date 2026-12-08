<?php

use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\Schema;
use Illuminate\Support\Facades\DB;

return new class extends Migration {
    /**
     * Run the migrations.
     */
    public function up(): void
    {
        if (Schema::hasTable('candidate_onboarding')) {
            // Check if foreign key exists using information_schema
            $this->dropForeignKeyContaining('candidate_onboarding', 'candidate_id');
            
            Schema::table('candidate_onboarding', function (Blueprint $table) {
                // Make candidate_id nullable if column exists
                if (Schema::hasColumn('candidate_onboarding', 'candidate_id')) {
                    $table->unsignedBigInteger('candidate_id')->nullable()->change();
                }

                // Add employee_id column with foreign key if it doesn't exist
                if (!Schema::hasColumn('candidate_onboarding', 'employee_id')) {
                    $table->unsignedBigInteger('employee_id')->nullable()->after('candidate_id');
                    $table->foreign('employee_id')->references('id')->on('users')->onDelete('cascade');
                }
            });
        }
    }

    /**
     * Reverse the migrations.
     */
    public function down(): void
    {
        if (Schema::hasTable('candidate_onboarding')) {
            // Check if employee_id foreign key exists
            $this->dropForeignKeyContaining('candidate_onboarding', 'employee_id');
            
            Schema::table('candidate_onboarding', function (Blueprint $table) {
                // Drop employee_id column if it exists
                if (Schema::hasColumn('candidate_onboarding', 'employee_id')) {
                    $table->dropColumn('employee_id');
                }

                // Restore candidate_id foreign key if column exists
                if (Schema::hasColumn('candidate_onboarding', 'candidate_id')) {
                    $table->unsignedBigInteger('candidate_id')->nullable(false)->change();
                    $table->foreign('candidate_id')->references('id')->on('candidates')->onDelete('cascade');
                }
            });
        }
    }

    /**
     * Drop the first foreign key on the table whose name contains the given text.
     */
    private function dropForeignKeyContaining(string $table, string $needle): void
    {
        $driver = Schema::getConnection()->getDriverName();

        if ($driver === 'mysql' || $driver === 'mariadb') {
            $foreignKeyExists = DB::select(
                "SELECT CONSTRAINT_NAME FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = DATABASE() AND TABLE_NAME = '{$table}' AND CONSTRAINT_NAME LIKE '%{$needle}%'"
            );

            if (!empty($foreignKeyExists)) {
                DB::statement("ALTER TABLE {$table} DROP FOREIGN KEY " . $foreignKeyExists[0]->CONSTRAINT_NAME);
            }

            return;
        }

        if ($driver === 'pgsql') {
            foreach (Schema::getForeignKeys($table) as $foreignKey) {
                if (str_contains($foreignKey['name'], $needle)) {
                    Schema::table($table, function (Blueprint $blueprint) use ($foreignKey) {
                        $blueprint->dropForeign($foreignKey['name']);
                    });
                    break;
                }
            }
        }
    }
};
