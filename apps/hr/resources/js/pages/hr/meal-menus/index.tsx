import { useEffect, useState } from 'react';
import { router } from '@inertiajs/react';
import { useTranslation } from 'react-i18next';
import { CalendarDays, ChefHat, ImagePlus, Pencil, Plus, Trash2, Utensils } from 'lucide-react';
import { PageTemplate } from '@/components/page-template';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Textarea } from '@/components/ui/textarea';
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog';
import { toast } from '@/components/custom-toast';

type MealMenu = {
  id: number;
  name: string;
  description: string | null;
  image_url: string | null;
  is_active: boolean;
  created_by_name: string | null;
};

type ScheduledMenu = {
  id: number;
  name: string;
  is_active: boolean;
};

type ScheduleDay = {
  date: string;
  menus: ScheduledMenu[];
};

type MealMenusProps = {
  menus?: MealMenu[];
  scheduleDate?: string;
  dayMenuIds?: number[];
  schedules?: ScheduleDay[];
};

export default function MealMenus({
  menus = [],
  scheduleDate: initialScheduleDate = '',
  dayMenuIds = [],
  schedules = [],
}: MealMenusProps) {
  const { t } = useTranslation();
  const [scheduleStartDate, setScheduleStartDate] = useState(initialScheduleDate);
  const [scheduleEndDate, setScheduleEndDate] = useState(initialScheduleDate);
  const [selectedScheduleIds, setSelectedScheduleIds] = useState<number[]>(dayMenuIds);
  const [isSavingSchedule, setIsSavingSchedule] = useState(false);

  useEffect(() => {
    setScheduleStartDate(initialScheduleDate);
    setScheduleEndDate(initialScheduleDate);
  }, [initialScheduleDate]);

  useEffect(() => {
    setSelectedScheduleIds(dayMenuIds);
  }, [initialScheduleDate, dayMenuIds.join(',')]);
  const [dialogOpen, setDialogOpen] = useState(false);
  const [editingMenu, setEditingMenu] = useState<MealMenu | null>(null);
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [isActive, setIsActive] = useState(true);
  const [image, setImage] = useState<File | null>(null);
  const [imagePreview, setImagePreview] = useState<string | null>(null);
  const [isSaving, setIsSaving] = useState(false);

  const resetForm = () => {
    setEditingMenu(null);
    setName('');
    setDescription('');
    setIsActive(true);
    setImage(null);
    setImagePreview(null);
  };

  const openCreate = () => {
    resetForm();
    setDialogOpen(true);
  };

  const openEdit = (menu: MealMenu) => {
    setEditingMenu(menu);
    setName(menu.name);
    setDescription(menu.description || '');
    setIsActive(menu.is_active);
    setImage(null);
    setImagePreview(menu.image_url);
    setDialogOpen(true);
  };

  const saveMenu = (event: React.FormEvent) => {
    event.preventDefault();
    const formData = new FormData();
    formData.append('name', name);
    formData.append('description', description);
    formData.append('is_active', isActive ? '1' : '0');
    if (image) formData.append('image', image);
    if (editingMenu) formData.append('_method', 'put');

    setIsSaving(true);
    router.post(
      editingMenu ? route('hr.meal-menus.update', editingMenu.id) : route('hr.meal-menus.store'),
      formData,
      {
        preserveScroll: true,
        onSuccess: (page) => {
          const flash = page.props.flash as { success?: string; error?: string } | undefined;
          if (flash?.success) {
            toast.success(t(flash.success));
            setDialogOpen(false);
            resetForm();
          } else if (flash?.error) {
            toast.error(t(flash.error));
          }
        },
        onError: (errors) => {
          const message = Object.values(errors)[0];
          toast.error(t(typeof message === 'string' ? message : 'Unable to save this meal menu.'));
        },
        onFinish: () => setIsSaving(false),
      },
    );
  };

  const toggleMenu = (menu: MealMenu) => {
    router.put(route('hr.meal-menus.toggle-status', menu.id), {}, {
      preserveScroll: true,
      onSuccess: (page) => {
        const flash = page.props.flash as { success?: string; error?: string } | undefined;
        if (flash?.success) toast.success(t(flash.success));
        else if (flash?.error) toast.error(t(flash.error));
      },
      onError: () => toast.error(t('Unable to change this menu status.')),
    });
  };

  const activeMenus = menus.filter((menu) => menu.is_active);

  const toggleScheduleMenu = (menuId: number) => {
    setSelectedScheduleIds((ids) => (ids.includes(menuId) ? ids.filter((id) => id !== menuId) : [...ids, menuId]));
  };

  const toggleAllScheduleMenus = () => {
    const allIds = activeMenus.map((menu) => menu.id);
    setSelectedScheduleIds((ids) => (ids.length === allIds.length ? [] : allIds));
  };

  const clearScheduleSelection = () => {
    setSelectedScheduleIds([]);
  };

  const handleStartDateChange = (value: string) => {
    if (!value) return;
    setScheduleStartDate(value);
    if (!scheduleEndDate || scheduleEndDate < value) {
      setScheduleEndDate(value);
    }
    router.get(route('hr.meal-menus.index'), { schedule_date: value }, {
      preserveScroll: true,
      preserveState: true,
      only: ['scheduleDate', 'dayMenuIds'],
      onSuccess: (page) => {
        const props = page.props as MealMenusProps;
        if (props.scheduleDate) setScheduleStartDate(props.scheduleDate);
        setSelectedScheduleIds(props.dayMenuIds ?? []);
      },
    });
  };

  const editScheduleDay = (day: ScheduleDay) => {
    setScheduleStartDate(day.date);
    setScheduleEndDate(day.date);
    setSelectedScheduleIds(day.menus.map((menu) => menu.id));
  };

  const deleteScheduleDay = (day: ScheduleDay) => {
    router.delete(route('hr.meal-menus.schedule.destroy'), {
      data: { date: day.date },
      preserveScroll: true,
      onSuccess: (page) => {
        const flash = page.props.flash as { success?: string; error?: string } | undefined;
        if (flash?.success) toast.success(t(flash.success));
        else if (flash?.error) toast.error(t(flash.error));
      },
      onError: () => toast.error(t('Unable to remove this scheduled day.')),
    });
  };

  const saveSchedule = () => {
    setIsSavingSchedule(true);
    router.post(
      route('hr.meal-menus.schedule'),
      {
        start_date: scheduleStartDate,
        end_date: scheduleEndDate || scheduleStartDate,
        meal_menu_ids: selectedScheduleIds,
      },
      {
        preserveScroll: true,
        onSuccess: (page) => {
          const flash = page.props.flash as { success?: string; error?: string } | undefined;
          if (flash?.success) toast.success(t(flash.success));
          else if (flash?.error) toast.error(t(flash.error));
        },
        onError: (errors) => {
          const message = Object.values(errors)[0];
          toast.error(t(typeof message === 'string' ? message : 'Unable to save the menu schedule.'));
        },
        onFinish: () => setIsSavingSchedule(false),
      },
    );
  };

  return (
    <PageTemplate
      title={t('Meal Menus')}
      description={t('Build a reusable menu catalog and choose which active menus are offered for each day or date range.')}
      url="/hr/meal-menus"
      breadcrumbs={[
        { title: t('Dashboard'), href: route('dashboard') },
        { title: t('Meal Menus') },
      ]}
      actions={[
        {
          label: t('Add Menu'),
          icon: <Plus className="mr-2 h-4 w-4" />,
          onClick: openCreate,
        },
      ]}
    >
      {menus.length > 0 && (
        <div className="mb-6 rounded-2xl border bg-card p-5 shadow-sm">
          <div>
            <h2 className="flex items-center gap-2 text-base font-semibold">
              <CalendarDays className="h-5 w-5 text-emerald-600" />
              {t('Daily menu selection')}
            </h2>
            <p className="mt-1 max-w-3xl text-sm text-muted-foreground">
              {t('Choose active menus for a single day or a date range. Each date is saved as its own daily schedule, so you can schedule weeks or months at once. If nothing is selected for a date, all active menus are available to employees by default.')}
            </p>
          </div>
          <div className="mt-4 grid gap-4 lg:grid-cols-[260px_1fr]">
            <div className="space-y-3">
              <div className="space-y-2">
                <Label htmlFor="meal-schedule-start-date">{t('Schedule date')}</Label>
                <Input
                  id="meal-schedule-start-date"
                  type="date"
                  value={scheduleStartDate}
                  onChange={(event) => handleStartDateChange(event.target.value)}
                />
              </div>
              <div className="space-y-2">
                <Label htmlFor="meal-schedule-end-date">{t('Repeat until (optional)')}</Label>
                <Input
                  id="meal-schedule-end-date"
                  type="date"
                  min={scheduleStartDate}
                  value={scheduleEndDate}
                  onChange={(event) => setScheduleEndDate(event.target.value || scheduleStartDate)}
                />
              </div>
              <p className="text-xs text-muted-foreground">
                {scheduleEndDate && scheduleEndDate !== scheduleStartDate
                  ? t('Applies daily from {{start}} to {{end}}.', { start: scheduleStartDate, end: scheduleEndDate })
                  : t('Applies to {{date}}.', { date: scheduleStartDate })}
              </p>
            </div>
            <div className="rounded-xl border bg-muted/20 p-4">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <p className="text-sm font-medium">{t('Menus for the selected day(s)')}</p>
                {activeMenus.length > 0 && (
                  <button
                    type="button"
                    className="text-xs font-medium text-emerald-700 hover:underline dark:text-emerald-300"
                    onClick={toggleAllScheduleMenus}
                  >
                    {selectedScheduleIds.length === activeMenus.length ? t('Clear all') : t('Select all')}
                  </button>
                )}
              </div>
              {activeMenus.length === 0 ? (
                <p className="mt-3 text-sm text-muted-foreground">{t('Add or activate a menu first.')}</p>
              ) : (
                <div className="mt-3 grid gap-2 sm:grid-cols-2 xl:grid-cols-3">
                  {activeMenus.map((menu) => (
                    <label key={menu.id} className="flex cursor-pointer items-center gap-2 rounded-lg border bg-background px-3 py-2 text-sm">
                      <input
                        type="checkbox"
                        className="h-4 w-4 rounded"
                        checked={selectedScheduleIds.includes(menu.id)}
                        onChange={() => toggleScheduleMenu(menu.id)}
                      />
                      <span>{menu.name}</span>
                    </label>
                  ))}
                </div>
              )}
              <p className="mt-3 text-xs text-muted-foreground">
                {selectedScheduleIds.length === 0
                  ? t('Nothing selected here. Saving will clear these dates and employees will fall back to all active menus.')
                  : t('{{count}} menu(s) selected.', { count: selectedScheduleIds.length })}
              </p>
              <div className="mt-3 flex flex-wrap items-center justify-end gap-2">
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  disabled={selectedScheduleIds.length === 0 || isSavingSchedule}
                  onClick={clearScheduleSelection}
                >
                  {t('Clear selection')}
                </Button>
                <Button type="button" size="sm" disabled={isSavingSchedule} onClick={saveSchedule}>
                  {isSavingSchedule ? t('Saving...') : t('Save schedule')}
                </Button>
              </div>
            </div>
          </div>
        </div>
      )}

      {schedules.length > 0 && (
        <div className="mb-6 overflow-hidden rounded-2xl border bg-card shadow-sm">
          <div className="flex items-center gap-2 border-b px-5 py-4">
            <CalendarDays className="h-5 w-5 text-emerald-600" />
            <h2 className="text-base font-semibold">{t('Scheduled menus')}</h2>
          </div>
          <div className="overflow-x-auto">
            <table className="w-full text-left text-sm">
              <thead className="border-b bg-muted/40 text-xs uppercase text-muted-foreground">
                <tr>
                  <th className="px-5 py-3">{t('Date')}</th>
                  <th className="px-5 py-3">{t('Menus')}</th>
                  <th className="px-5 py-3 text-right">{t('Actions')}</th>
                </tr>
              </thead>
              <tbody className="divide-y">
                {schedules.map((day) => (
                  <tr key={day.date} className="hover:bg-muted/30">
                    <td className="whitespace-nowrap px-5 py-3 font-medium">{day.date}</td>
                    <td className="px-5 py-3">
                      <div className="flex flex-wrap gap-1.5">
                        {day.menus.length === 0 ? (
                          <span className="text-muted-foreground">{t('No menus')}</span>
                        ) : day.menus.map((menu) => (
                          <span
                            key={`${day.date}-${menu.id}`}
                            className={`inline-flex rounded-full px-2.5 py-1 text-xs font-medium ${
                              menu.is_active
                                ? 'bg-emerald-50 text-emerald-800 dark:bg-emerald-950/40 dark:text-emerald-300'
                                : 'bg-slate-100 text-slate-600 dark:bg-slate-900 dark:text-slate-300'
                            }`}
                          >
                            {menu.name}
                          </span>
                        ))}
                      </div>
                    </td>
                    <td className="whitespace-nowrap px-5 py-3 text-right">
                      <div className="flex items-center justify-end gap-2">
                        <Button type="button" variant="outline" size="sm" onClick={() => editScheduleDay(day)}>
                          <Pencil className="mr-1.5 h-3.5 w-3.5" /> {t('Edit')}
                        </Button>
                        <Button type="button" variant="ghost" size="sm" onClick={() => deleteScheduleDay(day)}>
                          <Trash2 className="mr-1.5 h-3.5 w-3.5" /> {t('Delete')}
                        </Button>
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {menus.length === 0 ? (
        <div className="rounded-2xl border border-dashed bg-card px-6 py-16 text-center">
          <div className="mx-auto mb-4 flex h-14 w-14 items-center justify-center rounded-2xl bg-emerald-100 text-emerald-700 dark:bg-emerald-950 dark:text-emerald-300">
            <ChefHat className="h-7 w-7" />
          </div>
          <h2 className="text-lg font-semibold">{t('Your menu catalog is empty')}</h2>
          <p className="mx-auto mt-2 max-w-md text-sm text-muted-foreground">
            {t('Add reusable meals with a photo and details. Employees can choose from active menus after clocking in.')}
          </p>
          <Button className="mt-5" onClick={openCreate}>
            <Plus className="mr-2 h-4 w-4" /> {t('Add your first menu')}
          </Button>
        </div>
      ) : (
        <div className="grid gap-5 sm:grid-cols-2 xl:grid-cols-3">
          {menus.map((menu) => (
            <article key={menu.id} className="group overflow-hidden rounded-2xl border bg-card shadow-sm transition-all duration-300 hover:-translate-y-1 hover:shadow-xl">
              <div className="relative h-52 overflow-hidden bg-gradient-to-br from-emerald-100 via-amber-50 to-orange-100 dark:from-emerald-950 dark:via-amber-950 dark:to-orange-950">
                {menu.image_url ? (
                  <img src={menu.image_url} alt={menu.name} className="h-full w-full object-cover transition-transform duration-500 group-hover:scale-105" />
                ) : (
                  <div className="flex h-full items-center justify-center">
                    <Utensils className="h-14 w-14 text-emerald-700/60 dark:text-emerald-300/60" />
                  </div>
                )}
                <span className={`absolute right-3 top-3 rounded-full px-3 py-1 text-xs font-semibold shadow ${
                  menu.is_active
                    ? 'bg-emerald-600 text-white'
                    : 'bg-background/90 text-muted-foreground'
                }`}>
                  {menu.is_active ? t('Active') : t('Paused')}
                </span>
              </div>
              <div className="space-y-3 p-5">
                <div>
                  <h2 className="text-lg font-semibold">{menu.name}</h2>
                  <p className="mt-1 min-h-10 whitespace-pre-wrap text-sm text-muted-foreground">
                    {menu.description || t('No menu details provided.')}
                  </p>
                </div>
                {menu.created_by_name && (
                  <p className="text-xs text-muted-foreground">{t('Added by')} {menu.created_by_name}</p>
                )}
                <div className="flex items-center justify-between border-t pt-3">
                  <Button type="button" variant="outline" size="sm" onClick={() => openEdit(menu)}>
                    <Pencil className="mr-2 h-4 w-4" /> {t('Edit')}
                  </Button>
                  <Button type="button" variant={menu.is_active ? 'ghost' : 'outline'} size="sm" onClick={() => toggleMenu(menu)}>
                    {menu.is_active ? t('Pause menu') : t('Make available')}
                  </Button>
                </div>
              </div>
            </article>
          ))}
        </div>
      )}

      <Dialog
        open={dialogOpen}
        onOpenChange={(open) => {
          setDialogOpen(open);
          if (!open) resetForm();
        }}
      >
        <DialogContent className="max-h-[90vh] max-w-xl overflow-y-auto">
          <DialogHeader>
            <DialogTitle>{editingMenu ? t('Edit meal menu') : t('Add meal menu')}</DialogTitle>
            <DialogDescription>
              {t('Menus are reusable. Pause a menu when it should no longer appear in employee choices.')}
            </DialogDescription>
          </DialogHeader>
          <form onSubmit={saveMenu} className="space-y-4">
            <div className="space-y-2">
              <Label htmlFor="meal-menu-name">{t('Menu name')}</Label>
              <Input id="meal-menu-name" value={name} onChange={(event) => setName(event.target.value)} maxLength={255} required />
            </div>
            <div className="space-y-2">
              <Label htmlFor="meal-menu-description">{t('Description and details')}</Label>
              <Textarea id="meal-menu-description" value={description} onChange={(event) => setDescription(event.target.value)} rows={4} />
            </div>
            <div className="space-y-2">
              <Label htmlFor="meal-menu-image">{t('Food photo')}</Label>
              {imagePreview ? (
                <img src={imagePreview} alt={t('Menu preview')} className="h-44 w-full rounded-lg object-cover" />
              ) : (
                <div className="flex h-36 items-center justify-center rounded-lg border border-dashed bg-muted/30">
                  <ImagePlus className="h-8 w-8 text-muted-foreground" />
                </div>
              )}
              <Input
                id="meal-menu-image"
                type="file"
                accept="image/jpeg,image/png,image/webp"
                onChange={(event) => {
                  const file = event.target.files?.[0] || null;
                  setImage(file);
                  setImagePreview(file ? URL.createObjectURL(file) : editingMenu?.image_url || null);
                }}
              />
              <p className="text-xs text-muted-foreground">{t('JPG, PNG, or WebP; maximum 5 MB.')}</p>
            </div>
            <label className="flex items-center gap-3 rounded-lg border p-3 text-sm">
              <input type="checkbox" checked={isActive} onChange={(event) => setIsActive(event.target.checked)} className="h-4 w-4 rounded" />
              <span>{t('Active in the menu catalog')}</span>
            </label>
            <DialogFooter>
              <Button type="button" variant="outline" onClick={() => setDialogOpen(false)}>{t('Cancel')}</Button>
              <Button type="submit" disabled={isSaving}>
                {isSaving ? t('Saving...') : editingMenu ? t('Save changes') : t('Add menu')}
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>
    </PageTemplate>
  );
}
