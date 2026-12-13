<?php

use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\Schema;

return new class extends Migration
{
    public function up(): void
    {
        Schema::create('visitor_logs', function (Blueprint $table) {
            $table->id();
            $table->foreignId('host_user_id')->constrained('users')->onDelete('cascade');
            $table->foreignId('logged_by')->constrained('users')->onDelete('cascade');
            $table->string('visitor_name');
            $table->string('visitor_phone')->nullable();
            $table->string('visitor_email')->nullable();
            $table->string('visitor_company')->nullable();
            $table->string('id_type')->nullable();
            $table->string('id_number')->nullable();
            $table->string('purpose');
            $table->text('purpose_details')->nullable();
            $table->dateTime('check_in_at');
            $table->dateTime('check_out_at')->nullable();
            $table->unsignedInteger('duration_minutes')->nullable();
            $table->string('status')->default('checked_in');
            $table->string('badge_number')->nullable();
            $table->string('vehicle_number')->nullable();
            $table->unsignedInteger('number_of_visitors')->default(1);
            $table->text('notes')->nullable();
            $table->foreignId('created_by')->constrained('users')->onDelete('cascade');
            $table->timestamps();

            $table->index(['status', 'check_in_at']);
            $table->index('created_by');
            $table->index('host_user_id');
            $table->index('logged_by');
        });
    }

    public function down(): void
    {
        Schema::dropIfExists('visitor_logs');
    }
};
