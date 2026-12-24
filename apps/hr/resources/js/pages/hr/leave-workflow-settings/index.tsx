import { useState } from 'react';
import { router, usePage } from '@inertiajs/react';
import { PageTemplate } from '@/components/page-template';
import { toast } from '@/components/custom-toast';
import { useTranslation } from 'react-i18next';

export default function LeaveWorkflowSettings() {
  const { t } = useTranslation();
  const { settings, hrApprovers = [] } = usePage().props as any;
  const [values, setValues] = useState({
    hr_approver_ids: settings?.hr_approver_ids || [],
    email_notifications_enabled: settings?.email_notifications_enabled ?? true,
    sms_notifications_enabled: settings?.sms_notifications_enabled ?? false,
    twilio_account_sid: settings?.twilio_account_sid || '',
    twilio_auth_token: '',
    twilio_from_number: settings?.twilio_from_number || '',
  });
  const [saving, setSaving] = useState(false);

  const toggleApprover = (id: number) => {
    setValues((current) => ({
      ...current,
      hr_approver_ids: current.hr_approver_ids.includes(id)
        ? current.hr_approver_ids.filter((selected: number) => selected !== id)
        : [...current.hr_approver_ids, id],
    }));
  };

  const save = () => {
    setSaving(true);
    router.put(route('hr.leave-workflow-settings.update'), values, {
      preserveScroll: true,
      onSuccess: (page) => {
        const flash = (page.props as { flash?: { success?: string; error?: string } }).flash;
        if (flash?.success) toast.success(t(flash.success));
        else if (flash?.error) toast.error(t(flash.error));
      },
      onError: (errors) => toast.error(Object.values(errors).join(', ')),
      onFinish: () => setSaving(false),
    });
  };

  return (
    <PageTemplate
      title={t('Leave Workflow Settings')}
      description={t('Choose HR approvers and configure leave request notifications.')}
      url="/hr/leave-workflow-settings"
      breadcrumbs={[
        { title: t('Workforce Management'), href: '#' },
        { title: t('Leave Management'), href: route('hr.leave-applications.index') },
        { title: t('Workflow Settings') },
      ]}
    >
      <div className="mx-auto max-w-3xl space-y-6 p-4">
        <section className="rounded-lg border bg-card p-6 shadow-sm">
          <h2 className="text-lg font-semibold">{t('HR Final Approvers')}</h2>
          <p className="mt-1 text-sm text-muted-foreground">
            {t('After the department approver approves a request, any one selected HR approver may give the final decision.')}
          </p>
          <div className="mt-4 grid gap-3 sm:grid-cols-2">
            {hrApprovers.map((approver: any) => (
              <label key={approver.id} className="flex cursor-pointer items-start gap-3 rounded-md border p-3">
                <input
                  type="checkbox"
                  checked={values.hr_approver_ids.includes(approver.id)}
                  onChange={() => toggleApprover(approver.id)}
                  className="mt-1"
                />
                <span>
                  <span className="block font-medium">{approver.name}</span>
                  <span className="text-xs text-muted-foreground">{approver.email}</span>
                </span>
              </label>
            ))}
            {hrApprovers.length === 0 && (
              <p className="text-sm text-destructive">{t('No active users with leave-approval permission are available.')}</p>
            )}
          </div>
        </section>

        <section className="rounded-lg border bg-card p-6 shadow-sm">
          <h2 className="text-lg font-semibold">{t('Notifications')}</h2>
          <div className="mt-4 space-y-4">
            <label className="flex items-center gap-3">
              <input
                type="checkbox"
                checked={values.email_notifications_enabled}
                onChange={(event) => setValues({ ...values, email_notifications_enabled: event.target.checked })}
              />
              <span>{t('Send email alerts to employees and approvers')}</span>
            </label>
            <label className="flex items-center gap-3">
              <input
                type="checkbox"
                checked={values.sms_notifications_enabled}
                onChange={(event) => setValues({ ...values, sms_notifications_enabled: event.target.checked })}
              />
              <span>{t('Send SMS alerts using Twilio')}</span>
            </label>
            {values.sms_notifications_enabled && (
              <div className="grid gap-4 border-l-2 pl-4 sm:grid-cols-2">
                <label className="text-sm">
                  <span className="mb-1 block font-medium">{t('Twilio Account SID')}</span>
                  <input
                    value={values.twilio_account_sid}
                    onChange={(event) => setValues({ ...values, twilio_account_sid: event.target.value })}
                    className="w-full rounded-md border bg-background px-3 py-2"
                    autoComplete="off"
                  />
                </label>
                <label className="text-sm">
                  <span className="mb-1 block font-medium">{t('Twilio Auth Token')}</span>
                  <input
                    type="password"
                    value={values.twilio_auth_token}
                    onChange={(event) => setValues({ ...values, twilio_auth_token: event.target.value })}
                    placeholder={settings?.twilio_auth_token_configured ? t('Saved securely; leave blank to keep current token') : ''}
                    className="w-full rounded-md border bg-background px-3 py-2"
                    autoComplete="new-password"
                  />
                </label>
                <label className="text-sm sm:col-span-2">
                  <span className="mb-1 block font-medium">{t('Twilio Sender Number')}</span>
                  <input
                    value={values.twilio_from_number}
                    onChange={(event) => setValues({ ...values, twilio_from_number: event.target.value })}
                    className="w-full rounded-md border bg-background px-3 py-2"
                    placeholder="+15551234567"
                  />
                </label>
                <p className="text-xs text-muted-foreground sm:col-span-2">
                  {t('Employee mobile numbers are taken from their employee records. Use international format (E.164).')}
                </p>
              </div>
            )}
          </div>
        </section>

        <div className="flex justify-end">
          <button
            type="button"
            onClick={save}
            disabled={saving || hrApprovers.length === 0}
            className="rounded-md bg-primary px-5 py-2.5 font-medium text-primary-foreground disabled:opacity-50"
          >
            {saving ? t('Saving...') : t('Save Settings')}
          </button>
        </div>
      </div>
    </PageTemplate>
  );
}
