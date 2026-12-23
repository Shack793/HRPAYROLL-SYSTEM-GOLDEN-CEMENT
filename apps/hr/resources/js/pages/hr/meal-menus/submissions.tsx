import { router } from '@inertiajs/react';
import { useTranslation } from 'react-i18next';
import { CheckCircle2, ChefHat, Users, Utensils } from 'lucide-react';
import { PageTemplate } from '@/components/page-template';
import { Card, CardContent } from '@/components/ui/card';
import { Input } from '@/components/ui/input';
import { Pagination } from '@/components/ui/pagination';

type Submission = {
  id: number;
  employee_id: number;
  employee_name: string | null;
  employee_number: string | null;
  department: string | null;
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

export default function ChefMealSubmissions({
  submissions,
  menuCounts = [],
  noneCount = 0,
  date,
}: {
  submissions: PaginatedSubmissions;
  menuCounts: Array<{ name: string; count: number }>;
  noneCount: number;
  date: string;
}) {
  const { t } = useTranslation();

  const changeDate = (nextDate: string) => {
    if (nextDate) router.get(route('hr.chef.meal-submissions.index'), { date: nextDate }, { preserveState: true, preserveScroll: true });
  };

  const changePage = (url: string) => {
    router.get(url, {}, { preserveState: true, preserveScroll: true });
  };

  return (
    <PageTemplate
      title={t('Chef Submissions')}
      description={t('Daily employee meal choices for the reusable menu catalog.')}
      url="/hr/chef/meal-submissions"
      breadcrumbs={[
        { title: t('Dashboard'), href: route('dashboard') },
        { title: t('Chef Submissions') },
      ]}
    >
      <div className="mb-5 flex flex-wrap items-end justify-between gap-3">
        <div className="space-y-1">
          <label htmlFor="submission-date" className="text-sm font-medium">{t('Service date')}</label>
          <Input id="submission-date" type="date" value={date} onChange={(event) => changeDate(event.target.value)} className="w-48" />
        </div>
        <div className="text-sm text-muted-foreground">
          {t('Employees with a response')}: <span className="font-semibold text-foreground">{submissions.total}</span>
        </div>
      </div>

      <div className="mb-5 grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
        {menuCounts.map((menu) => (
          <Card key={menu.name} className="border-emerald-200 dark:border-emerald-900/50">
            <CardContent className="flex items-center gap-3 p-4">
              <div className="rounded-xl bg-emerald-100 p-2.5 text-emerald-700 dark:bg-emerald-950 dark:text-emerald-300">
                <Utensils className="h-5 w-5" />
              </div>
              <div className="min-w-0">
                <p className="truncate text-sm font-medium">{menu.name}</p>
                <p className="text-xl font-bold">{menu.count}</p>
              </div>
            </CardContent>
          </Card>
        ))}
        <Card className="border-slate-200 dark:border-slate-800">
          <CardContent className="flex items-center gap-3 p-4">
            <div className="rounded-xl bg-slate-100 p-2.5 text-slate-600 dark:bg-slate-900 dark:text-slate-300">
              <CheckCircle2 className="h-5 w-5" />
            </div>
            <div>
              <p className="text-sm font-medium">{t('None selected')}</p>
              <p className="text-xl font-bold">{noneCount}</p>
            </div>
          </CardContent>
        </Card>
      </div>

      <div className="overflow-hidden rounded-xl border bg-card shadow-sm">
        <div className="flex items-center gap-2 border-b px-4 py-3">
          <ChefHat className="h-5 w-5 text-emerald-700 dark:text-emerald-300" />
          <h2 className="font-semibold">{t('Employee responses')}</h2>
        </div>
        <div className="overflow-x-auto">
          <table className="w-full text-left text-sm">
            <thead className="border-b bg-muted/40 text-xs uppercase text-muted-foreground">
              <tr>
                <th className="px-4 py-3">{t('Employee')}</th>
                <th className="px-4 py-3">{t('Department')}</th>
                <th className="px-4 py-3">{t('Selection')}</th>
                <th className="px-4 py-3">{t('Submitted')}</th>
              </tr>
            </thead>
            <tbody className="divide-y">
              {submissions.data.length === 0 ? (
                <tr>
                  <td colSpan={4} className="px-4 py-12 text-center text-muted-foreground">
                    <Users className="mx-auto mb-2 h-8 w-8 opacity-40" />
                    {t('No meal choices have been submitted for this date.')}
                  </td>
                </tr>
              ) : submissions.data.map((submission) => (
                <tr key={submission.id} className="hover:bg-muted/30">
                  <td className="px-4 py-3">
                    <p className="font-medium">{submission.employee_name || t('Employee')}</p>
                    <p className="text-xs text-muted-foreground">{submission.employee_number || `#${submission.employee_id}`}</p>
                  </td>
                  <td className="px-4 py-3">{submission.department || '-'}</td>
                  <td className="px-4 py-3">
                    <span className={`inline-flex rounded-full px-2.5 py-1 text-xs font-medium ${
                      submission.selection_type === 'none'
                        ? 'bg-slate-100 text-slate-700 dark:bg-slate-900 dark:text-slate-300'
                        : 'bg-emerald-50 text-emerald-800 dark:bg-emerald-950/40 dark:text-emerald-300'
                    }`}>
                      {submission.selection_type === 'none' ? t('None') : submission.menu_name || t('Menu unavailable')}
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
          entityName={t('responses')}
          onPageChange={changePage}
          currentPerPage={submissions.per_page.toString()}
          onPerPageChange={(perPage) => router.get(
            route('hr.chef.meal-submissions.index'),
            { date, per_page: perPage },
            { preserveState: true, preserveScroll: true },
          )}
        />
      </div>
    </PageTemplate>
  );
}
