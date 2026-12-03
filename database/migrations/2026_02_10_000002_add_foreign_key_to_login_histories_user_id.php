<?php

use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\Schema;
use Illuminate\Support\Facades\DB;

return new class extends Migration {
    /**
     * Run the migrations.
     */
    public function up(): void
    {
        // Only proceed if the table exists and user_id column exists
        if (!Schema::hasTable('login_histories')) {
            return;
        }

        // Step 1: Delete orphaned rows where user_id does not exist in users table
        // This prevents FK constraint violation on existing data
        if (Schema::getConnection()->getDriverName() === 'pgsql') {
            // PostgreSQL has no UNSIGNED cast and rejects non-numeric text in a bigint cast
            DB::statement("
                DELETE FROM login_histories
                WHERE user_id IS NULL
                   OR user_id = ''
                   OR user_id !~ '^[0-9]+$'
                   OR (CASE WHEN user_id ~ '^[0-9]+$' THEN CAST(user_id AS BIGINT) END) NOT IN (SELECT id FROM users)
            ");
        } else {
            DB::statement('
                DELETE FROM login_histories
                WHERE user_id IS NULL
                   OR user_id = \'\'
                   OR CAST(user_id AS UNSIGNED) NOT IN (SELECT id FROM users)
            ');
        }

        // Step 2: Change user_id type and add FK constraint
        if (Schema::hasColumn('login_histories', 'user_id')) {
            if (Schema::getConnection()->getDriverName() === 'pgsql') {
                // PostgreSQL cannot convert varchar to bigint without an explicit USING clause
                DB::statement('ALTER TABLE login_histories ALTER COLUMN user_id TYPE BIGINT USING user_id::bigint');
            }

            Schema::table('login_histories', function (Blueprint $table) {
                if (Schema::getConnection()->getDriverName() !== 'pgsql') {
                    $table->unsignedBigInteger('user_id')->change();
                }
                $table->foreign('user_id')->references('id')->on('users')->onDelete('cascade');
            });
        }
    }

    /**
     * Reverse the migrations.
     */
    public function down(): void
    {
        if (!Schema::hasTable('login_histories')) {
            return;
        }

        // Drop FK only if it exists
        if (Schema::hasColumn('login_histories', 'user_id')) {
            Schema::table('login_histories', function (Blueprint $table) {
                $table->dropForeign(['user_id']);
                $table->string('user_id')->change();
            });
        }
    }
};
