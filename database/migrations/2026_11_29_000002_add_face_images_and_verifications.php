<?php

use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\Schema;

return new class extends Migration
{
    public function up(): void
    {
        if (Schema::hasTable('employee_face_descriptors') && ! Schema::hasColumn('employee_face_descriptors', 'image_path')) {
            Schema::table('employee_face_descriptors', function (Blueprint $table) {
                $table->string('image_path')->nullable()->after('descriptor');
            });
        }

        if (! Schema::hasTable('attendance_face_verifications')) {
            Schema::create('attendance_face_verifications', function (Blueprint $table) {
                $table->id();
                $table->foreignId('user_id')->constrained()->cascadeOnDelete();
                $table->unsignedBigInteger('attendance_record_id')->nullable();
                $table->string('action', 20);
                $table->string('image_path');
                $table->decimal('distance', 6, 4)->nullable();
                $table->boolean('matched')->default(true);
                $table->string('ip_address', 45)->nullable();
                $table->unsignedBigInteger('created_by')->nullable();
                $table->timestamps();

                $table->index('user_id');
                $table->index('attendance_record_id');
                $table->index(['action', 'created_at']);
            });
        }
    }

    public function down(): void
    {
        Schema::dropIfExists('attendance_face_verifications');

        if (Schema::hasTable('employee_face_descriptors') && Schema::hasColumn('employee_face_descriptors', 'image_path')) {
            Schema::table('employee_face_descriptors', function (Blueprint $table) {
                $table->dropColumn('image_path');
            });
        }
    }
};
