import { useState } from 'react';
import { router } from '@inertiajs/react';
import { useTranslation } from 'react-i18next';
import { CalendarDays, ChefHat, ImagePlus, Pencil, Plus, Utensils } from 'lucide-react';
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

type MealMenusProps = {
  menus?: MealMenu[];
  scheduleDate?: string;
  scheduleWeekStart?: string;
  dayMenuIds?: number[];
  weekMenuIds?: number[];
};

export default function MealMenus({
  menus = [],
  scheduleDate: initialScheduleDate = '',
  scheduleWeekStart = '',
  dayMenuIds = [],
  weekMenuIds = [],
}: MealMenusProps) {
  const { t } = useTranslation();
  const [scheduleDate, setScheduleDate] = useState(initialScheduleDate);
  const [scheduleScope, setScheduleScope] = useState<'day' | 'week'>('day');
  const [selectedDayIds, setSelectedDayIds] = useState<number[]>(dayMenuIds);
  const [selectedWeekIds, setSelectedWeekIds] = useState<number[]>(weekMenuIds);
  const [isSavingSchedule, setIsSavingSchedule] = useState(false);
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
  const selectedScheduleIds = scheduleScope === 'day' ? selectedDayIds : selectedWeekIds;

  const toggleScheduleMenu = (menuId: number) => {
    const update = (ids: number[]) => (ids.includes(menuId) ? ids.filter((id) => id !== menuId) : [...ids, menuId]);
    if (scheduleScope === 'day') {
      setSelectedDayIds(update);
    } else {
      setSelectedWeekIds(update);
    }
  };

  const toggleAllScheduleMenus = () => {
    const allIds = activeMenus.map((menu) => menu.id);
    const nextIds = selectedScheduleIds.length === allIds.length ? [] : allIds;
    if (scheduleScope === 'day') {
      setSelectedDayIds(nextIds);
    } else {
      setSelectedWeekIds(nextIds);
    }
  };

  const clearScheduleSelection = () => {
    if (scheduleScope === 'day') {
      setSelectedDayIds([]);
    } else {
      setSelectedWeekIds([]);
    }
  };

  const handleScheduleDateChange = (value: string) => {
    if (!value) return;
    setScheduleDate(value);
    router.get(route('hr.meal-menus.index'), { schedule_date: value }, {
      preserveScroll: true,
      preserveState: true,
      only: ['scheduleDate', 'scheduleWeekStart', 'dayMenuIds', 'weekMenuIds'],
      onSuccess: (page) => {
        const props = page.props as MealMenusProps;
        if (props.scheduleDate) setScheduleDate(props.scheduleDate);
        setSelectedDayIds(props.dayMenuIds ?? []);
        setSelectedWeekIds(props.weekMenuIds ?? []);
      },
    });
  };

  const saveSchedule = () => {
    setIsSavingSchedule(true);
    router.post(
      route('hr.meal-menus.schedule'),
      {
        date: scheduleDate,
        scope: scheduleScope,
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
      description={t('Build a reusable menu catalog and choose which active menus are offered each day or week.')}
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
              {t('Daily & weekly menu selection')}
            </h2>
            <p className="mt-1 max-w-3xl text-sm text-muted-foreground">
              {t('Choose which active menus are offered for a day or for the whole week. A day selection overrides the week selection. If nothing is selected, all active menus are available to employees by default.')}
            </p>
          </div>
          <div className="mt-4 grid gap-4 lg:grid-cols-[260px_1fr]">
            <div className="space-y-3">
              <div className="space-y-2">
                <Label htmlFor="meal-schedule-date">{t('Schedule date')}</Label>
                <Input
                  id="meal-schedule-date"
                  type="date"
                  value={scheduleDate}
                  onChange={(event) => handleScheduleDateChange(event.target.value)}
                />
              </div>
              <div className="grid grid-cols-2 gap-2">
                <Button
                  type="button"
                  size="sm"
                  variant={scheduleScope === 'day' ? 'default' : 'outline'}
                  onClick={() => setScheduleScope('day')}
                >
                  {t('For this day')}
                </Button>
                <Button
                  type="button"
                  size="sm"
                  variant={scheduleScope === 'week' ? 'default' : 'outline'}
                  onClick={() => setScheduleScope('week')}
                >
                  {t('For this week')}
                </Button>
              </div>
              <p className="text-xs text-muted-foreground">
                {scheduleScope === 'day'
                  ? t('Applies to {{date}}.', { date: scheduleDate })
                  : t('Applies to the week starting {{date}}.', { date: scheduleWeekStart })}
              </p>
            </div>
            <div className="rounded-xl border bg-muted/20 p-4">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <p className="text-sm font-medium">
                  {scheduleScope === 'day' ? t('Menus for this day') : t('Menus for this week')}
                </p>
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
                  ? t('Nothing selected here. Employees will fall back to the week selection or all active menus.')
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
