<?php

use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\Schema;

return new class extends Migration
{
    public function up(): void
    {
        Schema::create('employee_resources', function (Blueprint $table) {
            $table->id();
            $table->string('title');
            $table->text('description')->nullable();
            $table->string('file_name');
            $table->string('file_path');
            $table->string('mime_type', 150);
            $table->unsignedBigInteger('file_size');
            $table->json('role_names');
            $table->enum('status', ['draft', 'published'])->default('draft');
            $table->foreignId('created_by')->constrained('users')->cascadeOnDelete();
            $table->timestamps();
            $table->index(['status', 'created_by']);
        });

        Schema::table('attendance_records', function (Blueprint $table) {
            $table->string('clock_in_ip', 45)->nullable();
            $table->text('clock_in_user_agent')->nullable();
        });

        Schema::create('attendance_breaks', function (Blueprint $table) {
            $table->id();
            $table->foreignId('attendance_record_id')->constrained('attendance_records')->cascadeOnDelete();
            $table->timestamp('started_at');
            $table->string('start_ip', 45);
            $table->text('start_user_agent')->nullable();
            $table->timestamp('resumed_at')->nullable();
            $table->string('resume_ip', 45)->nullable();
            $table->text('resume_user_agent')->nullable();
            $table->timestamps();
            $table->index(['attendance_record_id', 'resumed_at']);
        });

        Schema::table('leave_applications', function (Blueprint $table) {
            $table->foreignId('reliever_id')->nullable()->after('employee_id')->constrained('users')->nullOnDelete();
        });
    }

    public function down(): void
    {
        Schema::table('leave_applications', function (Blueprint $table) {
            $table->dropConstrainedForeignId('reliever_id');
        });

        Schema::dropIfExists('attendance_breaks');

        Schema::table('attendance_records', function (Blueprint $table) {
            $table->dropColumn(['clock_in_ip', 'clock_in_user_agent']);
        });

        Schema::dropIfExists('employee_resources');
    }
};
