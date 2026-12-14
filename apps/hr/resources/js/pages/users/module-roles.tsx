import { toast } from '@/components/custom-toast';
import { Button } from '@/components/ui/button';
import { Checkbox } from '@/components/ui/checkbox';
import { DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { router } from '@inertiajs/react';
import { AlertTriangle, Loader2, ShieldCheck } from 'lucide-react';
import { useEffect, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';

type ModuleRole = {
    name: string;
    module: string;
    label: string;
    description: string;
};

type ModuleRolesPayload = {
    user: { id: number | null; name: string | null; email: string | null; subject?: string | null };
    linked: boolean;
    linked_by_email: boolean;
    catalog: ModuleRole[];
    assigned: string[];
};

type Props = {
    user: { id: number | null; name: string; email: string; keycloak_subject?: string | null };
    onClose: () => void;
};

export default function ModuleRoles({ user, onClose }: Props) {
    const { t } = useTranslation();
    const [payload, setPayload] = useState<ModuleRolesPayload | null>(null);
    const [selected, setSelected] = useState<string[]>([]);
    const [loading, setLoading] = useState(true);
    const [saving, setSaving] = useState(false);
    const [error, setError] = useState<string | null>(null);

    const subject = user.keycloak_subject || undefined;
    const showUrl = user.id ? route('users.module-roles.show', user.id) : subject ? route('users.module-roles.subject.show', subject) : null;
    const postUrl = user.id ? route('users.module-roles.post', user.id) : subject ? route('users.module-roles.subject.post', subject) : null;

    useEffect(() => {
        let active = true;

        if (!showUrl) {
            setLoading(false);
            setError(t('This sign-in cannot be identified. Reload the page and try again.'));
            return;
        }

        setLoading(true);
        setError(null);

        fetch(showUrl, {
            headers: { Accept: 'application/json' },
            credentials: 'same-origin',
        })
            .then(async (response) => {
                const body = await response.json();

                if (!response.ok) {
                    throw new Error(body?.message || t('Unable to load module roles.'));
                }

                return body as ModuleRolesPayload;
            })
            .then((body) => {
                if (!active) return;
                setPayload(body);
                setSelected(body.assigned);
            })
            .catch((exception: Error) => {
                if (active) setError(exception.message);
            })
            .finally(() => {
                if (active) setLoading(false);
            });

        return () => {
            active = false;
        };
    }, [showUrl, t]);

    const groups = useMemo(() => {
        const grouped = new Map<string, ModuleRole[]>();

        (payload?.catalog ?? []).forEach((role) => {
            if (!grouped.has(role.module)) grouped.set(role.module, []);
            grouped.get(role.module)?.push(role);
        });

        return Array.from(grouped.entries());
    }, [payload]);

    const toggle = (name: string, checked: boolean) => {
        setSelected((current) => (checked ? Array.from(new Set([...current, name])) : current.filter((role) => role !== name)));
    };

    const save = () => {
        if (!postUrl) {
            toast.error(t('This sign-in cannot be identified. Reload the page and try again.'));

            return;
        }

        setSaving(true);

        router.post(
            postUrl,
            { roles: selected },
            {
                preserveScroll: true,
                onSuccess: (page) => {
                    const flash = page.props.flash as { success?: string; error?: string } | undefined;

                    if (flash?.success) toast.success(t(flash.success));
                    if (flash?.error) toast.error(t(flash.error));

                    onClose();
                },
                onError: (errors) => {
                    toast.error(Object.values(errors).join(', ') || t('Unable to update module roles.'));
                },
                onFinish: () => setSaving(false),
            },
        );
    };

    return (
        <DialogContent className="max-h-[90vh] max-w-3xl overflow-y-auto">
            <DialogHeader>
                <DialogTitle className="flex items-center gap-2">
                    <ShieldCheck className="text-primary h-5 w-5" />
                    {t('Module roles for {{name}}', { name: payload?.user.name || user.name })}
                </DialogTitle>
                <DialogDescription>
                    {t('Choose the finance, sales and plant workspaces this person can open. They must sign in again after a change.')}
                </DialogDescription>
            </DialogHeader>

            {loading ? (
                <div className="text-muted-foreground flex items-center justify-center py-12">
                    <Loader2 className="mr-2 h-4 w-4 animate-spin" />
                    {t('Loading roles...')}
                </div>
            ) : error ? (
                <div className="border-destructive/30 bg-destructive/5 text-destructive rounded-lg border px-4 py-3 text-sm">{error}</div>
            ) : payload && !payload.linked ? (
                <div className="rounded-lg border border-amber-300 bg-amber-50 px-4 py-3 text-sm text-amber-800">
                    {t('This user is not linked to a Keycloak sign-in. Add the Keycloak subject in Edit User before assigning module roles.')}
                </div>
            ) : (
                <div className="space-y-5">
                    {payload?.linked_by_email ? (
                        <div className="rounded-lg border border-blue-200 bg-blue-50 px-4 py-3 text-sm text-blue-800">
                            {t('A Keycloak sign-in with this email address was found. Saving will link it to this user.')}
                        </div>
                    ) : null}

                    {groups.map(([module, roles]) => (
                        <section key={module} className="space-y-2">
                            <div className="flex items-center justify-between border-b pb-1">
                                <h3 className="text-foreground text-sm font-semibold">{t(module)}</h3>
                                <span className="text-muted-foreground text-xs">
                                    {t('{{count}} selected', { count: roles.filter((role) => selected.includes(role.name)).length })}
                                </span>
                            </div>

                            <div className="grid gap-2 sm:grid-cols-2">
                                {roles.map((role) => (
                                    <label key={role.name} className="hover:bg-muted/40 flex cursor-pointer gap-3 rounded-lg border p-3">
                                        <Checkbox
                                            checked={selected.includes(role.name)}
                                            onCheckedChange={(checked) => toggle(role.name, checked === true)}
                                            className="mt-0.5"
                                        />
                                        <span className="min-w-0">
                                            <span className="text-foreground block text-sm font-medium">{t(role.label)}</span>
                                            <span className="text-muted-foreground block text-xs leading-5">{t(role.description)}</span>
                                        </span>
                                    </label>
                                ))}
                            </div>
                        </section>
                    ))}

                    {selected.includes('system_admin') || selected.includes('finance_manager') ? (
                        <div className="flex gap-2 rounded-lg border border-amber-300 bg-amber-50 px-4 py-3 text-sm text-amber-800">
                            <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" />
                            <span>{t('Finance manager and system administrator roles take effect immediately and carry broad finance access.')}</span>
                        </div>
                    ) : null}
                </div>
            )}

            <DialogFooter>
                <Button type="button" variant="outline" onClick={onClose} disabled={saving}>
                    {t('Cancel')}
                </Button>
                <Button type="button" onClick={save} disabled={loading || saving || !payload?.linked}>
                    {saving ? <Loader2 className="h-4 w-4 animate-spin" /> : null}
                    {t('Save module roles')}
                </Button>
            </DialogFooter>
        </DialogContent>
    );
}
