<?php

use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\DB;
use Illuminate\Support\Facades\Schema;

return new class extends Migration
{
    public function up(): void
    {
        if (! Schema::hasTable('payroll_runs')) {
            return;
        }

        Schema::table('payroll_runs', function (Blueprint $table) {
            if (! Schema::hasColumn('payroll_runs', 'published_at')) {
                $table->timestamp('published_at')->nullable();
            }
            if (! Schema::hasColumn('payroll_runs', 'published_by')) {
                $table->unsignedBigInteger('published_by')->nullable();
            }
            if (! Schema::hasColumn('payroll_runs', 'paid_at')) {
                $table->timestamp('paid_at')->nullable();
            }
            if (! Schema::hasColumn('payroll_runs', 'paid_by')) {
                $table->unsignedBigInteger('paid_by')->nullable();
            }
        });

        $driver = Schema::getConnection()->getDriverName();

        if ($driver === 'pgsql') {
            DB::statement(<<<'SQL'
                DO $$
                DECLARE c record;
                BEGIN
                    FOR c IN
                        SELECT conname
                        FROM pg_constraint
                        WHERE conrelid = 'payroll_runs'::regclass
                          AND contype = 'c'
                          AND pg_get_constraintdef(oid) ILIKE '%status%'
                    LOOP
                        EXECUTE 'ALTER TABLE payroll_runs DROP CONSTRAINT ' || quote_ident(c.conname);
                    END LOOP;
                END $$;
            SQL);
            DB::statement('ALTER TABLE payroll_runs ALTER COLUMN status TYPE VARCHAR(255)');
            DB::statement("ALTER TABLE payroll_runs ALTER COLUMN status SET DEFAULT 'draft'");
        } elseif (in_array($driver, ['mysql', 'mariadb'], true)) {
            DB::statement("ALTER TABLE payroll_runs MODIFY status VARCHAR(255) NOT NULL DEFAULT 'draft'");
        } else {
            Schema::table('payroll_runs', function (Blueprint $table) {
                $table->string('status', 255)->default('draft')->change();
            });
        }
    }

    public function down(): void
    {
        if (! Schema::hasTable('payroll_runs')) {
            return;
        }

        Schema::table('payroll_runs', function (Blueprint $table) {
            foreach (['published_at', 'published_by', 'paid_at', 'paid_by'] as $column) {
                if (Schema::hasColumn('payroll_runs', $column)) {
                    $table->dropColumn($column);
                }
            }
        });
    }
};
