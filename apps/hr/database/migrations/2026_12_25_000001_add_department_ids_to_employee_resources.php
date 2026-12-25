<?php

use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\Schema;

return new class extends Migration
{
    public function up(): void
    {
        Schema::table('employee_resources', function (Blueprint $table) {
            if (! Schema::hasColumn('employee_resources', 'department_ids')) {
                $table->json('department_ids')->nullable()->after('role_names');
            }
        });
    }

    public function down(): void
    {
        Schema::table('employee_resources', function (Blueprint $table) {
            if (Schema::hasColumn('employee_resources', 'department_ids')) {
                $table->dropColumn('department_ids');
            }
        });
    }
};
