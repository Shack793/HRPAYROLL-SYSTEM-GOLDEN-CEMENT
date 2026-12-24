<?php

namespace App\Services;

use App\Models\LeaveApplication;
use App\Models\LeaveWorkflowSetting;
use App\Models\User;
use Illuminate\Support\Facades\Http;
use Illuminate\Support\Facades\Log;
use Throwable;

class LeaveWorkflowNotifier
{
    public function notify(
        LeaveApplication $application,
        array $recipients,
        string $status,
        ?LeaveWorkflowSetting $settings,
        string $templateName
    ): array {
        $failures = [];
        $application->loadMissing(['employee', 'leaveType']);
        $variables = [
            '{app_name}' => config('app.name'),
            '{employee_name}' => $application->employee?->name ?? __('Employee'),
            '{leave_type}' => $application->leaveType?->name ?? __('Leave'),
            '{start_date}' => $application->start_date->format('Y-m-d'),
            '{end_date}' => $application->end_date->format('Y-m-d'),
            '{total_days}' => (string) $application->total_days,
            '{reason}' => $application->reason,
            '{status}' => $status,
            '{approved_by}' => $application->approver?->name ?? __('Pending review'),
            '{approved_at}' => $application->approved_at?->format('Y-m-d H:i') ?? '',
            '{manager_comments}' => $application->manager_comments ?? '',
        ];
        $message = __('Leave request :status: :type, :start to :end (:days days).', [
            'status' => $status,
            'type' => $application->leaveType?->name ?? __('Leave'),
            'start' => $variables['{start_date}'],
            'end' => $variables['{end_date}'],
            'days' => $application->total_days,
        ]);

        foreach ($recipients as $recipient) {
            if (!$recipient instanceof User) {
                continue;
            }

            if ($settings?->email_notifications_enabled) {
                if (!$recipient->email) {
                    $failures[] = $recipient->name . ' (email: no address)';
                } else {
                    try {
                        app(EmailTemplateService::class)->sendTemplateEmailWithLanguage(
                            $templateName,
                            $variables,
                            $recipient->email,
                            $recipient->name,
                            $recipient->lang ?? 'en'
                        );
                    } catch (Throwable $exception) {
                        Log::warning('Leave email notification failed.', [
                            'leave_application_id' => $application->id,
                            'recipient_id' => $recipient->id,
                            'exception' => $exception->getMessage(),
                        ]);
                        $failures[] = $recipient->name . ' (email)';
                    }
                }
            }

            if ($settings?->sms_notifications_enabled) {
                $phone = $recipient->employee?->phone;
                if (!$phone) {
                    $failures[] = $recipient->name . ' (SMS: no phone number)';
                    continue;
                }

                try {
                    $this->sendSms($settings, $phone, $message);
                } catch (Throwable $exception) {
                    Log::warning('Leave SMS notification failed.', [
                        'leave_application_id' => $application->id,
                        'recipient_id' => $recipient->id,
                        'exception' => $exception->getMessage(),
                    ]);
                    $failures[] = $recipient->name . ' (SMS)';
                }
            }
        }

        return array_values(array_unique($failures));
    }

    private function sendSms(LeaveWorkflowSetting $settings, string $phone, string $message): void
    {
        $sid = $settings->twilio_account_sid;
        $token = $settings->twilio_auth_token;
        $from = $settings->twilio_from_number;

        if (!$sid || !$token || !$from) {
            throw new \RuntimeException('Twilio is enabled but its credentials are incomplete.');
        }

        Http::asForm()
            ->withBasicAuth($sid, $token)
            ->timeout(15)
            ->post("https://api.twilio.com/2010-04-01/Accounts/{$sid}/Messages.json", [
                'To' => $phone,
                'From' => $from,
                'Body' => $message,
            ])
            ->throw();
    }
}
