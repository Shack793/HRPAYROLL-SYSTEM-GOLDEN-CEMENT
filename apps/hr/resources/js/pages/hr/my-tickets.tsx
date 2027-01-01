import { useState } from 'react';
import { PageTemplate } from '@/components/page-template';
import { usePage, router } from '@inertiajs/react';
import { Button } from '@/components/ui/button';
import { hasPermission } from '@/utils/authorization';
import { CrudTable } from '@/components/CrudTable';
import { CrudFormModal } from '@/components/CrudFormModal';
import { toast } from '@/components/custom-toast';
import { useTranslation } from 'react-i18next';
import { Pagination } from '@/components/ui/pagination';
import { SearchAndFilterBar } from '@/components/ui/search-and-filter-bar';
import { Dialog } from '@/components/ui/dialog';
import View from './complaints/view';
import { getImagePath } from '@/utils/helpers';
import { Plus, FileText, LayoutGrid, CheckCircle, XCircle, Calendar } from 'lucide-react';
import MediaPicker from '@/components/MediaPicker';

export default function MyTickets() {
  const { t } = useTranslation();
  const { auth, tickets, againstEmployees = [], complaintTypeConfigs, filters: pageFilters = {}, globalSettings, statusCounts = {} } = usePage().props as any;
  const permissions = auth?.permissions || [];

  const [searchTerm, setSearchTerm] = useState(pageFilters.search || '');
  const [selectedStatus, setSelectedStatus] = useState(pageFilters.status || 'all');
  const [isFormModalOpen, setIsFormModalOpen] = useState(false);
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [viewingItem, setViewingItem] = useState<any>(null);

  const canCreate = hasPermission(permissions, 'create-tickets');
  const canView = hasPermission(permissions, 'manage-own-tickets');

  const applyFilters = () => {
    router.get(route('hr.my-tickets.index'), {
      page: 1,
      search: searchTerm || undefined,
      status: selectedStatus !== 'all' ? selectedStatus : undefined,
      per_page: pageFilters.per_page || 10,
      sort_field: pageFilters.sort_field || undefined,
      sort_direction: pageFilters.sort_direction || undefined,
    }, { preserveState: true, preserveScroll: true });
  };

  const handleSearch = (e: React.FormEvent) => {
    e.preventDefault();
    applyFilters();
  };

  const handlePageChange = (url: string) => {
    const page = new URL(url).searchParams.get('page') || '1';
    router.get(route('hr.my-tickets.index'), {
      page,
      search: searchTerm || undefined,
      status: selectedStatus !== 'all' ? selectedStatus : undefined,
      per_page: pageFilters.per_page || 10,
      sort_field: pageFilters.sort_field || undefined,
      sort_direction: pageFilters.sort_direction || undefined,
    }, { preserveState: true, preserveScroll: true });
  };

  const handleSort = (field: string) => {
    const direction = pageFilters.sort_field === field && pageFilters.sort_direction === 'asc' ? 'desc' : 'asc';
    router.get(route('hr.my-tickets.index'), {
      sort_field: field,
      sort_direction: direction,
      page: 1,
      search: searchTerm || undefined,
      status: selectedStatus !== 'all' ? selectedStatus : undefined,
      per_page: pageFilters.per_page || 10,
    }, { preserveState: true, preserveScroll: true });
  };

  const handleAction = (action: string, item: any) => {
    if (action === 'view') {
      setViewingItem(item);
    }
    if (action === 'download-document' && item.documents) {
      window.open(getImagePath(item.documents), '_blank');
    }
  };

  const handleFormSubmit = (formData: any) => {
    if (isSubmitting) return;
    setIsSubmitting(true);
    if (!globalSettings?.is_demo) toast.loading(t('Submitting ticket...'));

    router.post(route('hr.my-tickets.store'), formData, {
      onSuccess: (page) => {
        setIsFormModalOpen(false);
        if (!globalSettings?.is_demo) toast.dismiss();
        if (page.props.flash.success) {
          toast.success(t(page.props.flash.success));
        } else if (page.props.flash.error) {
          toast.error(t(page.props.flash.error));
        }
      },
      onError: (errors) => {
        if (!globalSettings?.is_demo) toast.dismiss();
        if (typeof errors === 'string') {
          toast.error(errors);
        } else {
          toast.error(t(`Failed to submit ticket: ${Object.values(errors).join(', ')}`));
        }
      },
      onFinish: () => {
        setIsSubmitting(false);
      }
    });
  };

  const handleResetFilters = () => {
    setSearchTerm('');
    setSelectedStatus('all');
    router.get(route('hr.my-tickets.index'));
  };

  const statusTabs = [
    { value: 'all', label: t('All'), icon: <LayoutGrid className="h-4 w-4" />, count: statusCounts.all ?? 0 },
    { value: 'submitted', label: t('Submitted'), icon: <FileText className="h-4 w-4" />, count: statusCounts.submitted ?? 0 },
    { value: 'under investigation', label: t('Under Investigation'), icon: <Calendar className="h-4 w-4" />, count: statusCounts.under_investigation ?? 0 },
    { value: 'resolved', label: t('Resolved'), icon: <CheckCircle className="h-4 w-4" />, count: statusCounts.resolved ?? 0 },
    { value: 'dismissed', label: t('Dismissed'), icon: <XCircle className="h-4 w-4" />, count: statusCounts.dismissed ?? 0 },
  ];

  const columns = [
    {
      key: 'subject',
      label: t('Ticket'),
      sortable: true,
      render: (value: any, row: any) => (
        <div>
          <div className="font-medium">{value || '-'}</div>
          <div className="text-sm text-muted-foreground">{row.complaint_type || '-'}</div>
        </div>
      ),
    },
    {
      key: 'against_employee.name',
      label: t('Against'),
      render: (value: any, row: any) => <span className="text-sm">{row.against_employee?.name || '-'}</span>,
    },
    {
      key: 'complaint_date',
      label: t('Date'),
      sortable: true,
      type: 'date',
    },
    {
      key: 'assigned_user.name',
      label: t('Assigned To'),
      render: (value: any) => <span className="text-sm">{value || t('Pending assignment')}</span>,
    },
    {
      key: 'status',
      label: t('Status'),
      sortable: true,
      render: (value: string) => {
        const classes: Record<string, string> = {
          'under investigation': 'bg-yellow-50 text-yellow-700 ring-yellow-600/20',
          resolved: 'bg-green-50 text-green-700 ring-green-600/20',
          dismissed: 'bg-red-50 text-red-700 ring-red-600/20',
          submitted: 'bg-blue-50 text-blue-700 ring-blue-600/20',
        };
        return (
          <span className={`inline-flex items-center rounded-md px-2 py-1 text-xs font-medium capitalize ring-1 ring-inset ${classes[value] || classes.submitted}`}>
            {value || '-'}
          </span>
        );
      },
    },
    {
      key: 'documents',
      label: t('Documents'),
      render: (value: any) => value ? (
        <a
          href={getImagePath(value)}
          target="_blank"
          rel="noreferrer"
          className="inline-flex items-center justify-center text-blue-700 hover:text-blue-900"
          title={t('View Document')}
        >
          <FileText className="h-4 w-4" />
        </a>
      ) : '-',
    },
  ];

  const actions = [
    {
      label: t('View'),
      icon: 'Eye',
      action: 'view',
      requiredPermission: 'manage-own-tickets',
    },
    {
      label: t('Download'),
      icon: 'FileDown',
      action: 'download-document',
      requiredPermission: 'manage-own-tickets',
      condition: (row: any) => !!row.documents,
    },
  ];

  const pageActions = canCreate ? [
    {
      label: t('Log Ticket'),
      icon: <Plus className="h-4 w-4 mr-2" />,
      variant: 'default' as const,
      onClick: () => setIsFormModalOpen(true),
    },
  ] : [];

  const complaintTypeOptions = (complaintTypeConfigs || []).map((type: any) => ({
    value: type.id.toString(),
    label: type.name,
  }));

  const againstEmployeeOptions = (againstEmployees || [])
    .filter((emp: any) => String(emp.id) !== String(auth?.user?.id))
    .map((emp: any) => ({
      value: emp.id.toString(),
      label: `${emp.name} (${emp.employee_id ?? emp.id})`,
    }));

  return (
    <PageTemplate
      title={t('My Tickets')}
      description={t('Log a complaint or ticket and track its progress with HR.')}
      url="/hr/my-tickets"
      actions={pageActions}
      breadcrumbs={[
        { title: t('Dashboard'), href: route('dashboard') },
        { title: t('My Tickets') },
      ]}
      noPadding
    >
      <div className="bg-card dark:bg-card rounded-lg shadow mb-4 border">
        <SearchAndFilterBar
          searchTerm={searchTerm}
          onSearchChange={setSearchTerm}
          onSearch={handleSearch}
          filters={[]}
          statusTabs={statusTabs}
          activeStatusTab={selectedStatus}
          onStatusTabChange={setSelectedStatus}
          hasActiveFilters={() => selectedStatus !== 'all' || searchTerm !== ''}
          activeFilterCount={() => (selectedStatus !== 'all' ? 1 : 0) + (searchTerm !== '' ? 1 : 0)}
          onResetFilters={handleResetFilters}
        />
      </div>

      <div className="bg-card dark:bg-card rounded-lg shadow overflow-hidden">
        <CrudTable
          columns={columns}
          actions={actions}
          data={tickets?.data || []}
          from={tickets?.from || 1}
          onAction={handleAction}
          sortField={pageFilters.sort_field}
          sortDirection={pageFilters.sort_direction}
          onSort={handleSort}
          permissions={permissions}
          showActions={canView}
          statusColors={{
            submitted: 'bg-blue-50 text-blue-700',
            'under investigation': 'bg-yellow-50 text-yellow-700',
            resolved: 'bg-green-50 text-green-700',
            dismissed: 'bg-red-50 text-red-700',
          }}
        />

        <Pagination
          from={tickets?.from || 0}
          to={tickets?.to || 0}
          total={tickets?.total || 0}
          links={tickets?.links}
          entityName={t('tickets')}
          onPageChange={handlePageChange}
          currentPerPage={pageFilters.per_page?.toString() || '10'}
          onPerPageChange={(value) => {
            router.get(route('hr.my-tickets.index'), {
              page: 1,
              per_page: parseInt(value),
              search: searchTerm || undefined,
              status: selectedStatus !== 'all' ? selectedStatus : undefined,
              sort_field: pageFilters.sort_field || undefined,
              sort_direction: pageFilters.sort_direction || undefined,
            }, { preserveState: true, preserveScroll: true });
          }}
        />
      </div>

      <CrudFormModal
        isOpen={isFormModalOpen}
        onClose={() => setIsFormModalOpen(false)}
        onSubmit={handleFormSubmit}
        formConfig={{
          fields: [
            {
              name: 'complaint_type_id',
              label: t('Ticket Type'),
              type: 'select',
              required: true,
              placeholder: t('Select ticket type'),
              options: complaintTypeOptions,
              searchable: true,
            },
            {
              name: 'subject',
              label: t('Subject'),
              type: 'text',
              required: true,
              placeholder: t('Short summary of the issue'),
            },
            {
              name: 'against_employee_id',
              label: t('Against'),
              type: 'custom',
              render: (field: any, formData: any, handleChange: any) => (
                <div className="space-y-1">
                  <select
                    id={field.name}
                    name={field.name}
                    className="flex h-10 w-full rounded-md border border-input bg-background px-3 py-2 text-sm ring-offset-background cursor-pointer"
                    value={formData[field.name] || ''}
                    onChange={(e) => handleChange(field.name, e.target.value)}
                  >
                    <option value="">{t('Not against a specific person')}</option>
                    {againstEmployeeOptions.map((option: any) => (
                      <option key={option.value} value={option.value} className="cursor-pointer">
                        {option.label}
                      </option>
                    ))}
                  </select>
                  <p className="text-xs text-muted-foreground">
                    {t('Optional. Select the person this ticket is about.')}
                  </p>
                </div>
              ),
            },
            {
              name: 'complaint_date',
              label: t('Date'),
              type: 'date',
              required: true,
              defaultValue: new Date().toISOString().split('T')[0],
            },
            {
              name: 'description',
              label: t('Description'),
              type: 'textarea',
              required: true,
              placeholder: t('Describe what happened in detail...'),
            },
            {
              name: 'is_anonymous',
              label: t('Submit anonymously'),
              type: 'checkbox',
              defaultValue: false,
              helpText: t('Your identity may still be available to authorized administrators and in system records.'),
            },
            {
              name: 'documents',
              label: t('Attachment'),
              type: 'custom',
              render: (field: any, formData: any, handleChange: any) => (
                <MediaPicker
                  value={String(formData[field.name] || '')}
                  onChange={(url) => handleChange(field.name, url)}
                  placeholder={t('Select document file...')}
                />
              ),
            },
          ],
          modalSize: 'lg',
        }}
        title={t('Log a Ticket')}
        mode="create"
      />

      <Dialog open={!!viewingItem} onOpenChange={() => setViewingItem(null)}>
        {viewingItem && <View complaint={viewingItem} />}
      </Dialog>
    </PageTemplate>
  );
}
