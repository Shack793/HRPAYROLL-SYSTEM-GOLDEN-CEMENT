<?php

namespace Database\Seeders;

use App\Models\EmailTemplate;
use App\Models\EmailTemplateLang;
use Illuminate\Database\Seeder;

class PayslipEmailTemplateSeeder extends Seeder
{
    public function run(): void
    {
        $template = EmailTemplate::firstOrCreate(
            ['name' => 'Payslip Generated'],
            ['from' => config('app.name')]
        );

        EmailTemplateLang::updateOrCreate(
            [
                'parent_id' => $template->id,
                'lang' => 'en',
            ],
            [
                'subject' => 'Your payslip {payslip_number} is ready',
                'content' => '<p>Hello <strong>{employee_name}</strong>,</p>'
                    . '<p>Your payslip for the period <strong>{pay_period_start}</strong> to <strong>{pay_period_end}</strong> has been generated.</p>'
                    . '<ul>'
                    . '<li><strong>Payslip No:</strong> {payslip_number}</li>'
                    . '<li><strong>Pay Date:</strong> {pay_date}</li>'
                    . '<li><strong>Net Pay:</strong> {net_pay}</li>'
                    . '</ul>'
                    . '<p>The payslip PDF is attached to this email. You can also download it from your employee portal.</p>'
                    . '<p>Best regards,<br>{company_name}</p>',
            ]
        );
    }
}
