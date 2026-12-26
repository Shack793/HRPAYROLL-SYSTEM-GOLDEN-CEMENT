import { PageTemplate } from '@/components/page-template';
import { usePage, router } from '@inertiajs/react';
import { useTranslation } from 'react-i18next';
import { hasPermission } from '@/utils/authorization';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { ArrowLeft, Edit } from 'lucide-react';

export default function RolesShow() {
    const { t } = useTranslation();
    const { auth, role, permissions: allPermissions, departments = [] } = usePage().props as any;
    const userPermissions = auth?.permissions || [];

    const assignedPermissionNames: string[] = role.permissions?.map((p: any) => p.name) || [];
    const managedDepartmentNames = (role.department_ids || [])
        .map((id: any) => departments.find((d: any) => Number(d.id) === Number(id))?.name)
        .filter(Boolean);

    const breadcrumbs = [
        { title: t('Dashboard'), href: route('dashboard') },
        { title: t('System Users') },
        { title: t('Roles'), href: route('roles.index') },
        { title: role.label || t('View Role') },
    ];

    const pageActions = [
        {
            label: t('Back'),
            icon: <ArrowLeft className="h-4 w-4 mr-2" />,
            variant: 'outline' as const,
            onClick: () => router.get(route('roles.index')),
        },
    ];

    return (
        <PageTemplate
            title={role.label || t('View Role')}
            description={t("View permissions and details assigned to this role.")}
            url={`/roles/${role.id}`}
            actions={pageActions}
            breadcrumbs={breadcrumbs}
        >
            <div className="space-y-6">

                {/* Basic Info */}
                <Card>
                    <CardHeader className="pb-3">
                        <CardTitle className="text-base font-semibold">{t('Role Information')}</CardTitle>
                    </CardHeader>
                    <CardContent>
                        <div className="grid grid-cols-1 sm:grid-cols-2 md:grid-cols-3 gap-6">
                            <div>
                                <p className="text-sm font-medium text-muted-foreground dark:text-muted-foreground">{t('Role Name')}</p>
                                <p className="mt-1 text-sm font-semibold text-foreground dark:text-white">{role.label || '-'}</p>
                            </div>
                            <div>
                                <p className="text-sm font-medium text-muted-foreground dark:text-muted-foreground">{t('Slug')}</p>
                                <p className="mt-1 text-sm font-mono text-muted-foreground dark:text-muted-foreground">{role.name || '-'}</p>
                            </div>
                            <div>
                                <p className="text-sm font-medium text-muted-foreground dark:text-muted-foreground">{t('Total Permissions')}</p>
                                <p className="mt-1 text-sm font-semibold text-foreground dark:text-white">{assignedPermissionNames.length}</p>
                            </div>
                            <div className="sm:col-span-2 md:col-span-3">
                                <p className="text-sm font-medium text-muted-foreground dark:text-muted-foreground">{t('Managed Departments')}</p>
                                <p className="mt-1 text-sm text-foreground dark:text-foreground">
                                    {managedDepartmentNames.length > 0 ? managedDepartmentNames.join(', ') : t('All departments (unrestricted)')}
                                </p>
                            </div>
                            {role.description && (
                                <div className="sm:col-span-2 md:col-span-3">
                                    <p className="text-sm font-medium text-muted-foreground dark:text-muted-foreground">{t('Description')}</p>
                                    <p className="mt-1 text-sm text-foreground dark:text-foreground leading-relaxed">{role.description}</p>
                                </div>
                            )}
                        </div>
                    </CardContent>
                </Card>

                {/* Permissions grouped by module */}
                <Card>
                    <CardHeader className="pb-3">
                        <CardTitle className="text-base font-semibold">{t('Assigned Permissions')}</CardTitle>
                        <CardDescription>{t('Permissions assigned to this role, grouped by module.')}</CardDescription>
                    </CardHeader>
                    <CardContent>
                        {assignedPermissionNames.length === 0 ? (
                            <p className="text-sm text-muted-foreground dark:text-muted-foreground py-4 text-center">
                                {t('No permissions assigned to this role.')}
                            </p>
                        ) : (
                            <div className="space-y-3">
                                {Object.entries(allPermissions as Record<string, any[]>).map(([module, modulePermissions]) => {
                                    const assignedInModule = modulePermissions.filter(p =>
                                        assignedPermissionNames.includes(p.name)
                                    );

                                    if (assignedInModule.length === 0) return null;

                                    return (
                                        <div key={module} className="border dark:border-border rounded-lg overflow-hidden">
                                            <div className="flex items-center justify-between px-4 py-2.5 bg-surface-2 dark:bg-muted border-b dark:border-border">
                                                <span className="text-xs font-semibold text-foreground dark:text-foreground">
                                                    {module}
                                                </span>
                                                <span className="text-xs text-muted-foreground dark:text-muted-foreground bg-card dark:bg-muted px-2 py-0.5 rounded-full border dark:border-border">
                                                    {assignedInModule.length} / {modulePermissions.length}
                                                </span>
                                            </div>
                                            <div className="p-3 flex flex-wrap gap-1.5">
                                                {assignedInModule.map((permission) => (
                                                    <Badge
                                                        key={permission.id}
                                                        variant="outline"
                                                        className="bg-blue-50 text-blue-700 border-blue-200 dark:bg-blue-900/20 dark:text-blue-300 dark:border-blue-800 text-xs font-normal"
                                                    >
                                                        {permission.label || permission.name}
                                                    </Badge>
                                                ))}
                                            </div>
                                        </div>
                                    );
                                })}
                            </div>
                        )}
                    </CardContent>
                </Card>

            </div>
        </PageTemplate>
    );
}
