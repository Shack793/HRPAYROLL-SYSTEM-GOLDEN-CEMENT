import { useState } from 'react';
import { PageTemplate } from '@/components/page-template';
import { usePage, router } from '@inertiajs/react';
import { Edit, Lock, Search, Tag, Trash2, X } from 'lucide-react';
import { hasPermission } from '@/utils/authorization';
import { CrudDeleteModal } from '@/components/CrudDeleteModal';
import { toast } from '@/components/custom-toast';
import { useTranslation } from 'react-i18next';
import { Pagination } from '@/components/ui/pagination';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Textarea } from '@/components/ui/textarea';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';

export default function HrTypes() {
  const { t } = useTranslation();
  const { auth, hrTypes, categories = [], filters: pageFilters = {}, globalSettings } = usePage().props as any;
  const permissions = auth?.permissions || [];

  const activeCategory = pageFilters.category || 'assessment';
  const [selectedCategory, setSelectedCategory] = useState(activeCategory);
  const [searchTerm, setSearchTerm] = useState(pageFilters.search || '');
  const [selectedStatus, setSelectedStatus] = useState(pageFilters.status || 'all');
  const [isDeleteModalOpen, setIsDeleteModalOpen] = useState(false);
  const [currentItem, setCurrentItem] = useState<any>(null);
  const [formMode, setFormMode] = useState<'create' | 'edit'>('create');
  const [formData, setFormData] = useState({
    category: activeCategory,
    name: '',
    description: '',
    status: 'active',
  });
  const [formErrors, setFormErrors] = useState<any>({});

  const canCreate = hasPermission(permissions, 'create-hr-types');
  const canEdit = hasPermission(permissions, 'edit-hr-types');
  const canDelete = hasPermission(permissions, 'delete-hr-types');

  const categoryLabel = (value: string) =>
    categories.find((category: any) => category.value === value)?.label || value;

  const resetForm = (category = selectedCategory) => {
    setFormData({ category, name: '', description: '', status: 'active' });
    setFormErrors({});
    setFormMode('create');
    setCurrentItem(null);
  };

  const loadItemForEdit = (item: any) => {
    setFormData({
      category: item.category || selectedCategory,
      name: item.name || '',
      description: item.description || '',
      status: item.status || 'active',
    });
    setFormMode('edit');
    setCurrentItem(item);
    setFormErrors({});
    window.scrollTo({ top: 0, behavior: 'smooth' });
  };

  const applyFilters = (overrides: Record<string, any> = {}) => {
    router.get(route('hr.hr-types.index'), {
      category: selectedCategory,
      page: 1,
      search: searchTerm || undefined,
      status: selectedStatus !== 'all' ? selectedStatus : undefined,
      sort_field: pageFilters.sort_field || undefined,
      sort_direction: pageFilters.sort_direction || undefined,
      per_page: pageFilters.per_page || 10,
      ...overrides,
    }, { preserveState: true, preserveScroll: true });
  };

  const handleCategoryChange = (category: string) => {
    setSelectedCategory(category);
    resetForm(category);
    router.get(route('hr.hr-types.index'), {
      category,
      page: 1,
      per_page: pageFilters.per_page || 10,
    }, { preserveState: true, preserveScroll: true });
  };

  const handleSearch = (e: React.FormEvent | React.MouseEvent) => {
    e.preventDefault();
    applyFilters();
  };

  const handleResetFilters = () => {
    setSearchTerm('');
    setSelectedStatus('all');
    applyFilters({ search: undefined, status: undefined });
  };

  const handleSort = (field: string) => {
    const direction = pageFilters.sort_field === field && pageFilters.sort_direction === 'asc' ? 'desc' : 'asc';
    applyFilters({ sort_field: field, sort_direction: direction });
  };

  const handleFormSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    setFormErrors({});

    const errors: any = {};
    if (!formData.category) errors.category = t('Category is required');
    if (!formData.name.trim()) errors.name = t('Type name is required');
    if (Object.keys(errors).length > 0) {
      setFormErrors(errors);
      return;
    }

    const options = {
      onSuccess: (page: any) => {
        if (!globalSettings?.is_demo) toast.dismiss();
        if (page.props.flash.success) {
          toast.success(t(page.props.flash.success));
          resetForm(formData.category);
        } else if (page.props.flash.error) {
          toast.error(t(page.props.flash.error));
        }
      },
      onError: (errors: any) => {
        if (!globalSettings?.is_demo) toast.dismiss();
        setFormErrors(errors);
        toast.error(typeof errors === 'string' ? t(errors) : t('Please check the form for errors'));
      },
    };

    if (!globalSettings?.is_demo) {
      toast.loading(formMode === 'create' ? t('Creating HR type...') : t('Updating HR type...'));
    }

    if (formMode === 'create') {
      router.post(route('hr.hr-types.store'), formData, options);
    } else {
      router.put(route('hr.hr-types.update', currentItem.id), formData, options);
    }
  };

  const handleDeleteConfirm = () => {
    if (!globalSettings?.is_demo) toast.loading(t('Deleting HR type...'));
    router.delete(route('hr.hr-types.destroy', currentItem.id), {
      onSuccess: (page) => {
        setIsDeleteModalOpen(false);
        if (!globalSettings?.is_demo) toast.dismiss();
        if (page.props.flash.success) toast.success(t(page.props.flash.success));
        else if (page.props.flash.error) toast.error(t(page.props.flash.error));
      },
      onError: (errors) => {
        if (!globalSettings?.is_demo) toast.dismiss();
        toast.error(typeof errors === 'string' ? t(errors) : t('Failed to delete HR type'));
      },
    });
  };

  const handleToggleStatus = (item: any) => {
    if (!globalSettings?.is_demo) toast.loading(t('Updating status...'));
    router.put(route('hr.hr-types.toggle-status', item.id), {}, {
      onSuccess: (page) => {
        if (!globalSettings?.is_demo) toast.dismiss();
        if (page.props.flash.success) toast.success(t(page.props.flash.success));
        else if (page.props.flash.error) toast.error(t(page.props.flash.error));
      },
      onError: () => {
        if (!globalSettings?.is_demo) toast.dismiss();
        toast.error(t('Failed to update HR type status'));
      },
    });
  };

  const breadcrumbs = [
    { title: t('Dashboard'), href: route('dashboard') },
    { title: t('Organization Structure') },
    { title: t('HR Types') },
  ];

  const isFilterActive = searchTerm || selectedStatus !== 'all';

  return (
    <PageTemplate
      title={t('HR Types')}
      description={t('Configure assessment, warning, termination, and complaint types used across HR forms.')}
      url="/hr/hr-types"
      breadcrumbs={breadcrumbs}
      noPadding
    >
      <div className="grid grid-cols-1 lg:grid-cols-3 gap-6">
        <div className="lg:col-span-1">
          <div className="bg-card dark:bg-muted rounded-lg shadow-sm border border-border sticky top-4">
            <div className="p-6 border-b border-border">
              <h2 className="text-lg font-semibold text-foreground">
                {formMode === 'create' ? t('Add New Type') : t('Edit Type')}
              </h2>
              <p className="text-sm text-muted-foreground mt-1">
                {t('These options appear in the matching HR forms.')}
              </p>
            </div>

            <form onSubmit={handleFormSubmit} className="p-6 space-y-4">
              <div className="space-y-2">
                <Label required>{t('Category')}</Label>
                <Select
                  value={formData.category}
                  onValueChange={(value) => setFormData({ ...formData, category: value })}
                  disabled={!canCreate && !canEdit}
                >
                  <SelectTrigger className={formErrors.category ? 'border-red-500' : ''}>
                    <SelectValue placeholder={t('Select category')} />
                  </SelectTrigger>
                  <SelectContent>
                    {categories.map((category: any) => (
                      <SelectItem key={category.value} value={category.value}>
                        {t(category.label)}
                      </SelectItem>
                    ))}
                  </SelectContent>
                </Select>
                {formErrors.category && <p className="text-sm text-red-500">{formErrors.category}</p>}
              </div>

              <div className="space-y-2">
                <Label required>{t('Type Name')}</Label>
                <Input
                  value={formData.name}
                  onChange={(e) => setFormData({ ...formData, name: e.target.value })}
                  placeholder={t('e.g. Technical Skills Assessment')}
                  className={formErrors.name ? 'border-red-500' : ''}
                  disabled={!canCreate && !canEdit}
                  required
                />
                {formErrors.name && <p className="text-sm text-red-500">{formErrors.name}</p>}
              </div>

              <div className="space-y-2">
                <Label>{t('Description')}</Label>
                <Textarea
                  value={formData.description}
                  onChange={(e) => setFormData({ ...formData, description: e.target.value })}
                  placeholder={t('Optional description')}
                  rows={3}
                  disabled={!canCreate && !canEdit}
                />
              </div>

              <div className="space-y-2">
                <Label required>{t('Status')}</Label>
                <Select
                  value={formData.status}
                  onValueChange={(value) => setFormData({ ...formData, status: value })}
                  disabled={!canCreate && !canEdit}
                >
                  <SelectTrigger>
                    <SelectValue placeholder={t('Select status')} />
                  </SelectTrigger>
                  <SelectContent>
                    <SelectItem value="active">{t('Active')}</SelectItem>
                    <SelectItem value="inactive">{t('Inactive')}</SelectItem>
                  </SelectContent>
                </Select>
              </div>

              <div className="flex items-center gap-3 pt-4 border-t border-border">
                {(canCreate || canEdit) && (
                  <Button type="submit" className="flex-1">
                    {formMode === 'create' ? t('Add Type') : t('Update Type')}
                  </Button>
                )}
                {formMode === 'edit' && (
                  <Button type="button" variant="outline" onClick={() => resetForm()}>
                    {t('Cancel')}
                  </Button>
                )}
              </div>
            </form>
          </div>
        </div>

        <div className="lg:col-span-2 space-y-4">
          <div className="bg-card dark:bg-muted rounded-lg shadow-sm border border-border p-2">
            <div className="flex flex-wrap gap-2">
              {categories.map((category: any) => (
                <button
                  key={category.value}
                  type="button"
                  onClick={() => handleCategoryChange(category.value)}
                  className={`rounded-md px-3 py-2 text-sm font-medium transition-colors ${
                    selectedCategory === category.value
                      ? 'bg-primary text-primary-foreground'
                      : 'text-muted-foreground hover:bg-muted'
                  }`}
                >
                  {t(category.label)}
                  <span className="ml-2 rounded-full bg-black/10 px-2 py-0.5 text-xs">{category.count}</span>
                </button>
              ))}
            </div>
          </div>

          <div className="bg-card dark:bg-muted rounded-lg shadow-sm border border-border p-4">
            <div className="flex flex-col gap-3 md:flex-row">
              <div className="relative flex-1">
                <Search className="absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-muted-foreground" />
                <Input
                  value={searchTerm}
                  onChange={(e) => setSearchTerm(e.target.value)}
                  onKeyDown={(e) => e.key === 'Enter' && handleSearch(e)}
                  placeholder={t('Search types...')}
                  className="pl-10"
                />
              </div>
              <Select value={selectedStatus} onValueChange={setSelectedStatus}>
                <SelectTrigger className="md:w-44">
                  <SelectValue placeholder={t('All Statuses')} />
                </SelectTrigger>
                <SelectContent>
                  <SelectItem value="all">{t('All Statuses')}</SelectItem>
                  <SelectItem value="active">{t('Active')}</SelectItem>
                  <SelectItem value="inactive">{t('Inactive')}</SelectItem>
                </SelectContent>
              </Select>
              <Button onClick={handleSearch}>{t('Search')}</Button>
              {isFilterActive && (
                <Button variant="outline" onClick={handleResetFilters}>
                  <X className="h-4 w-4 mr-2" />
                  {t('Reset')}
                </Button>
              )}
            </div>
          </div>

          <div className="bg-card dark:bg-muted rounded-lg shadow-sm border border-border overflow-hidden">
            {(hrTypes?.data || []).length > 0 ? (
              <>
                <div className="overflow-x-auto">
                  <table className="min-w-full divide-y divide-border">
                    <thead className="bg-surface-2 dark:bg-card">
                      <tr>
                        <th className="px-4 py-3 text-left text-xs font-medium text-muted-foreground">
                          <button className="flex items-center gap-1" onClick={() => handleSort('name')}>
                            {t('Name')}
                            {pageFilters.sort_field === 'name' ? (pageFilters.sort_direction === 'asc' ? ' ↑' : ' ↓') : <span className="opacity-40">↕</span>}
                          </button>
                        </th>
                        <th className="px-4 py-3 text-left text-xs font-medium text-muted-foreground">{t('Category')}</th>
                        <th className="px-4 py-3 text-left text-xs font-medium text-muted-foreground">{t('Status')}</th>
                        <th className="px-4 py-3 text-right text-xs font-medium text-muted-foreground">{t('Actions')}</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-border bg-card dark:bg-muted">
                      {(hrTypes?.data || []).map((item: any) => (
                        <tr key={item.id} className="hover:bg-surface-2 dark:hover:bg-muted/50">
                          <td className="px-4 py-4">
                            <div className="flex items-center gap-3">
                              <div className="flex h-10 w-10 items-center justify-center rounded-lg bg-primary/10 text-primary">
                                <Tag className="h-5 w-5" />
                              </div>
                              <div>
                                <div className="text-sm font-medium text-foreground">{item.name}</div>
                                {item.description && (
                                  <div className="text-sm text-muted-foreground line-clamp-2 max-w-md">{item.description}</div>
                                )}
                              </div>
                            </div>
                          </td>
                          <td className="px-4 py-4 text-sm text-muted-foreground">{t(categoryLabel(item.category))}</td>
                          <td className="px-4 py-4">
                            <span className={`inline-flex items-center rounded-md px-2 py-1 text-xs font-medium ring-1 ring-inset ${
                              item.status === 'active'
                                ? 'bg-green-50 text-green-700 ring-green-600/20'
                                : 'bg-red-50 text-red-700 ring-red-600/20'
                            }`}>
                              {item.status === 'active' ? t('Active') : t('Inactive')}
                            </span>
                          </td>
                          <td className="px-4 py-4">
                            <div className="flex items-center justify-end gap-2">
                              {canEdit && (
                                <Button variant="ghost" size="sm" onClick={() => loadItemForEdit(item)} title={t('Edit')}>
                                  <Edit className="h-4 w-4" />
                                </Button>
                              )}
                              {canEdit && (
                                <Button
                                  variant="ghost"
                                  size="sm"
                                  onClick={() => handleToggleStatus(item)}
                                  title={item.status === 'active' ? t('Deactivate') : t('Activate')}
                                >
                                  <Lock className="h-4 w-4" />
                                </Button>
                              )}
                              {canDelete && (
                                <Button
                                  variant="ghost"
                                  size="sm"
                                  onClick={() => {
                                    setCurrentItem(item);
                                    setIsDeleteModalOpen(true);
                                  }}
                                  title={t('Delete')}
                                >
                                  <Trash2 className="h-4 w-4" />
                                </Button>
                              )}
                            </div>
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>

                {hrTypes?.total > (hrTypes?.per_page || 10) && (
                  <div className="border-t border-border">
                    <Pagination
                      from={hrTypes?.from || 0}
                      to={hrTypes?.to || 0}
                      total={hrTypes?.total || 0}
                      links={hrTypes?.links}
                      entityName={t('types')}
                      hidePerPage
                      currentPerPage={String(filters.per_page || 10)}
                      onPerPageChange={(value) => applyFilters({ per_page: value })}
                      onPageChange={(url) => {
                        const page = new URL(url).searchParams.get('page');
                        applyFilters({ page });
                      }}
                    />
                  </div>
                )}
              </>
            ) : (
              <div className="p-12 text-center">
                <div className="mx-auto mb-4 flex h-16 w-16 items-center justify-center rounded-full bg-muted">
                  <Tag className="h-8 w-8 text-muted-foreground" />
                </div>
                <h3 className="text-lg font-medium text-foreground">{t('No types found')}</h3>
                <p className="mx-auto mt-2 max-w-sm text-muted-foreground">
                  {isFilterActive
                    ? t('No types match your search criteria.')
                    : t('Add the first type for this category using the form on the left.')}
                </p>
              </div>
            )}
          </div>
        </div>
      </div>

      <CrudDeleteModal
        isOpen={isDeleteModalOpen}
        onClose={() => setIsDeleteModalOpen(false)}
        onConfirm={handleDeleteConfirm}
        itemName={currentItem?.name || ''}
        entityName="HR type"
      />
    </PageTemplate>
  );
}
