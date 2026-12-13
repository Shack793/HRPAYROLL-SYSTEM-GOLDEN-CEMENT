<?php

namespace Database\Seeders;

use App\Models\HrType;
use App\Models\User;
use Illuminate\Database\Seeder;

class HrTypeSeeder extends Seeder
{
    public function run(): void
    {
        $companies = User::where('type', 'company')->get();

        if ($companies->isEmpty()) {
            $this->command->warn('No company users found. Please run DefaultCompanySeeder first.');
            return;
        }

        $defaults = [
            'assessment' => [
                ['name' => 'Technical Skills Assessment', 'description' => 'Evaluates role-specific technical knowledge and practical ability'],
                ['name' => 'Aptitude Test', 'description' => 'Measures problem-solving, reasoning, and learning ability'],
                ['name' => 'Personality Assessment', 'description' => 'Evaluates behavioral style, work preferences, and team fit'],
                ['name' => 'Interview Evaluation', 'description' => 'Structured scorecard completed after the interview'],
                ['name' => 'Practical Test', 'description' => 'Hands-on exercise relevant to the job role'],
            ],
            'warning' => [
                ['name' => 'Verbal Warning', 'description' => 'Documented informal warning for a first or minor incident'],
                ['name' => 'Written Warning', 'description' => 'Formal written warning for repeated or more serious issues'],
                ['name' => 'Final Warning', 'description' => 'Last warning before further disciplinary action'],
                ['name' => 'Performance Warning', 'description' => 'Warning related to sustained performance or productivity concerns'],
                ['name' => 'Attendance Warning', 'description' => 'Warning related to absenteeism or lateness'],
            ],
            'termination' => [
                ['name' => 'Voluntary Resignation', 'description' => 'Employee-initiated separation'],
                ['name' => 'Termination for Cause', 'description' => 'Separation due to policy violation or misconduct'],
                ['name' => 'Layoff', 'description' => 'Separation due to business or operational reasons'],
                ['name' => 'Contract End', 'description' => 'Separation when a fixed-term contract ends'],
                ['name' => 'Retirement', 'description' => 'Separation due to retirement'],
            ],
            'complaint' => [
                ['name' => 'Workplace Harassment', 'description' => 'Complaint involving harassment or intimidation'],
                ['name' => 'Discrimination', 'description' => 'Complaint involving unfair or discriminatory treatment'],
                ['name' => 'Safety Concern', 'description' => 'Complaint involving workplace safety or health hazards'],
                ['name' => 'Managerial Conduct', 'description' => 'Complaint about management behavior or decisions'],
                ['name' => 'General Complaint', 'description' => 'Other workplace grievance or concern'],
            ],
        ];

        foreach ($companies as $company) {
            foreach ($defaults as $category => $types) {
                foreach ($types as $type) {
                    if (HrType::where('category', $category)
                        ->where('name', $type['name'])
                        ->where('created_by', $company->id)
                        ->exists()) {
                        continue;
                    }

                    HrType::create([
                        'category' => $category,
                        'name' => $type['name'],
                        'description' => $type['description'],
                        'status' => 'active',
                        'created_by' => $company->id,
                    ]);
                }
            }
        }

        $this->command->info('HrType seeder completed successfully!');
    }
}
