<?php

use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\Schema;

return new class extends Migration
{
    public function up(): void
    {
        $tables = [
            'candidate_assessments' => 'assessment_type_id',
            'warnings' => 'warning_type_id',
            'terminations' => 'termination_type_id',
            'complaints' => 'complaint_type_id',
        ];

        foreach ($tables as $tableName => $columnName) {
            if (Schema::hasTable($tableName) && !Schema::hasColumn($tableName, $columnName)) {
                Schema::table($tableName, function (Blueprint $table) use ($columnName) {
                    $table->foreignId($columnName)
                        ->nullable()
                        ->constrained('hr_types')
                        ->nullOnDelete();
                });
            }
        }
    }

    public function down(): void
    {
        $tables = [
            'candidate_assessments' => 'assessment_type_id',
            'warnings' => 'warning_type_id',
            'terminations' => 'termination_type_id',
            'complaints' => 'complaint_type_id',
        ];

        foreach ($tables as $tableName => $columnName) {
            if (Schema::hasTable($tableName) && Schema::hasColumn($tableName, $columnName)) {
                Schema::table($tableName, function (Blueprint $table) use ($columnName) {
                    $table->dropConstrainedForeignId($columnName);
                });
            }
        }
    }
};
