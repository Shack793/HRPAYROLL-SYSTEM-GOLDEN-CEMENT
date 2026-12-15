import { usePage } from '@inertiajs/react';
import { PageTemplate } from '@/components/page-template';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Progress } from '@/components/ui/progress';
import { useTranslation } from 'react-i18next';
import { BarChart2, CalendarDays, ClipboardList, Star, Target } from 'lucide-react';

const formatDate = (value?: string | null) => {
  if (!value) return '-';
  return window.appSettings?.formatDateTimeSimple(value, false) || value;
};

const statusClass = (status?: string | null) => {
  switch (status) {
    case 'completed':
      return 'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/40 dark:text-emerald-300';
    case 'in_progress':
      return 'bg-blue-50 text-blue-700 dark:bg-blue-950/40 dark:text-blue-300';
    case 'cancelled':
      return 'bg-red-50 text-red-700 dark:bg-red-950/40 dark:text-red-300';
    default:
      return 'bg-amber-50 text-amber-700 dark:bg-amber-950/40 dark:text-amber-300';
  }
};

export default function MyPerformance() {
  const { t } = useTranslation();
  const { goals = [], reviews = [] } = usePage().props as any;

  const activeGoals = goals.filter((goal: any) => goal.status !== 'completed').length;
  const completedGoals = goals.filter((goal: any) => goal.status === 'completed').length;
  const averageProgress = goals.length
    ? Math.round(goals.reduce((total: number, goal: any) => total + Number(goal.progress || 0), 0) / goals.length)
    : 0;

  const breadcrumbs = [
    { title: t('Dashboard'), href: route('dashboard') },
    { title: t('My Performance') },
  ];

  const summary = [
    { label: t('Active goals'), value: activeGoals, icon: Target, className: 'text-blue-600 bg-blue-50 dark:bg-blue-950/40' },
    { label: t('Completed'), value: completedGoals, icon: ClipboardList, className: 'text-emerald-600 bg-emerald-50 dark:bg-emerald-950/40' },
    { label: t('Average progress'), value: `${averageProgress}%`, icon: BarChart2, className: 'text-violet-600 bg-violet-50 dark:bg-violet-950/40' },
    { label: t('Reviews'), value: reviews.length, icon: Star, className: 'text-amber-600 bg-amber-50 dark:bg-amber-950/40' },
  ];

  return (
    <PageTemplate
      title={t('My Performance')}
      description={t('View your goals and performance reviews. Only HR officers and admins can change goal progress.')}
      url="/hr/my-performance"
      breadcrumbs={breadcrumbs}
    >
      <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        {summary.map((item) => (
          <Card key={item.label}>
            <CardContent className="flex items-center gap-3 p-4">
              <span className={`rounded-xl p-2.5 ${item.className}`}>
                <item.icon className="h-5 w-5" />
              </span>
              <div>
                <p className="text-xs text-muted-foreground">{item.label}</p>
                <p className="text-2xl font-semibold">{item.value}</p>
              </div>
            </CardContent>
          </Card>
        ))}
      </div>

      <Card>
        <CardHeader>
          <CardTitle className="flex items-center gap-2 text-base">
            <Target className="h-4 w-4" /> {t('My Goals')}
          </CardTitle>
        </CardHeader>
        <CardContent className="space-y-4">
          {goals.length === 0 && (
            <p className="py-6 text-center text-sm text-muted-foreground">{t('No goals assigned yet.')}</p>
          )}
          {goals.map((goal: any) => (
            <div key={goal.id} className="rounded-lg border p-4">
              <div className="flex flex-wrap items-start justify-between gap-2">
                <div>
                  <p className="font-medium">{goal.title}</p>
                  <p className="text-xs text-muted-foreground">
                    {goal.goal_type?.name || t('General')}
                    {' Â· '}
                    <CalendarDays className="mr-1 inline h-3 w-3" />
                    {formatDate(goal.start_date)} â€“ {formatDate(goal.end_date)}
                  </p>
                </div>
                <span className={`rounded-full px-2.5 py-1 text-xs font-medium capitalize ${statusClass(goal.status)}`}>
                  {t(String(goal.status || 'pending').replace(/_/g, ' '))}
                </span>
              </div>
              {goal.description && <p className="mt-2 text-sm text-muted-foreground">{goal.description}</p>}
              <div className="mt-3 space-y-1.5">
                <div className="flex items-center justify-between text-xs">
                  <span className="text-muted-foreground">
                    {t('Progress')} {goal.target ? `Â· ${t('Target')}: ${goal.target}` : ''}
                  </span>
                  <span className="font-medium">{Number(goal.progress || 0)}%</span>
                </div>
                <Progress value={Number(goal.progress || 0)} />
              </div>
            </div>
          ))}
        </CardContent>
      </Card>

      <Card>
        <CardHeader>
          <CardTitle className="flex items-center gap-2 text-base">
            <Star className="h-4 w-4" /> {t('My Reviews')}
          </CardTitle>
        </CardHeader>
        <CardContent className="space-y-4">
          {reviews.length === 0 && (
            <p className="py-6 text-center text-sm text-muted-foreground">{t('No performance reviews yet.')}</p>
          )}
          {reviews.map((review: any) => (
            <div key={review.id} className="rounded-lg border p-4">
              <div className="flex flex-wrap items-start justify-between gap-2">
                <div>
                  <p className="font-medium">
                    {review.review_cycle?.name || review.template?.name || t('Performance review')}
                  </p>
                  <p className="text-xs text-muted-foreground">
                    {formatDate(review.review_date)}
                    {review.reviewer?.name ? ` Â· ${t('Reviewer')}: ${review.reviewer.name}` : ''}
                  </p>
                </div>
                <div className="flex items-center gap-2">
                  {review.overall_rating !== null && review.overall_rating !== undefined && (
                    <span className="rounded-full bg-amber-50 px-2.5 py-1 text-xs font-medium text-amber-700 dark:bg-amber-950/40 dark:text-amber-300">
                      <Star className="mr-1 inline h-3 w-3" />
                      {Number(review.overall_rating).toFixed(1)} / 5
                    </span>
                  )}
                  <span className={`rounded-full px-2.5 py-1 text-xs font-medium capitalize ${statusClass(review.status)}`}>
                    {t(String(review.status || 'pending').replace(/_/g, ' '))}
                  </span>
                </div>
              </div>
              {review.comments && <p className="mt-2 whitespace-pre-line text-sm text-muted-foreground">{review.comments}</p>}
            </div>
          ))}
        </CardContent>
      </Card>
    </PageTemplate>
  );
}
