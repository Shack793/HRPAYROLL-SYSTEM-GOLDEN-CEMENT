<?php

use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\Schema;

return new class extends Migration
{
    public function up(): void
    {
        Schema::table('departments', function (Blueprint $table) {
            $table->foreignId('leave_approver_id')->nullable()->after('branch_id')->constrained('users')->nullOnDelete();
        });

        Schema::table('leave_policies', function (Blueprint $table) {
            $table->unsignedSmallInteger('minimum_service_months')->default(12);
            $table->boolean('prorate_entitlement')->default(true);
        });

        Schema::table('leave_applications', function (Blueprint $table) {
            $table->foreignId('service_eligibility_overridden_by')->nullable()->constrained('users')->nullOnDelete();
            $table->text('service_eligibility_override_reason')->nullable();
        });

        Schema::create('leave_application_approvals', function (Blueprint $table) {
            $table->id();
            $table->foreignId('leave_application_id')->constrained()->cascadeOnDelete();
            $table->string('stage', 20);
            $table->foreignId('approver_id')->nullable()->constrained('users')->nullOnDelete();
            $table->string('status', 20)->default('waiting');
            $table->text('comments')->nullable();
            $table->timestamp('decided_at')->nullable();
            $table->timestamps();
            $table->unique(['leave_application_id', 'stage', 'approver_id'], 'leave_app_approval_stage_approver_unique');
        });

        Schema::create('leave_workflow_settings', function (Blueprint $table) {
            $table->id();
            $table->foreignId('company_id')->unique()->constrained('users')->cascadeOnDelete();
            $table->json('hr_approver_ids')->nullable();
            $table->boolean('email_notifications_enabled')->default(true);
            $table->boolean('sms_notifications_enabled')->default(false);
            $table->string('twilio_account_sid')->nullable();
            $table->text('twilio_auth_token')->nullable();
            $table->string('twilio_from_number')->nullable();
            $table->timestamps();
        });
    }

    public function down(): void
    {
        Schema::dropIfExists('leave_workflow_settings');
        Schema::dropIfExists('leave_application_approvals');

        Schema::table('leave_applications', function (Blueprint $table) {
            $table->dropConstrainedForeignId('service_eligibility_overridden_by');
            $table->dropColumn('service_eligibility_override_reason');
        });

        Schema::table('leave_policies', function (Blueprint $table) {
            $table->dropColumn(['minimum_service_months', 'prorate_entitlement']);
        });

        Schema::table('departments', function (Blueprint $table) {
            $table->dropConstrainedForeignId('leave_approver_id');
        });
    }
};
