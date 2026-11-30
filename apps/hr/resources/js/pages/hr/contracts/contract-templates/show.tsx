import { PageTemplate } from '@/components/page-template';
import { usePage, router } from '@inertiajs/react';
import { useTranslation } from 'react-i18next';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { ArrowLeft, Edit, FileText, Star, Code, Tag, Calendar } from 'lucide-react';
import { hasPermission } from '@/utils/authorization';

export default function ShowContractTemplate() {
    const { t } = useTranslation();
    const { auth, contractTemplate } = usePage().props as any;
    const permissions = auth?.permissions || [];

    const breadcrumbs = [
        { title: t('Dashboard'), href: route('dashboard') },
        { title: t('Documents & Contracts') },
        { title: t('Contract Templates'), href: route('hr.contracts.contract-templates.index') },
        { title: t('View') },
    ];

    const pageActions: any[] = [
        {
            label: t('Back'),
            icon: <ArrowLeft className="h-4 w-4 mr-2" />,
            variant: 'outline',
            onClick: () => router.get(route('hr.contracts.contract-templates.index')),
        },
    ];

    const variables: string[] = Array.isArray(contractTemplate.variables) ? contractTemplate.variables : [];
    const clauses: string[] = Array.isArray(contractTemplate.clauses) ? contractTemplate.clauses : [];

    return (
        <PageTemplate
            title={t('View Contract Template')}
            description={t("Preview the content and details of this contract template.")}
            breadcrumbs={breadcrumbs}
            actions={pageActions}
        >
            <div className="space-y-6">
                {/* Basic Information */}
                <Card>
                    <CardHeader>
                        <CardTitle className="text-lg font-semibold text-foreground dark:text-foreground">
                            {t('Basic Information')}
                        </CardTitle>
                    </CardHeader>
                    <CardContent>
                        <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
                            <div>
                                <p className="text-xs font-medium text-muted-foreground dark:text-muted-foreground mb-1">{t('Template Name')}</p>
                                <div className="flex items-center gap-2">
                                    <div className="w-8 h-8 rounded-lg bg-blue-100 dark:bg-blue-900/30 flex items-center justify-center shrink-0">
                                        <FileText className="h-4 w-4 text-blue-600 dark:text-blue-400" />
                                    </div>
                                    <div className="flex items-center gap-1.5">
                                        <p className="text-sm font-semibold text-foreground dark:text-foreground">{contractTemplate.name}</p>
                                        {contractTemplate.is_default && (
                                            <Star className="h-4 w-4 text-yellow-500 fill-current" />
                                        )}
                                    </div>
                                </div>
                            </div>

                            <div>
                                <p className="text-xs font-medium text-muted-foreground dark:text-muted-foreground mb-1">{t('Contract Type')}</p>
                                <div className="flex items-center gap-1.5">
                                    <Tag className="h-4 w-4 text-muted-foreground" />
                                    <p className="text-sm text-foreground dark:text-foreground">{contractTemplate.contract_type?.name || '-'}</p>
                                </div>
                            </div>

                            <div>
                                <p className="text-xs font-medium text-muted-foreground dark:text-muted-foreground mb-1">{t('Status')}</p>
                                <span className={`inline-flex items-center rounded-md px-2 py-1 text-xs font-medium ring-1 ring-inset ${
                                    contractTemplate.status === 'active'
                                        ? 'bg-green-50 text-green-700 ring-green-600/20'
                                        : 'bg-red-50 text-red-700 ring-red-600/20'
                                }`}>
                                    {contractTemplate.status === 'active' ? t('Active') : t('Inactive')}
                                </span>
                            </div>

                            <div>
                                <p className="text-xs font-medium text-muted-foreground dark:text-muted-foreground mb-1">{t('Created At')}</p>
                                <div className="flex items-center gap-1.5">
                                    <Calendar className="h-4 w-4 text-muted-foreground" />
                                    <p className="text-sm text-foreground dark:text-foreground">{window.appSettings?.formatDateTimeSimple(contractTemplate.created_at, false) || new Date(contractTemplate.created_at).toLocaleDateString()}</p>
                                </div>
                            </div>

                            {contractTemplate.description && (
                                <div className="md:col-span-2">
                                    <p className="text-xs font-medium text-muted-foreground dark:text-muted-foreground mb-1">{t('Description')}</p>
                                    <p className="text-sm text-foreground dark:text-foreground">{contractTemplate.description}</p>
                                </div>
                            )}
                        </div>
                    </CardContent>
                </Card>

                {/* Template Content */}
                <Card>
                    <CardHeader>
                        <CardTitle className="text-lg font-semibold text-foreground dark:text-foreground">
                            {t('Template Content')}
                        </CardTitle>
                    </CardHeader>
                    <CardContent>
                        <div className="bg-surface-2 dark:bg-muted rounded-lg border border-border dark:border-border p-4">
                            <pre className="whitespace-pre-wrap text-sm font-mono text-foreground dark:text-foreground">
                                {contractTemplate.template_content || t('No content available')}
                            </pre>
                        </div>
                        <p className="text-xs text-muted-foreground dark:text-muted-foreground mt-2">
                            {contractTemplate.template_content?.length || 0} {t('characters')}
                        </p>
                    </CardContent>
                </Card>

                {/* Variables */}
                {variables.length > 0 && (
                    <Card>
                        <CardHeader>
                            <CardTitle className="flex items-center gap-2 text-lg font-semibold text-foreground dark:text-foreground">
                                <Code className="h-5 w-5 text-muted-foreground" />
                                {t('Variables')}
                                <span className="text-sm font-normal text-muted-foreground">({variables.length})</span>
                            </CardTitle>
                        </CardHeader>
                        <CardContent>
                            <div className="flex flex-wrap gap-2">
                                {variables.map((variable: string, index: number) => (
                                    <span
                                        key={index}
                                        className="inline-flex items-center rounded-md bg-blue-50 dark:bg-blue-900/20 px-2.5 py-1 text-xs font-medium text-blue-700 dark:text-blue-300 ring-1 ring-inset ring-blue-600/20"
                                    >
                                        {`{{${variable}}}`}
                                    </span>
                                ))}
                            </div>
                        </CardContent>
                    </Card>
                )}

                {/* Clauses */}
                {clauses.length > 0 && (
                    <Card>
                        <CardHeader>
                            <CardTitle className="text-lg font-semibold text-foreground dark:text-foreground">
                                {t('Clauses')}
                                <span className="text-sm font-normal text-muted-foreground ml-2">({clauses.length})</span>
                            </CardTitle>
                        </CardHeader>
                        <CardContent>
                            <div className="flex flex-wrap gap-2">
                                {clauses.map((clause: string, index: number) => (
                                    <span
                                        key={index}
                                        className="inline-flex items-center rounded-md bg-surface-2 dark:bg-muted px-2.5 py-1 text-xs font-medium text-foreground dark:text-foreground ring-1 ring-inset ring-gray-600/20"
                                    >
                                        {clause}
                                    </span>
                                ))}
                            </div>
                        </CardContent>
                    </Card>
                )}
            </div>
        </PageTemplate>
    );
}
