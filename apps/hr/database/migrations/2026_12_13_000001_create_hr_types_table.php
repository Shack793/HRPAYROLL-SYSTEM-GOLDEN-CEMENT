<?php

use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\Schema;

return new class extends Migration
{
    public function up(): void
    {
        if (!Schema::hasTable('hr_types')) {
            Schema::create('hr_types', function (Blueprint $table) {
                $table->id();
                $table->string('category', 50)->index();
                $table->string('name');
                $table->text('description')->nullable();
                $table->string('status')->default('active');
                $table->foreignId('created_by')->constrained('users')->onDelete('cascade');
                $table->timestamps();

                $table->index(['category', 'status']);
            });
        }
    }

    public function down(): void
    {
        Schema::dropIfExists('hr_types');
    }
};
