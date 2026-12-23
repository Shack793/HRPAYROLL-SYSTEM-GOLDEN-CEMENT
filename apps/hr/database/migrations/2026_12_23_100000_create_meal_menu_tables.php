<?php

use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\Schema;

return new class extends Migration
{
    public function up(): void
    {
        Schema::create('meal_menus', function (Blueprint $table) {
            $table->id();
            $table->string('name');
            $table->text('description')->nullable();
            $table->string('image_path')->nullable();
            $table->boolean('is_active')->default(true);
            $table->foreignId('created_by')->constrained('users')->cascadeOnDelete();
            $table->foreignId('created_by_user_id')->nullable()->constrained('users')->nullOnDelete();
            $table->timestamps();

            $table->index(['created_by', 'is_active']);
        });

        Schema::create('meal_selections', function (Blueprint $table) {
            $table->id();
            $table->foreignId('employee_id')->constrained('users')->cascadeOnDelete();
            $table->foreignId('meal_menu_id')->nullable()->constrained('meal_menus')->nullOnDelete();
            $table->foreignId('created_by')->constrained('users')->cascadeOnDelete();
            $table->date('service_date');
            $table->string('selection_type', 16);
            $table->timestamp('selected_at');
            $table->timestamps();

            $table->unique(['employee_id', 'service_date']);
            $table->index(['created_by', 'service_date']);
        });
    }

    public function down(): void
    {
        Schema::dropIfExists('meal_selections');
        Schema::dropIfExists('meal_menus');
    }
};
