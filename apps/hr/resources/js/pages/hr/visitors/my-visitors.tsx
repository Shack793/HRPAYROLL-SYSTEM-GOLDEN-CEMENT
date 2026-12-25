import { CrudTable } from '@/components/CrudTable';
import { CrudFormModal } from '@/components/CrudFormModal';
import { PageTemplate } from '@/components/page-template';
import { Pagination } from '@/components/ui/pagination';
import { SearchAndFilterBar } from '@/components/ui/search-and-filter-bar';
import { toast } from '@/components/custom-toast';
import { router, usePage } from '@inertiajs/react';
import { LayoutGrid, LogIn, LogOut, Plus, XCircle } from 'lucide-react';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';

interface VisitorLogRow {
    id: number | string;
    visitor_name?: string | null;
    visitor_company?: string | null;
    visitor_phone?: string | null;
    visitor_email?: string | null;
    vehicle_number?: string | null;
    purpose?: string | null;
    check_in_at?: string | null;
    check_out_at?: string | null;
    duration_minutes?: number | string | null;
    status?: string | null;
    logged_by?: { name?: string | null } | null;
}

const toDateTimeLocal = (value: any) => {
    if (!value) return '';
    return String(value).slice(0, 16).replace(' ', 'T');
};

interface VisitorLogsPage {
    data?: VisitorLogRow[];
    from?: number;
    to?: number;
    total?: number;
    links?: { url?: string | null; label?: string; active?: boolean }[];
}

interface MyVisitorsFilters {
    search?: string;
    status?: string;
    purpose?: string;
    date_from?: string;
    date_to?: string;
    per_page?: number | string;
    sort_field?: string;
    sort_direction?: 'asc' | 'desc';
}

interface MyVisitorsPageProps {
    visitorLogs?: VisitorLogsPage;
    purposes?: string[];
    filters?: MyVisitorsFilters;
    statusCounts?: Record<string, number>;
}

type AppSettingsWindow = Window & {
    appSettings?: {
        formatDateTimeSimple?: (value: string, includeTime?: boolean) => string;
    };
};

const formatDateTime = (value: string | null | undefined) => {
    if (!value) return '-';
    const settings = (window as AppSettingsWindow).appSettings;
    return settings?.formatDateTimeSimple?.(value, true) || value;
};

const formatDuration = (minutes: number | string | null | undefined) => {
    if (minutes === null || minutes === undefined) return '-';
    const total = Number(minutes);
    const hours = Math.floor(total / 60);
    const mins = total % 60;
    if (hours > 0) return `${hours}h ${mins}m`;
    return `${mins}m`;
};

export default function MyVisitors() {
    const { t } = useTranslation();
    const { visitorLogs, purposes = [], filters: pageFilters = {}, statusCounts = {}, globalSettings } = usePage().props as unknown as MyVisitorsPageProps & { globalSettings?: { is_demo?: boolean } };

    const [isFormModalOpen, setIsFormModalOpen] = useState(false);
    const [searchTerm, setSearchTerm] = useState(pageFilters.search || '');
    const [selectedStatus, setSelectedStatus] = useState(pageFilters.status || 'all');
    const [selectedPurpose, setSelectedPurpose] = useState(pageFilters.purpose || '_empty_');
    const [dateFrom, setDateFrom] = useState<Date | undefined>(pageFilters.date_from ? new Date(pageFilters.date_from) : undefined);
    const [dateTo, setDateTo] = useState<Date | undefined>(pageFilters.date_to ? new Date(pageFilters.date_to) : undefined);

    const applyFilters = () => {
        router.get(
            route('hr.my-visitors.index'),
            {
                page: 1,
                search: searchTerm || undefined,
                status: selectedStatus !== 'all' ? selectedStatus : undefined,
                purpose: selectedPurpose && selectedPurpose !== '_empty_' ? selectedPurpose : undefined,
                date_from: dateFrom ? dateFrom.toISOString().split('T')[0] : undefined,
                date_to: dateTo ? dateTo.toISOString().split('T')[0] : undefined,
                per_page: pageFilters.per_page || 10,
                sort_field: pageFilters.sort_field || undefined,
                sort_direction: pageFilters.sort_direction || undefined,
            },
            { preserveState: true, preserveScroll: true },
        );
    };

    const handleSearch = (e: React.FormEvent) => {
        e.preventDefault();
        applyFilters();
    };

    const handlePageChange = (url: string) => {
        const page = new URL(url).searchParams.get('page') || '1';
        router.get(
            route('hr.my-visitors.index'),
            {
                page,
                search: searchTerm || undefined,
                status: selectedStatus !== 'all' ? selectedStatus : undefined,
                purpose: selectedPurpose && selectedPurpose !== '_empty_' ? selectedPurpose : undefined,
                date_from: dateFrom ? dateFrom.toISOString().split('T')[0] : undefined,
                date_to: dateTo ? dateTo.toISOString().split('T')[0] : undefined,
                per_page: pageFilters.per_page || 10,
                sort_field: pageFilters.sort_field || undefined,
                sort_direction: pageFilters.sort_direction || undefined,
            },
            { preserveState: true, preserveScroll: true },
        );
    };

    const handleSort = (field: string) => {
        const direction = pageFilters.sort_field === field && pageFilters.sort_direction === 'asc' ? 'desc' : 'asc';
        router.get(
            route('hr.my-visitors.index'),
            {
                sort_field: field,
                sort_direction: direction,
                page: 1,
                search: searchTerm || undefined,
                status: selectedStatus !== 'all' ? selectedStatus : undefined,
                purpose: selectedPurpose && selectedPurpose !== '_empty_' ? selectedPurpose : undefined,
                date_from: dateFrom ? dateFrom.toISOString().split('T')[0] : undefined,
                date_to: dateTo ? dateTo.toISOString().split('T')[0] : undefined,
                per_page: pageFilters.per_page || 10,
            },
            { preserveState: true, preserveScroll: true },
        );
    };

    const handleResetFilters = () => {
        setSearchTerm('');
        setSelectedStatus('all');
        setSelectedPurpose('_empty_');
        setDateFrom(undefined);
        setDateTo(undefined);
        router.get(route('hr.my-visitors.index'));
    };

    const handleFormSubmit = (formData: any) => {
        const isDemo = globalSettings?.is_demo;
        const payload = {
            ...formData,
            check_out_at: formData.check_out_at || null,
            number_of_visitors: formData.number_of_visitors ? Number(formData.number_of_visitors) : 1,
        };

        if (!isDemo) toast.loading(t('Logging visitor...'));
        router.post(route('hr.my-visitors.store'), payload, {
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
    };

    const idTypeOptions = ['National ID', 'Passport', "Driver's License", 'Other'].map((value) => ({ value, label: t(value) }));
    const purposeOptions = ['Meeting', 'Interview', 'Delivery', 'Vendor', 'Maintenance', 'Personal', 'Other'].map((value) => ({ value, label: t(value) }));

    const pageActions = [
        {
            label: t('Log Visitor'),
            icon: <Plus className="mr-2 h-4 w-4" />,
            variant: 'default' as const,
            onClick: () => setIsFormModalOpen(true),
        },
    ];

    const statusTabs = [
        { value: 'all', label: t('All'), icon: <LayoutGrid className="h-4 w-4" />, count: statusCounts.all ?? 0 },
        { value: 'checked_in', label: t('Checked In'), icon: <LogIn className="h-4 w-4" />, count: statusCounts.checked_in ?? 0 },
        { value: 'checked_out', label: t('Checked Out'), icon: <LogOut className="h-4 w-4" />, count: statusCounts.checked_out ?? 0 },
        { value: 'cancelled', label: t('Cancelled'), icon: <XCircle className="h-4 w-4" />, count: statusCounts.cancelled ?? 0 },
    ];

    const purposeFilterOptions = [
        { value: '_empty_', label: t('All Purposes') },
        ...purposes.map((purpose: string) => ({ value: purpose, label: purpose })),
    ];

    const columns = [
        {
            key: 'visitor_name',
            label: t('Visitor'),
            sortable: true,
            render: (value: string | null | undefined, row: VisitorLogRow) => (
                <div>
                    <div className="font-medium">{value || '-'}</div>
                    <div className="text-muted-foreground text-sm">{row.visitor_company || row.visitor_phone || ''}</div>
                </div>
            ),
        },
        {
            key: 'visitor_phone',
            label: t('Contact'),
            render: (value: string | null | undefined, row: VisitorLogRow) => (
                <div className="text-sm">
                    <div>{value || '-'}</div>
                    {row.visitor_email && <div className="text-xs text-muted-foreground">{row.visitor_email}</div>}
                </div>
            ),
        },
        {
            key: 'vehicle_number',
            label: t('Vehicle / Car Number'),
            render: (value: string | null | undefined) => <span className="text-sm">{value || '-'}</span>,
        },
        {
            key: 'purpose',
            label: t('Purpose'),
            sortable: true,
            render: (value: string | null | undefined) => <span className="text-sm">{value || '-'}</span>,
        },
        {
            key: 'check_in_at',
            label: t('Check In'),
            sortable: true,
            render: (value: string | null | undefined) => <span className="text-sm whitespace-nowrap">{formatDateTime(value)}</span>,
        },
        {
            key: 'check_out_at',
            label: t('Check Out'),
            sortable: true,
            render: (value: string | null | undefined) => <span className="text-sm whitespace-nowrap">{formatDateTime(value)}</span>,
        },
        {
            key: 'duration_minutes',
            label: t('Duration'),
            sortable: true,
            render: (value: number | string | null | undefined) => <span className="text-sm whitespace-nowrap">{formatDuration(value)}</span>,
        },
        {
            key: 'status',
            label: t('Status'),
            sortable: true,
            render: (value: string | null | undefined) => {
                const classes: Record<string, string> = {
                    checked_in: 'bg-blue-50 text-blue-700 ring-blue-600/20',
                    checked_out: 'bg-green-50 text-green-700 ring-green-600/20',
                    cancelled: 'bg-red-50 text-red-700 ring-red-600/20',
                };
                const status = value || 'checked_in';
                return (
                    <span
                        className={`inline-flex items-center rounded-md px-2 py-1 text-xs font-medium capitalize ring-1 ring-inset ${classes[status] || classes.checked_in}`}
                    >
                        {status.replace('_', ' ')}
                    </span>
                );
            },
        },
        {
            key: 'logged_by.name',
            label: t('Logged By'),
            render: (value: string | null | undefined) => <span className="text-sm">{value || '-'}</span>,
        },
    ];

    return (
        <PageTemplate
            title={t('My Visitors')}
            description={t('Visitors hosted by you and their visit history.')}
            url="/hr/my-visitors"
            actions={pageActions}
            breadcrumbs={[{ title: t('Dashboard'), href: route('dashboard') }, { title: t('My Visitors') }]}
            noPadding
        >
            <div className="bg-card dark:bg-card mb-4 rounded-lg border shadow">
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

            <div className="bg-card dark:bg-card overflow-hidden rounded-lg shadow">
                <CrudTable
                    columns={columns}
                    actions={[]}
                    data={visitorLogs?.data || []}
                    from={visitorLogs?.from || 1}
                    onAction={() => {}}
                    sortField={pageFilters.sort_field}
                    sortDirection={pageFilters.sort_direction}
                    onSort={handleSort}
                    permissions={[]}
                    showActions={false}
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
                    entityName={t('visitors')}
                    onPageChange={handlePageChange}
                    currentPerPage={pageFilters.per_page?.toString() || '10'}
                    onPerPageChange={(value) => {
                        router.get(
                            route('hr.my-visitors.index'),
                            {
                                page: 1,
                                per_page: parseInt(value),
                                search: searchTerm || undefined,
                                status: selectedStatus !== 'all' ? selectedStatus : undefined,
                                purpose: selectedPurpose && selectedPurpose !== '_empty_' ? selectedPurpose : undefined,
                                date_from: dateFrom ? dateFrom.toISOString().split('T')[0] : undefined,
                                date_to: dateTo ? dateTo.toISOString().split('T')[0] : undefined,
                                sort_field: pageFilters.sort_field || undefined,
                                sort_direction: pageFilters.sort_direction || undefined,
                            },
                            { preserveState: true, preserveScroll: true },
                        );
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
                            name: 'visitor_name',
                            label: t('Visitor Name'),
                            type: 'text',
                            required: true,
                            placeholder: t('Full name of visitor'),
                        },
                        {
                            name: 'visitor_company',
                            label: t('Company'),
                            type: 'text',
                            placeholder: t('Visitor company / organization'),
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
                            name: 'vehicle_number',
                            label: t('Vehicle / Car Number'),
                            type: 'text',
                            placeholder: t('Vehicle plate number, if applicable'),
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
                            name: 'notes',
                            label: t('Notes'),
                            type: 'textarea',
                            placeholder: t('Any additional notes'),
                        },
                    ],
                    modalSize: 'lg',
                    columns: 2,
                }}
                title={t('Log Visitor')}
                mode="create"
            />
        </PageTemplate>
    );
}
