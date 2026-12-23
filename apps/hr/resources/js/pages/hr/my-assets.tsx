import { useState } from 'react';
import { router, usePage } from '@inertiajs/react';
import { useTranslation } from 'react-i18next';
import { CheckCircle2, Clock3, Eye, LayoutGrid, Package } from 'lucide-react';
import { PageTemplate } from '@/components/page-template';
import { Button } from '@/components/ui/button';
import { Pagination } from '@/components/ui/pagination';
import { SearchAndFilterBar } from '@/components/ui/search-and-filter-bar';
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog';
import { toast } from '@/components/custom-toast';

type AssetAssignmentRow = {
  id: number;
  checkout_date: string | null;
  expected_return_date: string | null;
  checkout_condition: string | null;
  is_acknowledged: boolean;
  acknowledged_at: string | null;
  policy: string;
  checklist: string[];
  asset: {
    name: string;
    asset_code: string | null;
    serial_number: string | null;
    type: string | null;
  } | null;
};

export default function MyAssets() {
  const { t } = useTranslation();
  const { assignments, filters: pageFilters = {}, statusCounts = {} } = usePage().props as any;
  const [searchTerm, setSearchTerm] = useState(pageFilters.search || '');
  const [selectedStatus, setSelectedStatus] = useState(pageFilters.status || 'all');
  const [selectedAssignment, setSelectedAssignment] = useState<AssetAssignmentRow | null>(null);
  const [acceptedPolicy, setAcceptedPolicy] = useState(false);
  const [acknowledgedItems, setAcknowledgedItems] = useState<number[]>([]);

  const applyFilters = (page = 1, perPage = pageFilters.per_page || 10) => {
    router.get(route('hr.my-assets.index'), {
      page,
      search: searchTerm || undefined,
      status: selectedStatus !== 'all' ? selectedStatus : undefined,
      per_page: perPage,
    }, { preserveState: true, preserveScroll: true });
  };

  const handleSearch = (event: React.FormEvent) => {
    event.preventDefault();
    applyFilters();
  };

  const handleStatusChange = (status: string) => {
    setSelectedStatus(status);
    router.get(route('hr.my-assets.index'), {
      page: 1,
      search: searchTerm || undefined,
      status: status !== 'all' ? status : undefined,
      per_page: pageFilters.per_page || 10,
    }, { preserveState: true, preserveScroll: true });
  };

  const openAssignment = (assignment: AssetAssignmentRow) => {
    setSelectedAssignment(assignment);
    setAcceptedPolicy(assignment.is_acknowledged);
    setAcknowledgedItems(assignment.is_acknowledged
      ? assignment.checklist.map((_, index) => index)
      : []);
  };

  const toggleChecklistItem = (itemIndex: number) => {
    setAcknowledgedItems((current) => current.includes(itemIndex)
      ? current.filter((index) => index !== itemIndex)
      : [...current, itemIndex]);
  };

  const acknowledgeAsset = () => {
    if (!selectedAssignment) return;

    if (!acceptedPolicy || acknowledgedItems.length !== selectedAssignment.checklist.length) {
      toast.error(t('Accept the asset policy and confirm every checklist item.'));
      return;
    }

    router.post(route('hr.asset-assignments.acknowledge', selectedAssignment.id), {
      accepted_policy: true,
      checklist_acknowledgments: acknowledgedItems,
    }, {
      preserveScroll: true,
      onSuccess: (page) => {
        const flash = page.props.flash as { success?: string; error?: string } | undefined;
        if (flash?.success) toast.success(t(flash.success));
        else if (flash?.error) toast.error(t(flash.error));
        setSelectedAssignment(null);
      },
      onError: (errors) => {
        const message = Object.values(errors)[0];
        toast.error(typeof message === 'string'
          ? t(message)
          : t('Unable to record asset acceptance. Please try again.'));
      },
    });
  };

  const resetFilters = () => {
    setSearchTerm('');
    setSelectedStatus('all');
    router.get(route('hr.my-assets.index'));
  };

  const handlePageChange = (url: string) => {
    const page = new URL(url, window.location.origin).searchParams.get('page') || '1';
    applyFilters(Number(page));
  };

  const statusTabs = [
    { value: 'all', label: t('All'), icon: <LayoutGrid className="h-4 w-4" />, count: statusCounts.all ?? 0 },
    { value: 'awaiting_acceptance', label: t('Awaiting Acceptance'), icon: <Clock3 className="h-4 w-4" />, count: statusCounts.awaiting_acceptance ?? 0 },
    { value: 'acknowledged', label: t('Acknowledged'), icon: <CheckCircle2 className="h-4 w-4" />, count: statusCounts.acknowledged ?? 0 },
  ];

  const rows = (assignments?.data || []) as AssetAssignmentRow[];

  return (
    <PageTemplate
      title={t('My Assigned Assets')}
      description={t('View assets assigned to you, review each asset policy, and acknowledge receipt.')}
      url="/hr/my-assets"
      breadcrumbs={[
        { title: t('Dashboard'), href: route('dashboard') },
        { title: t('My Assigned Assets') },
      ]}
      noPadding
    >
      <div className="mb-4 rounded-lg border bg-card shadow">
        <SearchAndFilterBar
          searchTerm={searchTerm}
          onSearchChange={setSearchTerm}
          onSearch={handleSearch}
          filters={[]}
          statusTabs={statusTabs}
          activeStatusTab={selectedStatus}
          onStatusTabChange={handleStatusChange}
          hasActiveFilters={() => selectedStatus !== 'all' || searchTerm !== ''}
          activeFilterCount={() => (selectedStatus !== 'all' ? 1 : 0) + (searchTerm !== '' ? 1 : 0)}
          onResetFilters={resetFilters}
        />
      </div>

      <div className="overflow-hidden rounded-lg border bg-card shadow">
        <div className="overflow-x-auto">
          <table className="w-full text-left text-sm">
            <thead className="border-b bg-muted/40 text-xs uppercase text-muted-foreground">
              <tr>
                <th className="px-4 py-3">{t('#')}</th>
                <th className="px-4 py-3">{t('Asset')}</th>
                <th className="px-4 py-3">{t('Assigned')}</th>
                <th className="px-4 py-3">{t('Condition')}</th>
                <th className="px-4 py-3">{t('Acceptance')}</th>
                <th className="px-4 py-3 text-right">{t('Actions')}</th>
              </tr>
            </thead>
            <tbody className="divide-y">
              {rows.length === 0 ? (
                <tr>
                  <td colSpan={6} className="px-4 py-12 text-center text-muted-foreground">
                    <Package className="mx-auto mb-2 h-8 w-8 opacity-40" />
                    {t('No assets are currently assigned to you.')}
                  </td>
                </tr>
              ) : rows.map((assignment) => (
                <tr key={assignment.id} className="hover:bg-muted/30">
                  <td className="whitespace-nowrap px-4 py-3">{assignment.id}</td>
                  <td className="px-4 py-3">
                    <div className="font-medium">{assignment.asset?.name || t('Assigned asset')}</div>
                    <div className="text-xs text-muted-foreground">
                      {[assignment.asset?.type, assignment.asset?.asset_code, assignment.asset?.serial_number]
                        .filter(Boolean).join(' · ') || '-'}
                    </div>
                    {assignment.expected_return_date && (
                      <div className="mt-1 text-xs text-muted-foreground">
                        {t('Expected return')}: {assignment.expected_return_date}
                      </div>
                    )}
                  </td>
                  <td className="whitespace-nowrap px-4 py-3">{assignment.checkout_date || '-'}</td>
                  <td className="px-4 py-3">{assignment.checkout_condition ? t(assignment.checkout_condition) : '-'}</td>
                  <td className="px-4 py-3">
                    {assignment.is_acknowledged ? (
                      <span className="inline-flex items-center gap-1 rounded-full bg-green-50 px-2.5 py-1 text-xs font-medium text-green-700 dark:bg-green-950/30 dark:text-green-300">
                        <CheckCircle2 className="h-3.5 w-3.5" /> {t('Acknowledged')}
                      </span>
                    ) : (
                      <span className="inline-flex rounded-full bg-amber-50 px-2.5 py-1 text-xs font-medium text-amber-800 dark:bg-amber-950/30 dark:text-amber-200">
                        {t('Awaiting acceptance')}
                      </span>
                    )}
                  </td>
                  <td className="whitespace-nowrap px-4 py-3 text-right">
                    <Button type="button" size="sm" variant="outline" onClick={() => openAssignment(assignment)}>
                      <Eye className="mr-2 h-4 w-4" />
                      {assignment.is_acknowledged ? t('View') : t('Review & Accept')}
                    </Button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>

        <Pagination
          from={assignments?.from || 0}
          to={assignments?.to || 0}
          total={assignments?.total || 0}
          links={assignments?.links}
          entityName={t('assets')}
          onPageChange={handlePageChange}
          currentPerPage={pageFilters.per_page?.toString() || '10'}
          onPerPageChange={(value) => applyFilters(1, Number(value))}
        />
      </div>

      <Dialog
        open={Boolean(selectedAssignment)}
        onOpenChange={(open) => {
          if (!open) setSelectedAssignment(null);
        }}
      >
        {selectedAssignment && (
          <DialogContent className="max-h-[90vh] max-w-2xl overflow-y-auto">
            <DialogHeader>
              <DialogTitle>{selectedAssignment.asset?.name || t('Assigned asset')}</DialogTitle>
              <DialogDescription>
                {t('Review the assigned asset details, its use policy, and the receipt checklist.')}
              </DialogDescription>
            </DialogHeader>

            <div className="space-y-4">
              <div className="grid gap-3 rounded-lg bg-muted/40 p-4 text-sm sm:grid-cols-2">
                <p><span className="font-medium">{t('Asset type')}:</span> {selectedAssignment.asset?.type || '-'}</p>
                <p><span className="font-medium">{t('Asset code')}:</span> {selectedAssignment.asset?.asset_code || '-'}</p>
                <p><span className="font-medium">{t('Assigned')}:</span> {selectedAssignment.checkout_date || '-'}</p>
                <p><span className="font-medium">{t('Condition')}:</span> {selectedAssignment.checkout_condition ? t(selectedAssignment.checkout_condition) : '-'}</p>
                {selectedAssignment.expected_return_date && (
                  <p><span className="font-medium">{t('Expected return')}:</span> {selectedAssignment.expected_return_date}</p>
                )}
              </div>

              <section className="rounded-lg border p-4">
                <h3 className="text-sm font-semibold">{t('Asset use policy')}</h3>
                <p className="mt-2 whitespace-pre-wrap text-sm text-muted-foreground">{selectedAssignment.policy}</p>
              </section>

              <section className="space-y-3">
                <h3 className="text-sm font-semibold">{t('Receipt checklist')}</h3>
                {selectedAssignment.checklist.map((item, index) => (
                  <label key={`${selectedAssignment.id}-${index}`} className="flex items-start gap-2 text-sm">
                    <input
                      type="checkbox"
                      className="mt-1"
                      checked={selectedAssignment.is_acknowledged || acknowledgedItems.includes(index)}
                      disabled={selectedAssignment.is_acknowledged}
                      onChange={() => toggleChecklistItem(index)}
                    />
                    <span>{item}</span>
                  </label>
                ))}
              </section>

              {!selectedAssignment.is_acknowledged && (
                <label className="flex items-start gap-2 border-t pt-4 text-sm font-medium">
                  <input
                    type="checkbox"
                    className="mt-1"
                    checked={acceptedPolicy}
                    onChange={(event) => setAcceptedPolicy(event.target.checked)}
                  />
                  <span>{t('I have read, understand, and agree to follow this asset policy.')}</span>
                </label>
              )}
              {selectedAssignment.is_acknowledged && selectedAssignment.acknowledged_at && (
                <p className="text-sm text-green-700 dark:text-green-300">
                  {t('Acknowledged')}: {selectedAssignment.acknowledged_at}
                </p>
              )}
            </div>

            <DialogFooter>
              {!selectedAssignment.is_acknowledged && (
                <Button
                  type="button"
                  disabled={!acceptedPolicy || acknowledgedItems.length !== selectedAssignment.checklist.length}
                  onClick={acknowledgeAsset}
                >
                  {t('Accept and acknowledge receipt')}
                </Button>
              )}
            </DialogFooter>
          </DialogContent>
        )}
      </Dialog>
    </PageTemplate>
  );
}
