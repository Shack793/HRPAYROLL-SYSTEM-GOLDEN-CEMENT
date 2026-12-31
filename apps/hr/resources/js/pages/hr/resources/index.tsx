import { FormEvent, useState } from 'react';
import { usePage, router } from '@inertiajs/react';
import { Download, Eye, FileText, Upload } from 'lucide-react';
import { PageTemplate } from '@/components/page-template';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { toast } from '@/components/custom-toast';
import { useTranslation } from 'react-i18next';

type Resource = {
  id: number;
  title: string;
  description: string | null;
  file_name: string;
  mime_type: string;
  file_size: number;
  status: 'draft' | 'published';
  created_at: string;
};

export default function EmployeeResources() {
  const { t } = useTranslation();
  const { resources = [], roles = [], departments = [], canManage, maxFileSizeMb } = usePage().props as unknown as {
    resources: Resource[];
    roles: Array<{ name: string; label: string }>;
    departments: Array<{ id: number; name: string; department_ids?: number[] }>;
    canManage: boolean;
    maxFileSizeMb: number;
  };
  const [title, setTitle] = useState('');
  const [description, setDescription] = useState('');
  const [file, setFile] = useState<File | null>(null);
  const [roleNames, setRoleNames] = useState<string[]>([]);
  const [departmentIds, setDepartmentIds] = useState<string[]>([]);
  const [status, setStatus] = useState<'draft' | 'published'>('published');
  const [preview, setPreview] = useState<Resource | null>(null);

  const submit = (event: FormEvent) => {
    event.preventDefault();
    const formData = new FormData();
    formData.append('title', title);
    formData.append('description', description);
    formData.append('status', status);
    if (file) formData.append('file', file);
    roleNames.forEach((role, index) => formData.append(`role_names[${index}]`, role));
    departmentIds.forEach((departmentId, index) => formData.append(`department_ids[${index}]`, departmentId));

    router.post(route('hr.resources.store'), formData, {
      forceFormData: true,
      onSuccess: (page) => {
        const flash = page.props.flash as { success?: string; error?: string } | undefined;
        if (flash?.success) {
          toast.success(t(flash.success));
          setTitle('');
          setDescription('');
          setFile(null);
          setRoleNames([]);
          setDepartmentIds([]);
        } else if (flash?.error) toast.error(t(flash.error));
      },
      onError: (errors) => toast.error(Object.values(errors).join(', ') || t('Unable to upload resource.')),
    });
  };

  const formatSize = (bytes: number) => bytes < 1024 * 1024
    ? `${Math.max(1, Math.round(bytes / 1024))} KB`
    : `${(bytes / (1024 * 1024)).toFixed(1)} MB`;

  return (
    <PageTemplate title={t('Resources')} description={t('Policies, guides and other files shared with your role or department.')} url="/resources">
      <div className="space-y-6">
        {canManage && (
          <Card>
            <CardHeader><CardTitle>{t('Add a resource')}</CardTitle></CardHeader>
            <CardContent>
              <form onSubmit={submit} className="grid gap-4 md:grid-cols-2">
                <label className="grid gap-1 text-sm">
                  {t('Title')}
                  <input className="rounded-md border bg-background px-3 py-2" required maxLength={255} value={title} onChange={(event) => setTitle(event.target.value)} />
                </label>
                <label className="grid gap-1 text-sm">
                  {t('File')}
                  <input className="rounded-md border bg-background px-3 py-2" type="file" required accept=".pdf,.doc,.docx,.odt,.rtf,.txt,.jpg,.jpeg,.png,.webp" onChange={(event) => setFile(event.target.files?.[0] ?? null)} />
                  <span className="text-xs text-muted-foreground">{t('Maximum file size: {{size}} MB', { size: maxFileSizeMb })}</span>
                </label>
                <label className="grid gap-1 text-sm md:col-span-2">
                  {t('Description')}
                  <textarea className="min-h-20 rounded-md border bg-background px-3 py-2" maxLength={5000} value={description} onChange={(event) => setDescription(event.target.value)} />
                </label>
                <fieldset className="grid gap-2 md:col-span-2">
                  <legend className="mb-1 text-sm font-medium">{t('Visible to roles')}</legend>
                  <div className="flex flex-wrap gap-3">
                    {roles.map((role) => (
                      <label key={role.name} className="flex items-center gap-2 text-sm">
                        <input type="checkbox" checked={roleNames.includes(role.name)} onChange={(event) => setRoleNames((current) => event.target.checked ? [...current, role.name] : current.filter((value) => value !== role.name))} />
                        {role.label}
                      </label>
                    ))}
                  </div>
                </fieldset>
                <fieldset className="grid gap-2 md:col-span-2">
                  <legend className="mb-1 text-sm font-medium">{t('Visible to departments')}</legend>
                  {departments.length === 0 ? (
                    <p className="text-xs text-muted-foreground">{t('No departments have been created yet. Add departments under Settings to make them available here.')}</p>
                  ) : (
                    <div className="flex flex-wrap gap-3">
                      {departments.map((department) => {
                        const groupIds = (department.department_ids?.length ? department.department_ids : [department.id]).map(String);
                        const allSelected = groupIds.every((id) => departmentIds.includes(id));
                        return (
                          <label key={department.id} className="flex items-center gap-2 text-sm">
                            <input
                              type="checkbox"
                              checked={allSelected}
                              onChange={(event) =>
                                setDepartmentIds((current) =>
                                  event.target.checked
                                    ? Array.from(new Set([...current, ...groupIds]))
                                    : current.filter((value) => !groupIds.includes(value)),
                                )
                              }
                            />
                            {department.name}
                          </label>
                        );
                      })}
                    </div>
                  )}
                </fieldset>
                <label className="grid gap-1 text-sm">
                  {t('Publication')}
                  <select className="rounded-md border bg-background px-3 py-2" value={status} onChange={(event) => setStatus(event.target.value as 'draft' | 'published')}>
                    <option value="published">{t('Published')}</option>
                    <option value="draft">{t('Draft')}</option>
                  </select>
                </label>
                <div className="flex items-end">
                  <Button type="submit" disabled={!file || (roleNames.length === 0 && departmentIds.length === 0)}><Upload className="mr-2 h-4 w-4" />{t('Upload resource')}</Button>
                </div>
              </form>
            </CardContent>
          </Card>
        )}

        <div className="grid gap-4 md:grid-cols-2 xl:grid-cols-3">
          {resources.map((resource: Resource) => {
            const canPreview = resource.mime_type.startsWith('image/') || resource.mime_type === 'application/pdf';
            return (
              <Card key={resource.id}>
                <CardHeader className="flex-row items-start justify-between space-y-0">
                  <div className="flex gap-3">
                    <FileText className="mt-1 h-5 w-5 shrink-0 text-primary" />
                    <div><CardTitle className="text-base">{resource.title}</CardTitle><p className="mt-1 text-xs text-muted-foreground">{resource.file_name} · {formatSize(resource.file_size)}</p></div>
                  </div>
                  {canManage && <span className="text-xs capitalize text-muted-foreground">{resource.status}</span>}
                </CardHeader>
                <CardContent>
                  {resource.description && <p className="mb-4 whitespace-pre-wrap text-sm text-muted-foreground">{resource.description}</p>}
                  <div className="flex gap-2">
                    {canPreview && <Button variant="outline" size="sm" onClick={() => setPreview(resource)}><Eye className="mr-2 h-4 w-4" />{t('Preview')}</Button>}
                    <Button size="sm" onClick={() => window.location.assign(route('hr.resources.download', resource.id))}><Download className="mr-2 h-4 w-4" />{t('Download')}</Button>
                  </div>
                </CardContent>
              </Card>
            );
          })}
          {resources.length === 0 && <p className="text-sm text-muted-foreground">{t('No resources are available for your role or department.')}</p>}
        </div>

        {preview && (
          <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4" role="dialog" aria-modal="true" aria-label={preview.title} onClick={() => setPreview(null)}>
            <div className="flex max-h-full w-full max-w-5xl flex-col rounded-lg bg-background p-4" onClick={(event) => event.stopPropagation()}>
              <div className="mb-3 flex items-center justify-between"><h2 className="font-semibold">{preview.title}</h2><Button variant="outline" onClick={() => setPreview(null)}>{t('Close')}</Button></div>
              {preview.mime_type === 'application/pdf'
                ? <iframe title={preview.title} className="h-[75vh] w-full" src={route('hr.resources.preview', preview.id)} />
                : <img alt={preview.title} className="max-h-[75vh] max-w-full self-center object-contain" src={route('hr.resources.preview', preview.id)} />}
            </div>
          </div>
        )}
      </div>
    </PageTemplate>
  );
}
