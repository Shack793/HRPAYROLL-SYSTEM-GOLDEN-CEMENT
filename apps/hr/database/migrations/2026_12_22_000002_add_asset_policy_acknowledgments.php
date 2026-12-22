<?php

use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\Schema;

return new class extends Migration
{
    public function up(): void
    {
        Schema::table('asset_types', function (Blueprint $table) {
            $table->text('policy_text')->nullable();
            $table->json('policy_checklist')->nullable();
        });

        Schema::table('asset_assignments', function (Blueprint $table) {
            $table->text('policy_snapshot')->nullable();
            $table->json('checklist_snapshot')->nullable();
            $table->json('checklist_acknowledgments')->nullable();
        });
    }

    public function down(): void
    {
        Schema::table('asset_assignments', function (Blueprint $table) {
            $table->dropColumn(['policy_snapshot', 'checklist_snapshot', 'checklist_acknowledgments']);
        });

        Schema::table('asset_types', function (Blueprint $table) {
            $table->dropColumn(['policy_text', 'policy_checklist']);
        });
    }
};
