import React, { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Button } from '@/components/ui/button';
import { Card, CardContent } from '@/components/ui/card';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Switch } from '@/components/ui/switch';
import { Plus, Save } from 'lucide-react';
import { CrudDeleteModal } from '@/components/CrudDeleteModal';
import { CrudFormModal } from '@/components/CrudFormModal';
import { CrudTable } from '@/components/CrudTable';
import { SettingsSection } from '@/components/settings-section';
import { toast } from '@/components/custom-toast';
import { router, usePage } from '@inertiajs/react';

interface IpRestriction {
  id: number;
  ip_address: string;
  created_at: string;
}

export default function IpRestrictionSettings({
  enabled = false,
  breakAnyNetworkEnabled = false,
  paidBreakAllowanceHours = 1,
  paidBreakVarianceMinutes = 15,
}: {
  enabled?: boolean;
  breakAnyNetworkEnabled?: boolean;
  paidBreakAllowanceHours?: number;
  paidBreakVarianceMinutes?: number;
}) {
  const { t } = useTranslation();
  const { ipRestrictions = [], auth = {} } = usePage().props as any;
  const permissions = (auth?.permissions || []) as string[];
  
  const [searchTerm, setSearchTerm] = useState('');
  const [isFormModalOpen, setIsFormModalOpen] = useState(false);
  const [isDeleteModalOpen, setIsDeleteModalOpen] = useState(false);
  const [currentItem, setCurrentItem] = useState<IpRestriction | null>(null);
  const [formMode, setFormMode] = useState<'create' | 'edit'>('create');
  const [restricted, setRestricted] = useState(enabled);
  const [breakAnywhere, setBreakAnywhere] = useState(breakAnyNetworkEnabled);
  const [breakAllowanceHours, setBreakAllowanceHours] = useState(String(paidBreakAllowanceHours));
  const [breakVarianceMinutes, setBreakVarianceMinutes] = useState(String(paidBreakVarianceMinutes));

  useEffect(() => {
    setRestricted(enabled);
  }, [enabled]);

  useEffect(() => {
    setBreakAnywhere(breakAnyNetworkEnabled);
  }, [breakAnyNetworkEnabled]);

  useEffect(() => {
    setBreakAllowanceHours(String(paidBreakAllowanceHours));
  }, [paidBreakAllowanceHours]);

  useEffect(() => {
    setBreakVarianceMinutes(String(paidBreakVarianceMinutes));
  }, [paidBreakVarianceMinutes]);

  const handleNetworkModeChange = (checked: boolean) => {
    setRestricted(checked);

    router.post(route('ip-restrictions.mode'), { ipRestrictionEnabled: checked ? 1 : 0 }, {
      preserveScroll: true,
      onSuccess: (page) => {
        const flash = page.props.flash as { success?: string; error?: string } | undefined;
        if (flash?.success) toast.success(t(flash.success));
        if (flash?.error) toast.error(t(flash.error));
      },
      onError: () => {
        setRestricted(!checked);
        toast.error(t('Failed to update the attendance network restriction.'));
      }
    });
  };

  const handleBreakNetworkModeChange = (checked: boolean) => {
    setBreakAnywhere(checked);

    router.post(route('ip-restrictions.break-mode'), { breakAnyNetworkEnabled: checked ? 1 : 0 }, {
      preserveScroll: true,
      onSuccess: (page) => {
        const flash = page.props.flash as { success?: string; error?: string } | undefined;
        if (flash?.success) toast.success(t(flash.success));
        if (flash?.error) toast.error(t(flash.error));
      },
      onError: () => {
        setBreakAnywhere(!checked);
        toast.error(t('Failed to update the break network restriction.'));
      }
    });
  };

  const handleSaveBreakAllowance = () => {
    const hours = Number(breakAllowanceHours);
    if (breakAllowanceHours.trim() === '' || !Number.isFinite(hours) || hours < 0 || hours > 24) {
      toast.error(t('Enter a break allowance between 0 and 24 hours.'));
      return;
    }

    router.post(route('ip-restrictions.break-allowance'), { paidBreakAllowanceHours: hours }, {
      preserveScroll: true,
      onSuccess: (page) => {
        const flash = page.props.flash as { success?: string; error?: string } | undefined;
        if (flash?.success) toast.success(t(flash.success));
        if (flash?.error) toast.error(t(flash.error));
      },
      onError: () => toast.error(t('Failed to update the paid break allowance.')),
    });
  };

  const handleSaveBreakVariance = () => {
    const minutes = Number(breakVarianceMinutes);
    if (breakVarianceMinutes.trim() === '' || !Number.isInteger(minutes) || minutes < 0 || minutes > 1440) {
      toast.error(t('Enter a break deduction variance between 0 and 1440 minutes.'));
      return;
    }

    router.post(route('ip-restrictions.break-variance'), { paidBreakVarianceMinutes: minutes }, {
      preserveScroll: true,
      onSuccess: (page) => {
        const flash = page.props.flash as { success?: string; error?: string } | undefined;
        if (flash?.success) toast.success(t(flash.success));
        if (flash?.error) toast.error(t(flash.error));
      },
      onError: () => toast.error(t('Failed to update the break deduction variance.')),
    });
  };



  const handleAction = (action: string, item: IpRestriction) => {
    setCurrentItem(item);

    switch (action) {
      case 'edit':
        setFormMode('edit');
        setIsFormModalOpen(true);
        break;
      case 'delete':
        setIsDeleteModalOpen(true);
        break;
    }
  };

  const handleFormSubmit = (formData: any) => {
    const data = { ip_address: formData.ip_address };

    if (formMode === 'create') {
      router.post(route('ip-restrictions.store'), data, {
        onSuccess: (page) => {
          setIsFormModalOpen(false);
          const flash = page.props.flash as { success?: string; error?: string } | undefined;
          if (flash?.success) {
            toast.success(t(flash.success));
          } else if (flash?.error) {
            toast.error(t(flash.error));
          }
        },
        onError: (errors) => {
          if (typeof errors === 'string') {
            toast.error(t(errors));
          } else {
            toast.error(t('Failed to create IP address: {{errors}}', { errors: Object.values(errors).join(', ') }));
          }
        }
      });
    } else if (formMode === 'edit') {
      router.put(route('ip-restrictions.update', currentItem?.id), data, {
        onSuccess: (page) => {
          setIsFormModalOpen(false);
          const flash = page.props.flash as { success?: string; error?: string } | undefined;
          if (flash?.success) {
            toast.success(t(flash.success));
          } else if (flash?.error) {
            toast.error(t(flash.error));
          }
        },
        onError: (errors) => {
          if (typeof errors === 'string') {
            toast.error(t(errors));
          } else {
            toast.error(t('Failed to update IP address: {{errors}}', { errors: Object.values(errors).join(', ') }));
          }
        }
      });
    }
  };

  const handleAddNew = () => {
    setCurrentItem(null);
    setFormMode('create');
    setIsFormModalOpen(true);
  };

  const handleDeleteConfirm = () => {
    if (!currentItem) return;

    router.delete(route('ip-restrictions.destroy', currentItem.id), {
      onSuccess: (page) => {
        setIsDeleteModalOpen(false);
        const flash = page.props.flash as { success?: string; error?: string } | undefined;
        if (flash?.success) {
          toast.success(t(flash.success));
        } else if (flash?.error) {
          toast.error(t(flash.error));
        }
      },
      onError: (errors) => {
        if (typeof errors === 'string') {
          toast.error(t(errors));
        } else {
          toast.error(t('Failed to delete IP address: {{errors}}', { errors: Object.values(errors).join(', ') }));
        }
      }
    });
  };

  return (
    <SettingsSection
      title={t("Attendance and break settings")}
      description={t("Configure work-area networks, break access, and the daily paid break allowance. Individual employee exemptions are managed in the Employee form.")}
      action={
        <Button 
          onClick={handleAddNew}
          disabled={!permissions.includes('create-ip-restriction')}
          size="sm"
        >
          <Plus className="h-4 w-4 mr-2" />
          {t('Add network')}
        </Button>
      }
    >
      <Card className="mb-4">
        <CardContent className="flex items-center justify-between gap-4 p-4">
          <div className="space-y-1">
            <Label htmlFor="face-network-restricted">{t('Attendance network restriction')}</Label>
            <p className="text-sm text-muted-foreground">
              {restricted
                ? t('Work-area only: attendance must come from a saved network, unless the employee is individually allowed from any location.')
                : t('Any network: employees can record attendance from anywhere. Add networks below in case you switch to work-area only.')}
            </p>
          </div>
          <Switch
            id="face-network-restricted"
            checked={restricted}
            disabled={!permissions.includes('manage-ip-restriction-settings')}
            onCheckedChange={handleNetworkModeChange}
          />
        </CardContent>
      </Card>
      <Card className="mb-4">
        <CardContent className="flex items-center justify-between gap-4 p-4">
          <div className="space-y-1">
            <Label htmlFor="break-network-anywhere">{t('Allow breaks from any location')}</Label>
            <p className="text-sm text-muted-foreground">
              {breakAnywhere
                ? t('All employees may start and resume breaks from any location. Clock-in IPs are still recorded for audit.')
                : t('Breaks require the clock-in workstation and a saved work-area network, unless an employee is individually exempted.')}
            </p>
          </div>
          <Switch
            id="break-network-anywhere"
            checked={breakAnywhere}
            disabled={!permissions.includes('manage-ip-restriction-settings')}
            onCheckedChange={handleBreakNetworkModeChange}
          />
        </CardContent>
      </Card>
      <Card className="mb-4">
        <CardContent className="flex flex-col gap-3 p-4 sm:flex-row sm:items-end sm:justify-between">
          <div className="space-y-1">
            <Label htmlFor="paid-break-allowance">{t('Paid break allowance per workday (hours)')}</Label>
            <p className="text-sm text-muted-foreground">
              {t('Breaks beyond this allowance and the configured grace variance may trigger payroll deductions rounded up to full hours.')}
            </p>
          </div>
          <div className="flex items-center gap-2">
            <Input
              id="paid-break-allowance"
              type="number"
              min="0"
              max="24"
              step="0.25"
              value={breakAllowanceHours}
              onChange={(event) => setBreakAllowanceHours(event.target.value)}
              className="w-24"
              disabled={!permissions.includes('manage-ip-restriction-settings')}
            />
            <span className="text-sm text-muted-foreground">{t('hours')}</span>
            <Button
              type="button"
              size="sm"
              onClick={handleSaveBreakAllowance}
              disabled={!permissions.includes('manage-ip-restriction-settings')}
            >
              <Save className="mr-2 h-4 w-4" />
              {t('Save')}
            </Button>
          </div>
        </CardContent>
      </Card>
      <Card className="mb-4">
        <CardContent className="flex flex-col gap-3 p-4 sm:flex-row sm:items-end sm:justify-between">
          <div className="space-y-1">
            <Label htmlFor="paid-break-variance">{t('Break deduction grace variance (minutes)')}</Label>
            <p className="text-sm text-muted-foreground">
              {t('No deduction applies within this grace period. After it, break overage is deducted in full one-hour blocks.')}
            </p>
          </div>
          <div className="flex items-center gap-2">
            <Input
              id="paid-break-variance"
              type="number"
              min="0"
              max="1440"
              step="1"
              value={breakVarianceMinutes}
              onChange={(event) => setBreakVarianceMinutes(event.target.value)}
              className="w-24"
              disabled={!permissions.includes('manage-ip-restriction-settings')}
            />
            <span className="text-sm text-muted-foreground">{t('minutes')}</span>
            <Button
              type="button"
              size="sm"
              onClick={handleSaveBreakVariance}
              disabled={!permissions.includes('manage-ip-restriction-settings')}
            >
              <Save className="mr-2 h-4 w-4" />
              {t('Save')}
            </Button>
          </div>
        </CardContent>
      </Card>
      <Card>
        <CardContent className="p-0">
          <div className="max-h-96 overflow-y-auto">
            <CrudTable
              columns={[
                {
                  key: 'ip_address',
                  label: t('IP Address'),
                  sortable: true,
                  render: (value) => <span className="font-mono">{value}</span>
                }
              ]}
              actions={[
                {
                  label: t('Edit'),
                  icon: 'Edit',
                  action: 'edit',
                  className: 'text-amber-500',
                  requiredPermission: 'edit-ip-restriction'
                },
                {
                  label: t('Delete'),
                  icon: 'Trash2',
                  action: 'delete',
                  className: 'text-red-500',
                  requiredPermission: 'delete-ip-restriction'
                }
              ]}
              data={ipRestrictions || []}
              from={1}
              onAction={handleAction}
              permissions={permissions}
              entityPermissions={{
                view: '',
                edit: 'edit-ip-restriction',
                delete: 'delete-ip-restriction'
              }}
            />
          </div>
        </CardContent>
      </Card>
      {/* Form Modal */}
      <CrudFormModal
        isOpen={isFormModalOpen}
        onClose={() => setIsFormModalOpen(false)}
        onSubmit={handleFormSubmit}
        formConfig={{
          fields: [
            {
              name: 'ip_address',
              label: t('IP Address'),
              type: 'text',
              required: true,
              placeholder: '203.0.113.8 or 203.0.113.0/24'
            }
          ]
        }}
        initialData={currentItem}
        title={
          formMode === 'create'
            ? t('Add IP Address')
            : t('Edit IP Address')
        }
        mode={formMode}
      />

      {/* Delete Modal */}
      <CrudDeleteModal
        isOpen={isDeleteModalOpen}
        onClose={() => setIsDeleteModalOpen(false)}
        onConfirm={handleDeleteConfirm}
        itemName={currentItem?.ip_address || ''}
        entityName="IP address"
      />
    </SettingsSection>
  );
}