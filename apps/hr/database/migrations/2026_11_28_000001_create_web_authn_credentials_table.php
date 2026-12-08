<?php

use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\Schema;

return new class extends Migration
{
    public function up(): void
    {
        Schema::create('web_authn_credentials', function (Blueprint $table) {
            $table->id();
            $table->foreignId('user_id')->constrained()->cascadeOnDelete();
            $table->text('credential_id');
            $table->char('credential_id_hash', 64)->unique();
            $table->text('public_key');
            $table->unsignedBigInteger('signature_counter')->default(0);
            $table->string('name')->default('Work device');
            $table->timestamps();

            $table->index('user_id');
        });
    }

    public function down(): void
    {
        Schema::dropIfExists('web_authn_credentials');
    }
};
