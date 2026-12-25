import { useState } from 'react';
import { PageTemplate } from '@/components/page-template';
import { usePage, router } from '@inertiajs/react';
import { hasPermission } from '@/utils/authorization';
import { CrudTable } from '@/components/CrudTable';
import { CrudFormModal } from '@/components/CrudFormModal';
import { CrudDeleteModal } from '@/components/CrudDeleteModal';
import { toast } from '@/components/custom-toast';
import { useTranslation } from 'react-i18next';
import { Pagination } from '@/components/ui/pagination';
import { SearchAndFilterBar } from '@/components/ui/search-and-filter-bar';
import { Plus, UserCheck, LogIn, LogOut, LayoutGrid, XCircle } from 'lucide-react';

const toDateTimeLocal = (value: any) => {
  if (!value) return '';
  return String(value).slice(0, 16).replace(' ', 'T');
};

const formatDateTime = (value: any) => {
  if (!value) return '-';
  return (window as any).appSettings?.formatDateTimeSimple(value, true) || value;
};

const formatDuration = (minutes: any) => {
  if (minutes === null || minutes === undefined) return '-';
  const total = Number(minutes);
  const hours = Math.floor(total / 60);
  const mins = total % 60;
  if (hours > 0) return `${hours}h ${mins}m`;
  return `${mins}m`;
};

export default function Visitors() {
  const { t } = useTranslation();
  const { auth, visitorLogs, employees, purposes, filters: pageFilters = {}, globalSettings, statusCounts = {} } = usePage().props as any;
  const permissions = auth?.permissions || [];

  const [searchTerm, setSearchTerm] = useState(pageFilters.search || '');
  const [selectedStatus, setSelectedStatus] = useState(pageFilters.status || 'all');
  const [selectedPurpose, setSelectedPurpose] = useState(pageFilters.purpose || '_empty_');
  const [dateFrom, setDateFrom] = useState<Date | undefined>(pageFilters.date_from ? new Date(pageFilters.date_from) : undefined);
  const [dateTo, setDateTo] = useState<Date | undefined>(pageFilters.date_to ? new Date(pageFilters.date_to) : undefined);
  const [isFormModalOpen, setIsFormModalOpen] = useState(false);
  const [isDeleteModalOpen, setIsDeleteModalOpen] = useState(false);
  const [currentItem, setCurrentItem] = useState<any>(null);
  const [formMode, setFormMode] = useState<'create' | 'edit'>('create');

  const canCreate = hasPermission(permissions, 'create-visitors');

  const applyFilters = () => {
    router.get(route('hr.visitor-logs.index'), {
      page: 1,
      search: searchTerm || undefined,
      status: selectedStatus !== 'all' ? selectedStatus : undefined,
      purpose: selectedPurpose && selectedPurpose !== '_empty_' ? selectedPurpose : undefined,
      date_from: dateFrom ? dateFrom.toISOString().split('T')[0] : undefined,
      date_to: dateTo ? dateTo.toISOString().split('T')[0] : undefined,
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
    router.get(route('hr.visitor-logs.index'), {
      page,
      search: searchTerm || undefined,
      status: selectedStatus !== 'all' ? selectedStatus : undefined,
      purpose: selectedPurpose && selectedPurpose !== '_empty_' ? selectedPurpose : undefined,
      date_from: dateFrom ? dateFrom.toISOString().split('T')[0] : undefined,
      date_to: dateTo ? dateTo.toISOString().split('T')[0] : undefined,
      per_page: pageFilters.per_page || 10,
      sort_field: pageFilters.sort_field || undefined,
      sort_direction: pageFilters.sort_direction || undefined,
    }, { preserveState: true, preserveScroll: true });
  };

  const handleSort = (field: string) => {
    const direction = pageFilters.sort_field === field && pageFilters.sort_direction === 'asc' ? 'desc' : 'asc';
    router.get(route('hr.visitor-logs.index'), {
      sort_field: field,
      sort_direction: direction,
      page: 1,
      search: searchTerm || undefined,
      status: selectedStatus !== 'all' ? selectedStatus : undefined,
      purpose: selectedPurpose && selectedPurpose !== '_empty_' ? selectedPurpose : undefined,
      date_from: dateFrom ? dateFrom.toISOString().split('T')[0] : undefined,
      date_to: dateTo ? dateTo.toISOString().split('T')[0] : undefined,
      per_page: pageFilters.per_page || 10,
    }, { preserveState: true, preserveScroll: true });
  };

  const handleAction = (action: string, item: any) => {
    setCurrentItem(item);
    if (action === 'edit') {
      setFormMode('edit');
      setIsFormModalOpen(true);
    }
    if (action === 'delete') {
      setIsDeleteModalOpen(true);
    }
    if (action === 'checkout') {
      handleCheckout(item);
    }
  };

  const handleAddNew = () => {
    setCurrentItem(null);
    setFormMode('create');
    setIsFormModalOpen(true);
  };

  const handleFormSubmit = (formData: any) => {
    const payload = {
      ...formData,
      check_out_at: formData.check_out_at || null,
      number_of_visitors: formData.number_of_visitors ? Number(formData.number_of_visitors) : 1,
    };

    const isDemo = globalSettings?.is_demo;

    if (formMode === 'create') {
      if (!isDemo) toast.loading(t('Logging visitor...'));
      router.post(route('hr.visitor-logs.store'), payload, {
        onSuccess: (page) => {
          setIsFormModalOpen(false);
          if (!isDemo) toast.dismiss();
          if (page.props.flash.success) toast.success(t(page.props.flash.success));
          else if (page.props.flash.error) toast.error(t(page.props.flash.error));
        },
        onError: (errors) => {
          if (!isDemo) toast.dismiss();
          toast.error(typeof errors === 'string' ? errors : t(`Failed to log visitor: ${Object.values(errors).join(', ')}`));
        },
      });
    } else {
      if (!isDemo) toast.loading(t('Updating visitor log...'));
      router.put(route('hr.visitor-logs.update', currentItem.id), payload, {
        onSuccess: (page) => {
          setIsFormModalOpen(false);
          if (!isDemo) toast.dismiss();
          if (page.props.flash.success) toast.success(t(page.props.flash.success));
          else if (page.props.flash.error) toast.error(t(page.props.flash.error));
        },
        onError: (errors) => {
          if (!isDemo) toast.dismiss();
          toast.error(typeof errors === 'string' ? errors : t(`Failed to update visitor log: ${Object.values(errors).join(', ')}`));
        },
      });
    }
  };

  const handleCheckout = (item: any) => {
    const isDemo = globalSettings?.is_demo;
    if (!isDemo) toast.loading(t('Checking out visitor...'));
    router.put(route('hr.visitor-logs.checkout', item.id), {}, {
      onSuccess: (page) => {
        if (!isDemo) toast.dismiss();
        if (page.props.flash.success) toast.success(t(page.props.flash.success));
        else if (page.props.flash.error) toast.error(t(page.props.flash.error));
      },
      onError: () => {
        if (!isDemo) toast.dismiss();
        toast.error(t('Failed to check out visitor'));
      },
    });
  };

  const handleDeleteConfirm = () => {
    const isDemo = globalSettings?.is_demo;
    if (!isDemo) toast.loading(t('Deleting visitor log...'));
    router.delete(route('hr.visitor-logs.destroy', currentItem.id), {
      onSuccess: (page) => {
        setIsDeleteModalOpen(false);
        if (!isDemo) toast.dismiss();
        if (page.props.flash.success) toast.success(t(page.props.flash.success));
        else if (page.props.flash.error) toast.error(t(page.props.flash.error));
      },
      onError: () => {
        if (!isDemo) toast.dismiss();
        toast.error(t('Failed to delete visitor log'));
      },
    });
  };

  const handleResetFilters = () => {
    setSearchTerm('');
    setSelectedStatus('all');
    setSelectedPurpose('_empty_');
    setDateFrom(undefined);
    setDateTo(undefined);
    router.get(route('hr.visitor-logs.index'));
  };

  const statusTabs = [
    { value: 'all', label: t('All'), icon: <LayoutGrid className="h-4 w-4" />, count: statusCounts.all ?? 0 },
    { value: 'checked_in', label: t('Checked In'), icon: <LogIn className="h-4 w-4" />, count: statusCounts.checked_in ?? 0 },
    { value: 'checked_out', label: t('Checked Out'), icon: <LogOut className="h-4 w-4" />, count: statusCounts.checked_out ?? 0 },
    { value: 'cancelled', label: t('Cancelled'), icon: <XCircle className="h-4 w-4" />, count: statusCounts.cancelled ?? 0 },
  ];

  const purposeFilterOptions = [
    { value: '_empty_', label: t('All Purposes') },
    ...(purposes || []).map((purpose: string) => ({ value: purpose, label: purpose })),
  ];

  const columns = [
    {
      key: 'visitor_name',
      label: t('Visitor'),
      sortable: true,
      render: (value: string, row: any) => (
        <div>
          <div className="font-medium">{value || '-'}</div>
          <div className="text-sm text-muted-foreground">{row.visitor_company || row.visitor_phone || ''}</div>
        </div>
      ),
    },
    {
      key: 'visitor_phone',
      label: t('Contact'),
      render: (value: string, row: any) => (
        <div className="text-sm">
          <div>{value || '-'}</div>
          {row.visitor_email && <div className="text-xs text-muted-foreground">{row.visitor_email}</div>}
        </div>
      ),
    },
    {
      key: 'vehicle_number',
      label: t('Vehicle / Car Number'),
      render: (value: string) => <span className="text-sm">{value || '-'}</span>,
    },
    {
      key: 'host.name',
      label: t('Person Seen'),
      render: (value: string) => <span className="text-sm font-medium">{value || '-'}</span>,
    },
    {
      key: 'purpose',
      label: t('Purpose'),
      sortable: true,
      render: (value: string) => <span className="text-sm">{value || '-'}</span>,
    },
    {
      key: 'check_in_at',
      label: t('Check In'),
      sortable: true,
      render: (value: any) => <span className="text-sm whitespace-nowrap">{formatDateTime(value)}</span>,
    },
    {
      key: 'check_out_at',
      label: t('Check Out'),
      sortable: true,
      render: (value: any) => <span className="text-sm whitespace-nowrap">{formatDateTime(value)}</span>,
    },
    {
      key: 'duration_minutes',
      label: t('Duration'),
      sortable: true,
      render: (value: any) => <span className="text-sm whitespace-nowrap">{formatDuration(value)}</span>,
    },
    {
      key: 'status',
      label: t('Status'),
      sortable: true,
      render: (value: string) => {
        const classes: Record<string, string> = {
          checked_in: 'bg-blue-50 text-blue-700 ring-blue-600/20',
          checked_out: 'bg-green-50 text-green-700 ring-green-600/20',
          cancelled: 'bg-red-50 text-red-700 ring-red-600/20',
        };
        return (
          <span className={`inline-flex items-center rounded-md px-2 py-1 text-xs font-medium capitalize ring-1 ring-inset ${classes[value] || classes.checked_in}`}>
            {String(value || '').replace('_', ' ')}
          </span>
        );
      },
    },
    {
      key: 'logged_by.name',
      label: t('Logged By'),
      render: (value: string) => <span className="text-sm">{value || '-'}</span>,
    },
  ];

  const actions = [
    {
      label: t('Check Out'),
      icon: 'LogOut',
      action: 'checkout',
      requiredPermission: 'checkout-visitors',
      condition: (row: any) => row.status === 'checked_in',
    },
    {
      label: t('Edit'),
      icon: 'Edit',
      action: 'edit',
      requiredPermission: 'edit-visitors',
    },
    {
      label: t('Delete'),
      icon: 'Trash2',
      action: 'delete',
      requiredPermission: 'delete-visitors',
    },
  ];

  const pageActions = canCreate ? [
    {
      label: t('Log Visitor'),
      icon: <Plus className="h-4 w-4 mr-2" />,
      variant: 'default' as const,
      onClick: handleAddNew,
    },
  ] : [];

  const idTypeOptions = ['National ID', 'Passport', "Driver's License", 'Other'].map((value) => ({ value, label: t(value) }));
  const purposeOptions = ['Meeting', 'Interview', 'Delivery', 'Vendor', 'Maintenance', 'Personal', 'Other'].map((value) => ({ value, label: t(value) }));

  return (
    <PageTemplate
      title={t('Visitors')}
      description={t('Log visitor details, the person being seen, and visit duration.')}
      url="/hr/visitor-logs"
      actions={pageActions}
      breadcrumbs={[
        { title: t('Dashboard'), href: route('dashboard') },
        { title: t('Workforce Management') },
        { title: t('Visitors') },
      ]}
      noPadding
    >
      <div className="bg-card dark:bg-card rounded-lg shadow mb-4 border">
        <SearchAndFilterBar
          searchTerm={searchTerm}
          onSearchChange={setSearchTerm}
          onSearch={handleSearch}
          filters={[
            {
              name: 'purpose',
              label: t('Purpose'),
              type: 'select',
              value: selectedPurpose,
              onChange: setSelectedPurpose,
              options: purposeFilterOptions,
              searchable: true,
            },
            {
              name: 'date_from',
              label: t('From'),
              type: 'date',
              value: dateFrom,
              onChange: setDateFrom,
            },
            {
              name: 'date_to',
              label: t('To'),
              type: 'date',
              value: dateTo,
              onChange: setDateTo,
            },
          ]}
          statusTabs={statusTabs}
          activeStatusTab={selectedStatus}
          onStatusTabChange={setSelectedStatus}
          hasActiveFilters={() => selectedStatus !== 'all' || selectedPurpose !== '_empty_' || !!dateFrom || !!dateTo || searchTerm !== ''}
          activeFilterCount={() =>
            (selectedStatus !== 'all' ? 1 : 0) +
            (selectedPurpose !== '_empty_' ? 1 : 0) +
            (dateFrom ? 1 : 0) +
            (dateTo ? 1 : 0) +
            (searchTerm !== '' ? 1 : 0)
          }
          onResetFilters={handleResetFilters}
        />
      </div>

      <div className="bg-card dark:bg-card rounded-lg shadow overflow-hidden">
        <CrudTable
          columns={columns}
          actions={actions}
          data={visitorLogs?.data || []}
          from={visitorLogs?.from || 1}
          onAction={handleAction}
          sortField={pageFilters.sort_field}
          sortDirection={pageFilters.sort_direction}
          onSort={handleSort}
          permissions={permissions}
          statusColors={{
            checked_in: 'bg-blue-50 text-blue-700',
            checked_out: 'bg-green-50 text-green-700',
            cancelled: 'bg-red-50 text-red-700',
          }}
        />

        <Pagination
          from={visitorLogs?.from || 0}
          to={visitorLogs?.to || 0}
          total={visitorLogs?.total || 0}
          links={visitorLogs?.links}
          entityName={t('visitor logs')}
          onPageChange={handlePageChange}
          currentPerPage={pageFilters.per_page?.toString() || '10'}
          onPerPageChange={(value) => {
            router.get(route('hr.visitor-logs.index'), {
              page: 1,
              per_page: parseInt(value),
              search: searchTerm || undefined,
              status: selectedStatus !== 'all' ? selectedStatus : undefined,
              purpose: selectedPurpose && selectedPurpose !== '_empty_' ? selectedPurpose : undefined,
              date_from: dateFrom ? dateFrom.toISOString().split('T')[0] : undefined,
              date_to: dateTo ? dateTo.toISOString().split('T')[0] : undefined,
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
              name: 'host_user_id',
              label: t('Person Being Seen'),
              type: 'select',
              required: true,
              placeholder: t('Select employee'),
              options: (employees || []).map((employee: any) => ({
                value: String(employee.id),
                label: employee.employee_id ? `${employee.name} (${employee.employee_id})` : employee.name,
              })),
              searchable: true,
            },
            {
              name: 'visitor_name',
              label: t('Visitor Name'),
              type: 'text',
              required: true,
              placeholder: t('Full name of visitor'),
            },
            {
              name: 'visitor_phone',
              label: t('Phone'),
              type: 'text',
              placeholder: t('Phone number'),
            },
            {
              name: 'visitor_email',
              label: t('Email'),
              type: 'email',
              placeholder: t('Email address'),
            },
            {
              name: 'visitor_company',
              label: t('Company'),
              type: 'text',
              placeholder: t('Visitor company / organization'),
            },
            {
              name: 'id_type',
              label: t('ID Type'),
              type: 'select',
              placeholder: t('Select ID type'),
              options: idTypeOptions,
            },
            {
              name: 'id_number',
              label: t('ID Number'),
              type: 'text',
              placeholder: t('ID / passport number'),
            },
            {
              name: 'purpose',
              label: t('Purpose'),
              type: 'select',
              required: true,
              placeholder: t('Select purpose'),
              options: purposeOptions,
            },
            {
              name: 'purpose_details',
              label: t('Purpose Details'),
              type: 'textarea',
              placeholder: t('Additional details about the visit'),
              conditional: (_mode: string, formData: any) => formData.purpose === 'Other',
            },
            {
              name: 'number_of_visitors',
              label: t('Number of Visitors'),
              type: 'number',
              defaultValue: 1,
              validation: { min: 1 },
            },
            {
              name: 'check_in_at',
              label: t('Check In'),
              type: 'custom',
              required: true,
              defaultValue: toDateTimeLocal(new Date().toISOString()),
              render: (field: any, formData: any, handleChange: any) => (
                <input
                  type="datetime-local"
                  value={formData[field.name] || ''}
                  onChange={(e) => handleChange(field.name, e.target.value)}
                  required
                  className="border-input flex h-9 w-full rounded-md border bg-transparent px-3 py-1 text-sm shadow-xs outline-none focus-visible:border-primary"
                />
              ),
            },
            {
              name: 'check_out_at',
              label: t('Check Out'),
              type: 'custom',
              render: (field: any, formData: any, handleChange: any) => (
                <input
                  type="datetime-local"
                  value={formData[field.name] || ''}
                  onChange={(e) => handleChange(field.name, e.target.value)}
                  className="border-input flex h-9 w-full rounded-md border bg-transparent px-3 py-1 text-sm shadow-xs outline-none focus-visible:border-primary"
                />
              ),
            },
            {
              name: 'badge_number',
              label: t('Badge Number'),
              type: 'text',
              placeholder: t('Visitor badge number'),
            },
            {
              name: 'vehicle_number',
              label: t('Vehicle Number'),
              type: 'text',
              placeholder: t('Vehicle plate number'),
            },
            {
              name: 'notes',
              label: t('Notes'),
              type: 'textarea',
              placeholder: t('Any additional notes'),
            },
            {
              name: 'status',
              label: t('Status'),
              type: 'select',
              options: [
                { value: 'checked_in', label: t('Checked In') },
                { value: 'checked_out', label: t('Checked Out') },
                { value: 'cancelled', label: t('Cancelled') },
              ],
              conditional: (mode: string) => mode === 'edit',
            },
          ],
          modalSize: 'lg',
          columns: 2,
        }}
        initialData={currentItem ? {
          ...currentItem,
          host_user_id: String(currentItem.host_user_id || ''),
          check_in_at: toDateTimeLocal(currentItem.check_in_at),
          check_out_at: toDateTimeLocal(currentItem.check_out_at),
          number_of_visitors: currentItem.number_of_visitors ?? 1,
        } : undefined}
        title={formMode === 'create' ? t('Log Visitor') : t('Edit Visitor Log')}
        mode={formMode}
      />

      <CrudDeleteModal
        isOpen={isDeleteModalOpen}
        onClose={() => setIsDeleteModalOpen(false)}
        onConfirm={handleDeleteConfirm}
        itemName={currentItem?.visitor_name || ''}
        entityName="visitor log"
      />
    </PageTemplate>
  );
}
