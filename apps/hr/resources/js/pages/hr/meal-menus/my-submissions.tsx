import { Link, router } from '@inertiajs/react';
import { useTranslation } from 'react-i18next';
import { CalendarDays, ClipboardList, Utensils } from 'lucide-react';
import { PageTemplate } from '@/components/page-template';
import { Card, CardContent } from '@/components/ui/card';
import { Button } from '@/components/ui/button';
import { Pagination } from '@/components/ui/pagination';

type Submission = {
  id: number;
  service_date: string | null;
  selection_type: 'menu' | 'none';
  menu_name: string | null;
  selected_at: string | null;
};

type PaginatedSubmissions = {
  data: Submission[];
  from: number | null;
  to: number | null;
  total: number;
  links: Array<{ url: string | null; label: string; active: boolean }>;
  per_page: number;
};

type ScheduledDay = {
  date: string;
  menus: string[];
};

export default function MyMealSubmissions({
  submissions,
  today,
  scheduledMenus = [],
}: {
  submissions: PaginatedSubmissions;
  today: Submission | null;
  scheduledMenus?: ScheduledDay[];
}) {
  const { t } = useTranslation();
  const choiceLabel = (submission: Submission) =>
    submission.selection_type === 'none' ? t('None') : submission.menu_name || t('Menu unavailable');

  return (
    <PageTemplate
      title={t('My Submissions')}
      description={t('Your lunch choices.')}
      url="/hr/my-meal-submissions"
      breadcrumbs={[
        { title: t('Dashboard'), href: route('dashboard') },
        { title: t('My Submissions') },
      ]}
    >
      <Card className="mb-5 border-emerald-200 shadow-sm dark:border-emerald-900/50">
        <CardContent className="flex flex-col gap-4 p-5 sm:flex-row sm:items-center sm:justify-between">
          <div className="flex items-center gap-3">
            <div className="rounded-xl bg-emerald-100 p-3 dark:bg-emerald-900/40">
              <Utensils className="h-5 w-5 text-emerald-700 dark:text-emerald-300" />
            </div>
            <div>
              <p className="font-semibold">{t("Today's lunch")}</p>
              <p className="text-sm text-muted-foreground">
                {today
                  ? today.selection_type === 'none'
                    ? t("You selected none of today's menus.")
                    : t('Your selection: {{menu}}', { menu: today.menu_name || t('Selected menu') })
                  : t('Not chosen yet.')}
              </p>
            </div>
          </div>
          <Button asChild variant="outline">
            <Link href={route('hr.my-attendance', { meal: 'menu' }) + '#todays-lunch'}>
              {today ? t('Change selection') : t('View meal menu')}
            </Link>
          </Button>
        </CardContent>
      </Card>

      <div className="mb-5 overflow-hidden rounded-xl border bg-card shadow-sm">
        <div className="flex items-center gap-2 border-b px-4 py-3">
          <CalendarDays className="h-5 w-5 text-emerald-700 dark:text-emerald-300" />
          <h2 className="font-semibold">{t('Scheduled menus')}</h2>
        </div>
        <div className="overflow-x-auto">
          <table className="w-full text-left text-sm">
            <thead className="border-b bg-muted/40 text-xs uppercase text-muted-foreground">
              <tr>
                <th className="px-4 py-3">{t('Date')}</th>
                <th className="px-4 py-3">{t('Scheduled menus')}</th>
              </tr>
            </thead>
            <tbody className="divide-y">
              {scheduledMenus.length === 0 ? (
                <tr>
                  <td colSpan={2} className="px-4 py-8 text-center text-muted-foreground">
                    {t('No menus have been scheduled yet.')}
                  </td>
                </tr>
              ) : scheduledMenus.map((day) => (
                <tr key={day.date} className="hover:bg-muted/30">
                  <td className="whitespace-nowrap px-4 py-3 font-medium">{day.date}</td>
                  <td className="px-4 py-3">
                    <div className="flex flex-wrap gap-1.5">
                      {day.menus.length === 0 ? (
                        <span className="text-muted-foreground">{t('No active menus')}</span>
                      ) : day.menus.map((menu) => (
                        <span
                          key={`${day.date}-${menu}`}
                          className="inline-flex rounded-full bg-emerald-50 px-2.5 py-1 text-xs font-medium text-emerald-800 dark:bg-emerald-950/40 dark:text-emerald-300"
                        >
                          {menu}
                        </span>
                      ))}
                    </div>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </div>

      <div className="overflow-hidden rounded-xl border bg-card shadow-sm">
        <div className="flex items-center gap-2 border-b px-4 py-3">
          <ClipboardList className="h-5 w-5 text-emerald-700 dark:text-emerald-300" />
          <h2 className="font-semibold">{t('My lunch choices')}</h2>
        </div>
        <div className="overflow-x-auto">
          <table className="w-full text-left text-sm">
            <thead className="border-b bg-muted/40 text-xs uppercase text-muted-foreground">
              <tr>
                <th className="px-4 py-3">{t('Date')}</th>
                <th className="px-4 py-3">{t('Selection')}</th>
                <th className="px-4 py-3">{t('Submitted')}</th>
              </tr>
            </thead>
            <tbody className="divide-y">
              {submissions.data.length === 0 ? (
                <tr>
                  <td colSpan={3} className="px-4 py-12 text-center text-muted-foreground">
                    <ClipboardList className="mx-auto mb-2 h-8 w-8 opacity-40" />
                    {t("You haven't chosen a lunch yet.")}
                  </td>
                </tr>
              ) : submissions.data.map((submission) => (
                <tr key={submission.id} className="hover:bg-muted/30">
                  <td className="whitespace-nowrap px-4 py-3 font-medium">{submission.service_date || '-'}</td>
                  <td className="px-4 py-3">
                    <span className={`inline-flex rounded-full px-2.5 py-1 text-xs font-medium ${
                      submission.selection_type === 'none'
                        ? 'bg-slate-100 text-slate-700 dark:bg-slate-900 dark:text-slate-300'
                        : 'bg-emerald-50 text-emerald-800 dark:bg-emerald-950/40 dark:text-emerald-300'
                    }`}>
                      {choiceLabel(submission)}
                    </span>
                  </td>
                  <td className="whitespace-nowrap px-4 py-3">{submission.selected_at || '-'}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        <Pagination
          from={submissions.from || 0}
          to={submissions.to || 0}
          total={submissions.total}
          links={submissions.links}
          entityName={t('choices')}
          onPageChange={(url) => router.get(url, {}, { preserveState: true, preserveScroll: true })}
          currentPerPage={submissions.per_page.toString()}
          onPerPageChange={(perPage) => router.get(
            route('hr.my-meal-submissions.index'),
            { per_page: perPage },
            { preserveState: true, preserveScroll: true },
          )}
        />
      </div>
    </PageTemplate>
  );
}
