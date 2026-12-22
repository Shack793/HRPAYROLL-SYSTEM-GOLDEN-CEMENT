<?php

use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\Schema;

return new class extends Migration
{
    public function up(): void
    {
        Schema::table('salary_components', function (Blueprint $table) {
            $table->boolean('is_graduated_tax')->default(false);
            $table->boolean('is_income_tax')->default(false);
            $table->json('tax_bands')->nullable();
            $table->string('tax_band_period', 10)->default('monthly');
            $table->unsignedSmallInteger('tax_year')->nullable();
        });

        Schema::table('payroll_entries', function (Blueprint $table) {
            $table->decimal('taxable_income', 12, 2)->default(0);
            $table->decimal('income_tax_amount', 12, 2)->default(0);
            $table->unsignedBigInteger('income_tax_component_id')->nullable();
            $table->string('tax_band_period', 10)->nullable();
            $table->unsignedSmallInteger('tax_year')->nullable();
            $table->json('tax_band_breakdown')->nullable();
        });
    }

    public function down(): void
    {
        Schema::table('payroll_entries', function (Blueprint $table) {
            $table->dropColumn([
                'taxable_income',
                'income_tax_amount',
                'income_tax_component_id',
                'tax_band_period',
                'tax_year',
                'tax_band_breakdown',
            ]);
        });

        Schema::table('salary_components', function (Blueprint $table) {
            $table->dropColumn([
                'is_graduated_tax',
                'is_income_tax',
                'tax_bands',
                'tax_band_period',
                'tax_year',
            ]);
        });
    }
};
