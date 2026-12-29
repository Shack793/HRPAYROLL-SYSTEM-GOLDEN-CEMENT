// pages/hr/payroll-runs/show.tsx
import { PageTemplate, type PageAction } from '@/components/page-template';
import { usePage, router } from '@inertiajs/react';
import { AlertTriangle, ArrowLeft, Download, Users, DollarSign, Calendar, TrendingDown, TrendingUp, Clock, ChevronDown, ChevronUp, Trash2, FileText, RotateCcw, X, CheckCircle, XCircle, Send, Wallet, Play } from 'lucide-react';
import { useTranslation } from 'react-i18next';
import { toast } from '@/components/custom-toast';
import { CrudDeleteModal } from '@/components/CrudDeleteModal';
import { useState, useEffect } from 'react';
import { useBrand } from '@/contexts/BrandContext';
import { THEME_COLORS } from '@/hooks/use-appearance';
import AvatarImg from '@/components/avatar-img';

export default function PayrollRunShow() {
  const { t } = useTranslation();
  const { payrollRun, auth, eligibleEmployees = [] } = usePage().props as any;
  const permissions = auth?.permissions || [];
  const [selectedEmployeeIds, setSelectedEmployeeIds] = useState<Array<string | number>>([]);
  const [isProcessing, setIsProcessing] = useState(false);
  const [isPublishing, setIsPublishing] = useState(false);
  const [isMarkingPaid, setIsMarkingPaid] = useState(false);

  useEffect(() => {
    setSelectedEmployeeIds(eligibleEmployees.map((employee: any) => employee.id));
  }, [eligibleEmployees]);
  const [isDeleteModalOpen, setIsDeleteModalOpen] = useState(false);
  const [currentEntry, setCurrentEntry] = useState<any>(null);
  const [expandedEntry, setExpandedEntry] = useState<number | null>(null);
  const [isReverseModalOpen, setIsReverseModalOpen] = useState(false);
  const [reversalReason, setReversalReason] = useState('');
  const [isReversing, setIsReversing] = useState(false);
  const [decisionState, setDecisionState] = useState<{ action: 'approval' | 'reversal'; status: 'approved' | 'rejected' } | null>(null);
  const [decisionComments, setDecisionComments] = useState('');
  const [isDeciding, setIsDeciding] = useState(false);

  const { themeColor, customColor } = useBrand();
  const primaryColor = themeColor === 'custom' ? customColor : THEME_COLORS[themeColor as keyof typeof THEME_COLORS] ?? '#10b77f';

  const breadcrumbs = [
    { title: t('Dashboard'), href: route('dashboard') },
    { title: t('Payroll Management') },
    { title: t('Payroll Runs'), href: route('hr.payroll-runs.index') },
    { title: payrollRun.title }
  ];

  const pageActions: PageAction[] = [
    {
      label: t('Back'),
      icon: <ArrowLeft className="h-4 w-4 mr-2" />,
      variant: 'outline',
      onClick: () => router.get(route('hr.payroll-runs.index'))
    }
  ];

  if (payrollRun.can_publish) {
    pageActions.unshift({
      label: isPublishing ? t('Publishing...') : t('Publish Payroll'),
      icon: <Send className="h-4 w-4 mr-2" />,
      variant: 'default',
      onClick: () => handlePublishPayroll()
    });
  }

  if (payrollRun.can_mark_paid) {
    pageActions.unshift({
      label: isMarkingPaid ? t('Saving...') : t('Mark as Paid'),
      icon: <Wallet className="h-4 w-4 mr-2" />,
      variant: 'default',
      onClick: () => handleMarkPaid()
    });
  }

  if (['completed', 'published', 'paid'].includes(payrollRun.status) && permissions.includes('create-payslips')) {
    pageActions.unshift({
      label: t('Generate Payslips'),
      icon: <Download className="h-4 w-4 mr-2" />,
      variant: 'outline',
      onClick: () => handleGeneratePayslips()
    });
  }

  if (['completed', 'processing', 'published'].includes(payrollRun.status) && permissions.includes('reverse-payroll-runs') && !payrollRun.has_pending_reversal) {
    pageActions.unshift({
      label: t('Reverse Payroll'),
      icon: <RotateCcw className="h-4 w-4 mr-2" />,
      variant: 'outline',
      onClick: () => setIsReverseModalOpen(true)
    });
  }

  const handleGeneratePayslips = () => {
    toast.loading(t('Generating payslips...'));
    router.post(route('hr.payslips.bulk-generate'), { payroll_run_id: payrollRun.id }, {
      onSuccess: (page) => {
        toast.dismiss();
        if (page.props.flash.success) {
          toast.success(t(page.props.flash.success));
          setTimeout(() => router.get(route('hr.payslips.index')), 1000);
        } else if (page.props.flash.error) {
          toast.error(t(page.props.flash.error));
        }
      },
      onError: (errors) => {
        toast.dismiss();
        toast.error(typeof errors === 'string' ? errors : t('Failed to generate payslips'));
      }
    });
  };

  const handleProcessPayroll = () => {
    if (selectedEmployeeIds.length === 0) {
      toast.error(t('Select at least one employee before running payroll.'));
      return;
    }

    setIsProcessing(true);
    toast.loading(t('Processing payroll...'));
    router.post(route('hr.payroll-runs.process', payrollRun.id), { employee_ids: selectedEmployeeIds }, {
      onSuccess: (page) => {
        setIsProcessing(false);
        toast.dismiss();
        if (page.props.flash.success) toast.success(t(page.props.flash.success));
        else if (page.props.flash.error) toast.error(t(page.props.flash.error));
      },
      onError: (errors) => {
        setIsProcessing(false);
        toast.dismiss();
        toast.error(typeof errors === 'string' ? t(errors) : Object.values(errors).join(', '));
      }
    });
  };

  const handlePublishPayroll = () => {
    setIsPublishing(true);
    toast.loading(t('Publishing payroll...'));
    router.post(route('hr.payroll-runs.publish', payrollRun.id), {}, {
      onSuccess: (page) => {
        setIsPublishing(false);
        toast.dismiss();
        if (page.props.flash.success) toast.success(t(page.props.flash.success));
        else if (page.props.flash.error) toast.error(t(page.props.flash.error));
      },
      onError: (errors) => {
        setIsPublishing(false);
        toast.dismiss();
        toast.error(typeof errors === 'string' ? t(errors) : Object.values(errors).join(', '));
      }
    });
  };

  const handleMarkPaid = () => {
    setIsMarkingPaid(true);
    toast.loading(t('Marking payroll as paid...'));
    router.post(route('hr.payroll-runs.mark-paid'), { payroll_run_ids: [payrollRun.id] }, {
      onSuccess: (page) => {
        setIsMarkingPaid(false);
        toast.dismiss();
        if (page.props.flash.success) toast.success(t(page.props.flash.success));
        else if (page.props.flash.error) toast.error(t(page.props.flash.error));
      },
      onError: (errors) => {
        setIsMarkingPaid(false);
        toast.dismiss();
        toast.error(typeof errors === 'string' ? t(errors) : Object.values(errors).join(', '));
      }
    });
  };

  const handleReversePayroll = () => {
    if (!reversalReason.trim()) {
      toast.error(t('Please provide a reason for reversing this payroll run.'));
      return;
    }

    setIsReversing(true);
    toast.loading(t('Submitting reversal request...'));
    router.post(route('hr.payroll-runs.reverse', payrollRun.id), {
      reversal_reason: reversalReason
    }, {
      onSuccess: (page) => {
        setIsReversing(false);
        toast.dismiss();
        if (page.props.flash.success) {
          toast.success(t(page.props.flash.success));
          setIsReverseModalOpen(false);
          setReversalReason('');
        } else if (page.props.flash.error) {
          toast.error(t(page.props.flash.error));
        }
      },
      onError: (errors) => {
        setIsReversing(false);
        toast.dismiss();
        toast.error(typeof errors === 'string' ? t(errors) : t('Failed to reverse payroll run'));
      }
    });
  };

  const openDecision = (action: 'approval' | 'reversal', status: 'approved' | 'rejected') => {
    setDecisionState({ action, status });
    setDecisionComments('');
  };

  const handleDecisionSubmit = () => {
    if (!decisionState) return;
    setIsDeciding(true);
    const endpoint = decisionState.action === 'approval'
      ? route('hr.payroll-runs.approval', payrollRun.id)
      : route('hr.payroll-runs.reversal-approval', payrollRun.id);
    router.post(endpoint, {
      status: decisionState.status,
      manager_comments: decisionComments || undefined,
    }, {
      onSuccess: (page) => {
        setIsDeciding(false);
        setDecisionState(null);
        setDecisionComments('');
        if (page.props.flash.success) toast.success(t(page.props.flash.success));
        else if (page.props.flash.error) toast.error(t(page.props.flash.error));
      },
      onError: (errors) => {
        setIsDeciding(false);
        toast.error(typeof errors === 'string' ? t(errors) : Object.values(errors).join(', '));
      }
    });
  };

  const handleDeleteEntry = (entry: any) => {
    setCurrentEntry(entry);
    setIsDeleteModalOpen(true);
  };

  const handleDeleteConfirm = () => {
    toast.loading(t('Deleting payroll entry...'));
    router.delete(route('hr.payroll-entries.destroy', currentEntry.id), {
      onSuccess: (page) => {
        setIsDeleteModalOpen(false);
        toast.dismiss();
        if (page.props.flash.success) toast.success(t(page.props.flash.success));
        else if (page.props.flash.error) toast.error(t(page.props.flash.error));
      },
      onError: (errors) => {
        toast.dismiss();
        toast.error(typeof errors === 'string' ? t(errors) : t('Failed to delete payroll entry'));
      }
    });
  };

  const statusConfig: Record<string, { label: string; className: string }> = {
    draft:      { label: t('Draft'),      className: 'bg-muted text-foreground border border-border' },
    processing: { label: t('Processing'), className: 'bg-yellow-100 text-yellow-700 border border-yellow-300' },
    completed:  { label: t('Completed'),  className: 'bg-green-100 text-green-700 border border-green-300' },
    published:  { label: t('Published'),  className: 'bg-blue-100 text-blue-700 border border-blue-300' },
    paid:       { label: t('Paid'),       className: 'bg-emerald-100 text-emerald-700 border border-emerald-300' },
    cancelled:  { label: t('Cancelled'),  className: 'bg-red-100 text-red-700 border border-red-300' },
  };

  const status = statusConfig[payrollRun.status] || statusConfig.draft;

  const freqLabel = payrollRun.payroll_frequency === 'weekly'
    ? t('Weekly') : payrollRun.payroll_frequency === 'biweekly'
    ? t('Bi-Weekly') : t('Monthly');

  const entries = payrollRun.payroll_entries || [];
  const approvalSteps = payrollRun.approval_steps_payload || [];
  const reversalSteps = payrollRun.reversal_steps_payload || [];
  const workflowStepClass = (stepStatus: string) => {
    const classes: Record<string, string> = {
      pending: 'bg-yellow-50 text-yellow-700 ring-yellow-600/20',
      waiting: 'bg-muted text-muted-foreground ring-border',
      approved: 'bg-green-50 text-green-700 ring-green-600/20',
      rejected: 'bg-red-50 text-red-700 ring-red-600/20',
      skipped: 'bg-muted text-muted-foreground ring-border',
    };
    return classes[stepStatus] || classes.waiting;
  };



  return (
    <PageTemplate
      title={payrollRun.title}
      description={t("Payroll entries, earnings, and deductions for this run.")}
      url={`/hr/payroll-runs/${payrollRun.id}`}
      actions={pageActions}
      breadcrumbs={breadcrumbs}
      noPadding
    >
      <div className="p-6 space-y-6">

        {/* ===== SUMMARY CARDS ===== */}
        <div className="grid grid-cols-2 lg:grid-cols-4 gap-4">
          <div className="relative bg-card dark:bg-muted rounded-xl border border-border dark:border-border p-5 overflow-hidden shadow-sm hover:shadow-md transition-shadow duration-200">
            <div className="absolute top-0 right-0 w-24 h-24 bg-muted dark:bg-muted/40 rounded-bl-full" />
            <div className="relative flex items-start justify-between">
              <div>
                <p className="text-sm font-medium text-muted-foreground dark:text-muted-foreground mb-1">{t('Total Employees')}</p>
                <p className="text-2xl font-bold text-foreground dark:text-white">{payrollRun.employee_count}</p>
                <div className="flex items-center gap-1.5 mt-2">
                  <span className="text-xs text-muted-foreground dark:text-muted-foreground font-medium">{t('In this run')}</span>
                </div>
              </div>
              <div className="relative z-10 p-3 bg-muted dark:bg-muted rounded-xl">
                <Users className="h-7 w-7 text-muted-foreground dark:text-muted-foreground" />
              </div>
            </div>
          </div>
          <div className="relative bg-card dark:bg-muted rounded-xl border border-border dark:border-border p-5 overflow-hidden shadow-sm hover:shadow-md transition-shadow duration-200">
            <div className="absolute top-0 right-0 w-24 h-24 bg-green-50 dark:bg-green-900/20 rounded-bl-full" />
            <div className="relative flex items-start justify-between">
              <div>
                <p className="text-sm font-medium text-muted-foreground dark:text-muted-foreground mb-1">{t('Gross Pay')}</p>
                <p className="text-2xl font-bold text-foreground dark:text-white">{window.appSettings?.formatCurrency(payrollRun.total_gross_pay)}</p>
                <div className="flex items-center gap-1.5 mt-2">
                  <span className="text-xs text-green-600 dark:text-green-400 font-medium">{t('Before deductions')}</span>
                </div>
              </div>
              <div className="relative z-10 p-3 bg-green-100 dark:bg-green-900/40 rounded-xl">
                <TrendingUp className="h-7 w-7 text-green-600 dark:text-green-400" />
              </div>
            </div>
          </div>
          <div className="relative bg-card dark:bg-muted rounded-xl border border-border dark:border-border p-5 overflow-hidden shadow-sm hover:shadow-md transition-shadow duration-200">
            <div className="absolute top-0 right-0 w-24 h-24 bg-red-50 dark:bg-red-900/20 rounded-bl-full" />
            <div className="relative flex items-start justify-between">
              <div>
                <p className="text-sm font-medium text-muted-foreground dark:text-muted-foreground mb-1">{t('Total Deductions')}</p>
                <p className="text-2xl font-bold text-foreground dark:text-white">{window.appSettings?.formatCurrency(payrollRun.total_deductions)}</p>
                <div className="flex items-center gap-1.5 mt-2">
                  <span className="text-xs text-red-600 dark:text-red-400 font-medium">{t('Withheld amount')}</span>
                </div>
              </div>
              <div className="relative z-10 p-3 bg-red-100 dark:bg-red-900/40 rounded-xl">
                <TrendingDown className="h-7 w-7 text-red-600 dark:text-red-400" />
              </div>
            </div>
          </div>
          <div className="relative bg-card dark:bg-muted rounded-xl border border-border dark:border-border p-5 overflow-hidden shadow-sm hover:shadow-md transition-shadow duration-200">
            <div className="absolute top-0 right-0 w-24 h-24 bg-blue-50 dark:bg-blue-900/20 rounded-bl-full" />
            <div className="relative flex items-start justify-between">
              <div>
                <p className="text-sm font-medium text-muted-foreground dark:text-muted-foreground mb-1">{t('Net Pay')}</p>
                <p className="text-2xl font-bold text-foreground dark:text-white">{window.appSettings?.formatCurrency(payrollRun.total_net_pay)}</p>
                <div className="flex items-center gap-1.5 mt-2">
                  <span className="text-xs text-blue-600 dark:text-blue-400 font-medium">{t('Take-home amount')}</span>
                </div>
              </div>
              <div className="relative z-10 p-3 bg-blue-100 dark:bg-blue-900/40 rounded-xl">
                <DollarSign className="h-7 w-7 text-blue-600 dark:text-blue-400" />
              </div>
            </div>
          </div>
        </div>

        {/* ===== INFO BAR ===== */}
        <div className="bg-card dark:bg-card rounded-xl border border-border dark:border-border p-5 flex flex-wrap items-center justify-between gap-4" style={{ borderLeftColor: primaryColor, borderLeftWidth: '4px' }}>
          <div className="flex flex-wrap items-center gap-6">
            <div className="flex items-center gap-2 text-sm text-muted-foreground dark:text-muted-foreground">
              <Calendar className="h-4 w-4 text-muted-foreground" />
              <span className="font-medium text-foreground dark:text-foreground">{t('Pay Period')}:</span>
              <span>
                {window.appSettings?.formatDateTimeSimple(payrollRun.pay_period_start, false) || new Date(payrollRun.pay_period_start).toLocaleDateString()}
                {' → '}
                {window.appSettings?.formatDateTimeSimple(payrollRun.pay_period_end, false) || new Date(payrollRun.pay_period_end).toLocaleDateString()}
              </span>
            </div>
            <div className="flex items-center gap-2 text-sm text-muted-foreground dark:text-muted-foreground">
              <Clock className="h-4 w-4 text-muted-foreground" />
              <span className="font-medium text-foreground dark:text-foreground">{t('Pay Date')}:</span>
              <span>{window.appSettings?.formatDateTimeSimple(payrollRun.pay_date, false) || new Date(payrollRun.pay_date).toLocaleDateString()}</span>
            </div>
            <span className="inline-flex items-center rounded-full px-3 py-1 text-xs font-semibold border" style={{ backgroundColor: `${primaryColor}15`, color: primaryColor, borderColor: `${primaryColor}40` }}>
              {freqLabel}
            </span>
          </div>
          <div className="flex flex-wrap items-center gap-3">
            {payrollRun.published_at && (
              <span className="text-xs text-muted-foreground">
                {t('Published')}: {window.appSettings?.formatDateTimeSimple(payrollRun.published_at) || new Date(payrollRun.published_at).toLocaleString()}
              </span>
            )}
            {payrollRun.paid_at && (
              <span className="text-xs text-emerald-700 dark:text-emerald-400 font-medium">
                {t('Paid')}: {window.appSettings?.formatDateTimeSimple(payrollRun.paid_at) || new Date(payrollRun.paid_at).toLocaleString()}
              </span>
            )}
            <span className={`inline-flex items-center rounded-full px-3 py-1 text-xs font-semibold ${status.className}`}>
              {status.label}
            </span>
          </div>
        </div>


        {/* ===== APPROVAL WORKFLOW ===== */}
        {(approvalSteps.length > 0 || reversalSteps.length > 0) && (
          <div className="bg-card dark:bg-card rounded-xl border border-border dark:border-border p-5 space-y-4">
            <div className="flex items-center justify-between gap-4">
              <div>
                <h3 className="text-base font-semibold text-foreground dark:text-foreground">{t('Approval Workflow')}</h3>
                <p className="text-xs text-muted-foreground dark:text-muted-foreground mt-0.5">
                  {t('Department Manager approval is required before HR final approval.')}
                </p>
              </div>
              {payrollRun.current_approval_stage && (
                <span className="inline-flex items-center rounded-full bg-blue-50 px-3 py-1 text-xs font-semibold text-blue-700 ring-1 ring-inset ring-blue-600/20">
                  {payrollRun.current_approval_stage === 'department' ? t('Pending Department Approval') : t('Pending HR Approval')}
                </span>
              )}
            </div>

            {approvalSteps.length > 0 && (
              <div className="space-y-2">
                <p className="text-xs font-semibold uppercase tracking-wide text-muted-foreground">{t('Payroll Processing Approval')}</p>
                <div className="divide-y divide-border rounded-lg border border-border">
                  {approvalSteps.map((step: any) => (
                    <div key={step.id} className="flex flex-wrap items-center justify-between gap-2 px-3 py-2 text-sm">
                      <div className="flex flex-wrap items-center gap-2">
                        <span className="font-medium text-foreground dark:text-foreground">{step.approver || '-'}</span>
                        <span className="text-xs text-muted-foreground">
                          {step.stage === 'department' ? `${t('Department')}: ${step.department || '-'}` : t('HR Approval')}
                        </span>
                      </div>
                      <div className="flex items-center gap-2">
                        {step.comments && <span className="text-xs text-muted-foreground">{step.comments}</span>}
                        <span className={`inline-flex items-center rounded-md px-2 py-0.5 text-xs font-medium ring-1 ring-inset ${workflowStepClass(step.status)}`}>
                          {t(step.status.charAt(0).toUpperCase() + step.status.slice(1))}
                        </span>
                      </div>
                    </div>
                  ))}
                </div>
                {payrollRun.status === 'processing' && (payrollRun.can_decide_approval_approve || payrollRun.can_decide_approval_reject) && (
                  <div className="flex items-center justify-end gap-2">
                    {payrollRun.can_decide_approval_reject && (
                      <button
                        type="button"
                        onClick={() => openDecision('approval', 'rejected')}
                        className="inline-flex items-center gap-1.5 rounded-md border border-red-200 bg-red-50 px-3 py-1.5 text-sm font-medium text-red-700 hover:bg-red-100"
                      >
                        <XCircle className="h-4 w-4" /> {t('Reject')}
                      </button>
                    )}
                    {payrollRun.can_decide_approval_approve && (
                      <button
                        type="button"
                        onClick={() => openDecision('approval', 'approved')}
                        className="inline-flex items-center gap-1.5 rounded-md bg-green-600 px-3 py-1.5 text-sm font-medium text-white hover:bg-green-700"
                      >
                        <CheckCircle className="h-4 w-4" /> {t('Approve')}
                      </button>
                    )}
                  </div>
                )}
              </div>
            )}

            {reversalSteps.length > 0 && (
              <div className="space-y-2">
                <p className="text-xs font-semibold uppercase tracking-wide text-muted-foreground">{t('Payroll Reversal Request')}</p>
                {reversalSteps.find((step: any) => step.request_note)?.request_note && (
                  <div className="rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-sm text-amber-800">
                    <span className="font-medium">{t('Reason')}: </span>
                    {reversalSteps.find((step: any) => step.request_note).request_note}
                  </div>
                )}
                <div className="divide-y divide-border rounded-lg border border-border">
                  {reversalSteps.map((step: any) => (
                    <div key={step.id} className="flex flex-wrap items-center justify-between gap-2 px-3 py-2 text-sm">
                      <div className="flex flex-wrap items-center gap-2">
                        <span className="font-medium text-foreground dark:text-foreground">{step.approver || '-'}</span>
                        <span className="text-xs text-muted-foreground">
                          {step.stage === 'department' ? `${t('Department')}: ${step.department || '-'}` : t('HR Approval')}
                        </span>
                      </div>
                      <div className="flex items-center gap-2">
                        {step.comments && <span className="text-xs text-muted-foreground">{step.comments}</span>}
                        <span className={`inline-flex items-center rounded-md px-2 py-0.5 text-xs font-medium ring-1 ring-inset ${workflowStepClass(step.status)}`}>
                          {t(step.status.charAt(0).toUpperCase() + step.status.slice(1))}
                        </span>
                      </div>
                    </div>
                  ))}
                </div>
                {(payrollRun.can_decide_reversal_approve || payrollRun.can_decide_reversal_reject) && (
                  <div className="flex items-center justify-end gap-2">
                    {payrollRun.can_decide_reversal_reject && (
                      <button
                        type="button"
                        onClick={() => openDecision('reversal', 'rejected')}
                        className="inline-flex items-center gap-1.5 rounded-md border border-red-200 bg-red-50 px-3 py-1.5 text-sm font-medium text-red-700 hover:bg-red-100"
                      >
                        <XCircle className="h-4 w-4" /> {t('Reject Reversal')}
                      </button>
                    )}
                    {payrollRun.can_decide_reversal_approve && (
                      <button
                        type="button"
                        onClick={() => openDecision('reversal', 'approved')}
                        className="inline-flex items-center gap-1.5 rounded-md bg-red-600 px-3 py-1.5 text-sm font-medium text-white hover:bg-red-700"
                      >
                        <CheckCircle className="h-4 w-4" /> {t('Approve Reversal')}
                      </button>
                    )}
                  </div>
                )}
              </div>
            )}
          </div>
        )}

        {/* ===== FORMULA REFERENCE ===== */}
        <div className="rounded-xl border p-4" style={{ backgroundColor: `${primaryColor}10`, borderColor: `${primaryColor}30` }}>
          <div className="flex items-center gap-2 mb-3">
            <FileText className="h-4 w-4" style={{ color: primaryColor }} />
            <span className="text-sm font-semibold text-foreground dark:text-foreground">{t('Payroll Calculation Reference')}</span>
          </div>
          <div className="grid grid-cols-1 md:grid-cols-3 gap-3">
            <div className="bg-card dark:bg-card/50 rounded-lg p-3">
              <p className="text-xs font-semibold mb-1 text-foreground dark:text-foreground">{t('Gross Pay')}</p>
              <p className="text-xs text-muted-foreground dark:text-muted-foreground font-mono">{t('Total Earnings')} - {t('LOP Deduction')} - {t('Unpaid Leave')} + {t('Overtime')}</p>
            </div>
            <div className="bg-card dark:bg-card/50 rounded-lg p-3">
              <p className="text-xs font-semibold mb-1 text-foreground dark:text-foreground">{t('Net Pay')}</p>
              <p className="text-xs text-muted-foreground dark:text-muted-foreground font-mono">{t('Gross Pay')} - {t('Total Component Deductions')}</p>
            </div>
            <div className="bg-card dark:bg-card/50 rounded-lg p-3">
              <p className="text-xs font-semibold mb-1 text-foreground dark:text-foreground">{t('LOP Deduction')}</p>
              <p className="text-xs text-muted-foreground dark:text-muted-foreground font-mono">({t('Basic Salary')} ÷ {t('Working Days')}) × {t('LOP Days')}</p>
            </div>
          </div>
        </div>

        {/* ===== EMPLOYEE SELECTION (DRAFT) ===== */}
        {payrollRun.status === 'draft' && (
          <div className="bg-card dark:bg-card rounded-xl border border-border dark:border-border overflow-hidden">
            <div className="px-6 py-4 border-b border-border dark:border-border flex flex-wrap items-center justify-between gap-3">
              <div>
                <h3 className="text-base font-semibold text-foreground dark:text-foreground">{t('Select Employees for Payroll')}</h3>
                <p className="text-xs text-muted-foreground dark:text-muted-foreground mt-0.5">
                  {t('Choose the employees to include in this payroll run. Only selected employees will be processed.')}
                </p>
              </div>
              {eligibleEmployees.length > 0 && (
                <label className="inline-flex items-center gap-2 text-sm font-medium text-foreground cursor-pointer">
                  <input
                    type="checkbox"
                    className="h-4 w-4 rounded border-border accent-primary cursor-pointer"
                    checked={selectedEmployeeIds.length === eligibleEmployees.length}
                    onChange={(e) => setSelectedEmployeeIds(e.target.checked ? eligibleEmployees.map((employee: any) => employee.id) : [])}
                  />
                  {t('Select All')}
                </label>
              )}
            </div>

            {eligibleEmployees.length === 0 ? (
              <div className="flex flex-col items-center justify-center py-12 text-muted-foreground">
                <Users className="h-10 w-10 mb-2 opacity-30" />
                <p className="text-sm">{t('No eligible employees found for payroll')}</p>
              </div>
            ) : (
              <>
                <div className="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-2 p-4 max-h-80 overflow-y-auto">
                  {eligibleEmployees.map((employee: any) => {
                    const checked = selectedEmployeeIds.includes(employee.id);
                    return (
                      <label
                        key={employee.id}
                        className={`flex items-center gap-3 rounded-lg border px-3 py-2 cursor-pointer transition-colors ${checked ? 'border-primary/50 bg-primary/5' : 'border-border hover:bg-surface-2 dark:hover:bg-muted/40'}`}
                      >
                        <input
                          type="checkbox"
                          className="h-4 w-4 rounded border-border accent-primary cursor-pointer"
                          checked={checked}
                          onChange={(e) => {
                            if (e.target.checked) {
                              setSelectedEmployeeIds((prev) => [...prev, employee.id]);
                            } else {
                              setSelectedEmployeeIds((prev) => prev.filter((id) => id !== employee.id));
                            }
                          }}
                        />
                        <div className="min-w-0 flex-1">
                          <p className="text-sm font-medium text-foreground truncate">{employee.name}</p>
                          <p className="text-xs text-muted-foreground truncate">
                            {[employee.employee_id, employee.department].filter(Boolean).join(' · ')}
                          </p>
                        </div>
                        <span className="text-xs font-mono text-muted-foreground whitespace-nowrap">{window.appSettings?.formatCurrency(employee.base_salary)}</span>
                      </label>
                    );
                  })}
                </div>
                <div className="flex flex-wrap items-center justify-between gap-3 border-t border-border px-6 py-4">
                  <p className="text-sm text-muted-foreground">
                    {selectedEmployeeIds.length} {t('of')} {eligibleEmployees.length} {t('employees selected')}
                  </p>
                  <button
                    type="button"
                    onClick={handleProcessPayroll}
                    disabled={isProcessing || selectedEmployeeIds.length === 0}
                    className="inline-flex items-center gap-2 rounded-md bg-green-600 px-4 py-2 text-sm font-medium text-white hover:bg-green-700 disabled:cursor-not-allowed disabled:opacity-50"
                  >
                    <Play className="h-4 w-4" />
                    {isProcessing ? t('Processing...') : t('Run Payroll')}
                  </button>
                </div>
              </>
            )}
          </div>
        )}

        {/* ===== EMPLOYEE PAYROLL ENTRIES ===== */}
        <div className="bg-card dark:bg-card rounded-xl border border-border dark:border-border overflow-hidden">
          <div className="px-6 py-4 border-b border-border dark:border-border flex items-center justify-between">
            <div>
              <h3 className="text-base font-semibold text-foreground dark:text-foreground">{t('Employee Payroll Entries')}</h3>
              <p className="text-xs text-muted-foreground dark:text-muted-foreground mt-0.5">{entries.length} {t('employees in this payroll run')}</p>
            </div>
          </div>

          {entries.length === 0 ? (
            <div className="flex flex-col items-center justify-center py-16 text-muted-foreground">
              <Users className="h-12 w-12 mb-3 opacity-30" />
              <p className="text-sm">{t('No payroll entries found')}</p>
            </div>
          ) : (
            <div className="divide-y divide-border dark:divide-border">
              {entries.map((entry: any, index: number) => {
                const isExpanded = expandedEntry === entry.id;
                return (
                  <div key={entry.id} className="hover:bg-surface-2 dark:hover:bg-muted/50 transition-colors">

                    {/* ===== ENTRY ROW ===== */}
                    <div className="px-6 py-4 flex items-center gap-4">

                      {/* Index + Name */}
                      <div className="flex items-center gap-3 min-w-0 flex-1">
                        <div className="flex-shrink-0 w-10 h-10 rounded-full overflow-hidden flex items-center justify-center text-white text-sm font-bold" style={{ backgroundColor: primaryColor }}>
                          {entry.employee?.avatar ? (
                            <AvatarImg src={entry.employee.avatar} alt={entry.employee?.name} className="h-full w-full object-cover" />
                          ) : (
                            entry.employee?.name?.charAt(0).toUpperCase() || '?'
                          )}
                        </div>
                        <div className="min-w-0">
                          <p className="text-sm font-semibold text-foreground dark:text-foreground truncate">{entry.employee?.name || '-'}</p>
                          <p className="text-xs text-muted-foreground dark:text-muted-foreground">{t('Basic')}: {window.appSettings?.formatCurrency(entry.basic_salary)}</p>
                        </div>
                      </div>

                      {/* Key Figures */}
                      <div className="hidden md:flex items-center gap-6 text-sm">
                        <div className="text-center">
                          <p className="text-xs text-muted-foreground mb-0.5">{t('Working Days')}</p>
                          <p className="font-mono font-medium text-foreground dark:text-foreground">{entry.working_days || 0}</p>
                        </div>
                        <div className="text-center">
                          <p className="text-xs text-muted-foreground mb-0.5">{t('Present')}</p>
                          <p className="font-mono font-medium text-green-600">{entry.present_days || 0}</p>
                        </div>
                        <div className="text-center">
                          <p className="text-xs text-muted-foreground mb-0.5">{t('LOP')}</p>
                          <p className="font-mono font-medium text-red-600">{entry.lop_days || 0}</p>
                        </div>
                        <div className="text-center">
                          <p className="text-xs text-muted-foreground mb-0.5">{t('Gross Pay')}</p>
                          <p className="font-mono font-semibold text-green-700">{window.appSettings?.formatCurrency(entry.gross_pay)}</p>
                        </div>
                        <div className="text-center">
                          <p className="text-xs text-muted-foreground mb-0.5">{t('Deductions')}</p>
                          <p className="font-mono font-medium text-red-600">{window.appSettings?.formatCurrency(entry.total_deductions)}</p>
                        </div>
                        <div className="text-center">
                          <p className="text-xs text-muted-foreground mb-0.5">{t('Net Pay')}</p>
                          <p className="font-mono font-bold text-indigo-700">{window.appSettings?.formatCurrency(entry.net_pay)}</p>
                        </div>
                      </div>

                      {/* Actions */}
                      <div className="flex items-center gap-2 flex-shrink-0">
                        <button
                          onClick={() => setExpandedEntry(isExpanded ? null : entry.id)}
                          className="flex items-center gap-1 text-xs px-2 py-1 rounded-md transition-colors"
                          style={{ color: isExpanded ? primaryColor : undefined }}
                        >
                          {isExpanded ? <ChevronUp className="h-4 w-4" /> : <ChevronDown className="h-4 w-4" />}
                          <span className="hidden sm:inline">{isExpanded ? t('Less') : t('Details')}</span>
                        </button>
                        {permissions.includes('delete-payroll-entries') && (
                          <button
                            onClick={() => handleDeleteEntry(entry)}
                            className="p-1.5 text-muted-foreground rounded-md"
                            title={t('Delete entry')}
                          >
                            <Trash2 className="h-4 w-4" />
                          </button>
                        )}
                      </div>
                    </div>

                    {/* ===== EXPANDED DETAILS ===== */}
                    {isExpanded && (
                      <div className="px-6 pb-5 pt-2 bg-surface-2 dark:bg-muted/30 border-t border-border dark:border-border">
                        <div className="grid grid-cols-1 md:grid-cols-2 gap-4 mb-4 mt-4">

                          {/* Earnings */}
                          <div className="bg-card dark:bg-card rounded-xl border border-border dark:border-border p-4" style={{ borderLeftColor: primaryColor, borderLeftWidth: '4px' }}>
                            <p className="text-xs font-semibold capitalize tracking-wide mb-3" style={{ color: primaryColor }}>{t('Earnings')}</p>
                            <div className="space-y-2">
                              <div className="flex justify-between text-sm">
                                <span className="text-muted-foreground dark:text-muted-foreground">{t('Basic Salary')}</span>
                                <span className="font-mono text-foreground dark:text-foreground">{window.appSettings?.formatCurrency(entry.basic_salary)}</span>
                              </div>
                              <div className="flex justify-between text-sm">
                                <span className="text-muted-foreground dark:text-muted-foreground">{t('Component Earnings')}</span>
                                <span className="font-mono text-blue-600">{window.appSettings?.formatCurrency(entry.component_earnings || 0)}</span>
                              </div>
                              {entry.overtime_amount > 0 && (
                                <div className="flex justify-between text-sm">
                                  <span className="text-muted-foreground dark:text-muted-foreground">{t('Overtime')}</span>
                                  <span className="font-mono text-green-600">{window.appSettings?.formatCurrency(entry.overtime_amount)}</span>
                                </div>
                              )}
                              <div className="flex justify-between text-sm border-t border-border dark:border-border pt-2 mt-2">
                                <span className="font-semibold text-foreground dark:text-foreground">{t('Gross Pay')}</span>
                                <span className="font-mono font-bold text-green-700">{window.appSettings?.formatCurrency(entry.gross_pay)}</span>
                              </div>
                            </div>
                          </div>

                          {/* Deductions */}
                          <div className="bg-card dark:bg-card rounded-xl border border-border dark:border-border p-4" style={{ borderLeftColor: '#ef4444', borderLeftWidth: '4px' }}>
                            <p className="text-xs font-semibold text-red-600 capitalize tracking-wide mb-3">{t('Deductions')}</p>
                            <div className="space-y-2">
                              {entry.lop_deduction > 0 && (
                                <div className="flex justify-between text-sm">
                                  <span className="text-muted-foreground dark:text-muted-foreground">{t('LOP Deduction')} ({entry.lop_days} {t('days')})</span>
                                  <span className="font-mono font-medium text-red-600">{window.appSettings?.formatCurrency(entry.lop_deduction)}</span>
                                </div>
                              )}
                              {entry.unpaid_leave_deduction > 0 && (
                                <div className="flex justify-between text-sm">
                                  <span className="text-muted-foreground dark:text-muted-foreground">{t('Unpaid Leave')} ({entry.unpaid_leave_days} {t('days')})</span>
                                  <span className="font-mono font-medium text-orange-600">{window.appSettings?.formatCurrency(entry.unpaid_leave_deduction)}</span>
                                </div>
                              )}
                              {entry.break_deduction_amount > 0 && (
                                <div className="flex justify-between text-sm">
                                  <span className="text-muted-foreground dark:text-muted-foreground">
                                    {t('Excess Break Time')} ({Number(entry.break_overage_hours || 0).toFixed(2)}h)
                                  </span>
                                  <span className="font-mono font-medium text-red-600">{window.appSettings?.formatCurrency(entry.break_deduction_amount)}</span>
                                </div>
                              )}
                              {entry.income_tax_amount > 0 && (
                                <div className="flex justify-between text-sm">
                                  <span className="text-muted-foreground dark:text-muted-foreground">
                                    {t('Graduated PAYE')} ({window.appSettings?.formatCurrency(entry.taxable_income || 0)} {t('taxable')})
                                  </span>
                                  <span className="font-mono font-medium text-red-600">{window.appSettings?.formatCurrency(entry.income_tax_amount)}</span>
                                </div>
                              )}
                              <div className="flex justify-between text-sm">
                                <span className="text-muted-foreground dark:text-muted-foreground">{t('Component Deductions')}</span>
                                <span className="font-mono font-medium text-red-600">{window.appSettings?.formatCurrency(Number(entry.total_deductions || 0) - Number(entry.break_deduction_amount || 0) - Number(entry.income_tax_amount || 0))}</span>
                              </div>
                              <div className="flex justify-between text-sm border-t border-border dark:border-border pt-2 mt-2">
                                <span className="font-semibold text-foreground dark:text-foreground">{t('Net Pay')}</span>
                                <span className="font-mono font-bold" style={{ color: primaryColor }}>{window.appSettings?.formatCurrency(entry.net_pay)}</span>
                              </div>
                            </div>
                          </div>

                        </div>

                        {/* Attendance */}
                        <div className="bg-card dark:bg-card rounded-xl border border-border dark:border-border p-4">
                          <p className="text-xs font-semibold text-muted-foreground dark:text-muted-foreground capitalize tracking-wide mb-3">{t('Attendance Summary')}</p>
                          <div className="grid grid-cols-3 md:grid-cols-6 gap-3">
                            {[
                              { label: t('Working Days'), value: entry.working_days || 0, color: 'text-foreground dark:text-foreground', bg: 'bg-muted dark:bg-muted', border: 'border-border dark:border-border' },
                              { label: t('Present Days'), value: entry.present_days || 0, color: 'text-green-700', bg: 'bg-green-50 dark:bg-green-900/30', border: 'border-green-200 dark:border-green-700' },
                              { label: t('LOP Days'), value: entry.lop_days || 0, color: 'text-red-700', bg: 'bg-red-50 dark:bg-red-900/30', border: 'border-red-200 dark:border-red-700' },
                              { label: t('Unpaid Leave'), value: entry.unpaid_leave_days || 0, color: 'text-orange-700', bg: 'bg-orange-50 dark:bg-orange-900/30', border: 'border-orange-200 dark:border-orange-700' },
                              { label: t('OT Hours'), value: entry.overtime_hours || 0, color: 'text-blue-700', bg: 'bg-blue-50 dark:bg-blue-900/30', border: 'border-blue-200 dark:border-blue-700' },
                              { label: t('OT Amount'), value: window.appSettings?.formatCurrency(entry.overtime_amount || 0), color: 'text-blue-700', bg: 'bg-blue-50 dark:bg-blue-900/30', border: 'border-blue-200 dark:border-blue-700' },
                            ].map((item, i) => (
                              <div key={i} className={`text-center p-3 rounded-lg border ${item.bg} ${item.border}`}>
                                <p className="text-xs text-muted-foreground dark:text-muted-foreground mb-1.5">{item.label}</p>
                                <p className={`font-mono font-bold text-base ${item.color}`}>{item.value}</p>
                              </div>
                            ))}
                          </div>
                        </div>

                      </div>
                    )}
                  </div>
                );
              })}
            </div>
          )}
        </div>

      </div>

      {isReverseModalOpen && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4">
          <div className="w-full max-w-lg rounded-xl border border-border bg-card shadow-xl">
            <div className="flex items-start justify-between border-b border-border p-5">
              <div className="flex items-start gap-3">
                <div className="rounded-lg bg-red-100 p-2 text-red-600">
                  <AlertTriangle className="h-5 w-5" />
                </div>
                <div>
                  <h2 className="text-lg font-semibold text-foreground">{t('Request Payroll Reversal')}</h2>
                  <p className="mt-1 text-sm text-muted-foreground">
                    {t('This request must be approved by the department manager and HR before payroll entries and payslips are removed.')}
                  </p>
                </div>
              </div>
              <button
                type="button"
                onClick={() => setIsReverseModalOpen(false)}
                className="rounded-md p-1 text-muted-foreground hover:bg-muted"
                disabled={isReversing}
              >
                <X className="h-4 w-4" />
              </button>
            </div>

            <div className="space-y-4 p-5">
              <div className="rounded-lg border border-amber-200 bg-amber-50 p-3 text-sm text-amber-800">
                {t('Once approved, all processed entries and payslips for this run will be removed and the run will return to draft status.')}
              </div>
              <div className="space-y-2">
                <label className="text-sm font-medium text-foreground">{t('Reason')}</label>
                <textarea
                  value={reversalReason}
                  onChange={(e) => setReversalReason(e.target.value)}
                  rows={4}
                  className="w-full rounded-md border border-border bg-background px-3 py-2 text-sm text-foreground focus:outline-none focus:ring-2 focus:ring-ring"
                  placeholder={t('Explain why this payroll run needs to be reversed')}
                  disabled={isReversing}
                />
              </div>
            </div>

            <div className="flex items-center justify-end gap-3 border-t border-border p-5">
              <button
                type="button"
                onClick={() => setIsReverseModalOpen(false)}
                className="rounded-md border border-border px-4 py-2 text-sm font-medium text-foreground hover:bg-muted"
                disabled={isReversing}
              >
                {t('Cancel')}
              </button>
              <button
                type="button"
                onClick={handleReversePayroll}
                className="inline-flex items-center gap-2 rounded-md bg-red-600 px-4 py-2 text-sm font-medium text-white hover:bg-red-700 disabled:opacity-50"
                disabled={isReversing || !reversalReason.trim()}
              >
                <RotateCcw className="h-4 w-4" />
                {isReversing ? t('Submitting...') : t('Submit Reversal Request')}
              </button>
            </div>
          </div>
        </div>
      )}

      {decisionState && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4">
          <div className="w-full max-w-lg rounded-xl border border-border bg-card shadow-xl">
            <div className="flex items-start justify-between border-b border-border p-5">
              <div>
                <h2 className="text-lg font-semibold text-foreground">
                  {decisionState.action === 'approval'
                    ? (decisionState.status === 'approved' ? t('Approve Payroll Run') : t('Reject Payroll Run'))
                    : (decisionState.status === 'approved' ? t('Approve Payroll Reversal') : t('Reject Payroll Reversal'))}
                </h2>
                <p className="mt-1 text-sm text-muted-foreground">
                  {decisionState.action === 'approval' && decisionState.status === 'rejected'
                    ? t('The payroll run will be returned to draft status.')
                    : decisionState.action === 'reversal' && decisionState.status === 'approved'
                    ? t('Payroll entries and payslips will be removed and the run returned to draft status.')
                    : t('Add an optional comment for this decision.')}
                </p>
              </div>
              <button
                type="button"
                onClick={() => setDecisionState(null)}
                className="rounded-md p-1 text-muted-foreground hover:bg-muted"
                disabled={isDeciding}
              >
                <X className="h-4 w-4" />
              </button>
            </div>
            <div className="p-5">
              <textarea
                value={decisionComments}
                onChange={(e) => setDecisionComments(e.target.value)}
                rows={4}
                className="w-full rounded-md border border-border bg-background px-3 py-2 text-sm text-foreground focus:outline-none focus:ring-2 focus:ring-ring"
                placeholder={t('Comments (optional)')}
                disabled={isDeciding}
              />
            </div>
            <div className="flex items-center justify-end gap-3 border-t border-border p-5">
              <button
                type="button"
                onClick={() => setDecisionState(null)}
                className="rounded-md border border-border px-4 py-2 text-sm font-medium text-foreground hover:bg-muted"
                disabled={isDeciding}
              >
                {t('Cancel')}
              </button>
              <button
                type="button"
                onClick={handleDecisionSubmit}
                className={`rounded-md px-4 py-2 text-sm font-medium text-white disabled:opacity-50 ${decisionState.status === 'approved' ? 'bg-green-600 hover:bg-green-700' : 'bg-red-600 hover:bg-red-700'}`}
                disabled={isDeciding}
              >
                {isDeciding ? t('Saving...') : (decisionState.status === 'approved' ? t('Approve') : t('Reject'))}
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Delete Modal */}
      <CrudDeleteModal
        isOpen={isDeleteModalOpen}
        onClose={() => setIsDeleteModalOpen(false)}
        onConfirm={handleDeleteConfirm}
        itemName={currentEntry?.employee?.name || ''}
        entityName="payroll entry"
      />
    </PageTemplate>
  );
}
