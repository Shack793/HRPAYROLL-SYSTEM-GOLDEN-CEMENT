import { useEffect, useMemo, useState } from 'react';
import { PageTemplate } from '@/components/page-template';
import { usePage, router } from '@inertiajs/react';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { toast } from '@/components/custom-toast';
import { useInitials } from '@/hooks/use-initials';
import { useTranslation } from 'react-i18next';
import AvatarImg from '@/components/avatar-img';
import InputError from '@/components/input-error';
import {
  User,
  Phone,
  Mail,
  MapPin,
  Building,
  Briefcase,
  CreditCard,
  Calendar,
  FileText,
  Download,
  Trash2,
  Upload,
  Pencil,
  X,
} from 'lucide-react';

export default function MyProfile() {
  const { t } = useTranslation();
  const { auth, employee, documentTypes, flash, globalSettings, errors } = usePage().props as any;
  const getInitials = useInitials();

  const [activeTab, setActiveTab] = useState('basic_info');
  const [isEditing, setIsEditing] = useState(false);
  const [savingContact, setSavingContact] = useState(false);
  const [contactErrors, setContactErrors] = useState<Record<string, string>>({});
  const [contact, setContact] = useState({
    phone: '',
    date_of_birth: '',
    gender: '',
    address_line_1: '',
    address_line_2: '',
    city: '',
    state: '',
    country: '',
    postal_code: '',
    emergency_contact_name: '',
    emergency_contact_relationship: '',
    emergency_contact_number: '',
  });

  const [uploading, setUploading] = useState(false);
  const [documentTypeId, setDocumentTypeId] = useState('');
  const [expiryDate, setExpiryDate] = useState('');
  const [documentFile, setDocumentFile] = useState<File | null>(null);
  const [uploadErrors, setUploadErrors] = useState<Record<string, string>>({});
  const [fileInputKey, setFileInputKey] = useState(0);

  const emp = employee?.employee;

  const syncContact = () => {
    setContact({
      phone: emp?.phone || '',
      date_of_birth: emp?.date_of_birth ? String(emp.date_of_birth).slice(0, 10) : '',
      gender: emp?.gender || '',
      address_line_1: emp?.address_line_1 || '',
      address_line_2: emp?.address_line_2 || '',
      city: emp?.city || '',
      state: emp?.state || '',
      country: emp?.country || '',
      postal_code: emp?.postal_code || '',
      emergency_contact_name: emp?.emergency_contact_name || '',
      emergency_contact_relationship: emp?.emergency_contact_relationship || '',
      emergency_contact_number: emp?.emergency_contact_number || '',
    });
  };

  useEffect(() => {
    syncContact();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [employee?.employee]);

  useEffect(() => {
    if (flash?.success) toast.success(t(flash.success));
    if (flash?.error) toast.error(t(flash.error));
  }, [flash, t]);

  const formatDate = (value: any) => {
    if (!value) return '-';
    try {
      return window.appSettings?.formatDateTimeSimple(value, false) || new Date(value).toLocaleDateString();
    } catch {
      return String(value);
    }
  };

  const handleContactChange = (field: string, value: string) => {
    setContact((prev) => ({ ...prev, [field]: value }));
  };

  const cancelEdit = () => {
    syncContact();
    setContactErrors({});
    setIsEditing(false);
  };

  const submitContact = (e: React.FormEvent) => {
    e.preventDefault();
    setSavingContact(true);
    setContactErrors({});
    if (!globalSettings?.is_demo) toast.loading(t('Updating profile...'));

    router.put(route('hr.my-profile.update'), contact, {
      preserveScroll: true,
      onSuccess: (page) => {
        if (!globalSettings?.is_demo) toast.dismiss();
        setIsEditing(false);
        const success = (page.props as any).flash?.success;
        if (success) toast.success(t(success));
      },
      onError: (errs) => {
        if (!globalSettings?.is_demo) toast.dismiss();
        setContactErrors(errs as Record<string, string>);
        const message =
          typeof errs === 'string'
            ? errs
            : t('Failed to update profile: {{errors}}', { errors: Object.values(errs).join(', ') });
        toast.error(message);
      },
      onFinish: () => setSavingContact(false),
    });
  };

  const submitDocument = (e: React.FormEvent) => {
    e.preventDefault();
    setUploadErrors({});

    if (!documentTypeId) {
      setUploadErrors({ document_type_id: t('Please select a document type') });
      return;
    }
    if (!documentFile) {
      setUploadErrors({ file: t('Please choose a file to upload') });
      return;
    }

    const formData = new FormData();
    formData.append('document_type_id', documentTypeId);
    formData.append('file', documentFile);
    if (expiryDate) formData.append('expiry_date', expiryDate);

    setUploading(true);
    if (!globalSettings?.is_demo) toast.loading(t('Uploading document...'));

    router.post(route('hr.my-profile.documents.store'), formData, {
      forceFormData: true,
      preserveScroll: true,
      onSuccess: (page) => {
        if (!globalSettings?.is_demo) toast.dismiss();
        setDocumentTypeId('');
        setExpiryDate('');
        setDocumentFile(null);
        setFileInputKey((k) => k + 1);
        const success = (page.props as any).flash?.success;
        if (success) toast.success(t(success));
      },
      onError: (errs) => {
        if (!globalSettings?.is_demo) toast.dismiss();
        setUploadErrors(errs as Record<string, string>);
        const message =
          typeof errs === 'string'
            ? errs
            : t('Failed to upload document: {{errors}}', { errors: Object.values(errs).join(', ') });
        toast.error(message);
      },
      onFinish: () => setUploading(false),
    });
  };

  const handleDeleteDocument = (documentId: number) => {
    if (!globalSettings?.is_demo) toast.loading(t('Deleting document...'));

    router.delete(route('hr.my-profile.documents.destroy', documentId), {
      preserveScroll: true,
      onSuccess: (page) => {
        if (!globalSettings?.is_demo) toast.dismiss();
        const success = (page.props as any).flash?.success;
        if (success) toast.success(t(success));
      },
      onError: (errs) => {
        if (!globalSettings?.is_demo) toast.dismiss();
        const message =
          typeof errs === 'string'
            ? errs
            : t('Failed to delete document: {{errors}}', { errors: Object.values(errs).join(', ') });
        toast.error(message);
      },
    });
  };

  const handleDownloadDocument = (documentId: number) => {
    window.open(route('hr.my-profile.documents.download', documentId), '_blank');
  };

  const breadcrumbs = [
    { title: t('Dashboard'), href: route('dashboard') },
    { title: t('My Profile') },
  ];

  const statusClasses = useMemo(() => {
    switch (emp?.employee_status) {
      case 'active':
        return 'bg-green-50 text-green-700 ring-green-600/20';
      case 'inactive':
        return 'bg-red-50 text-red-700 ring-red-600/20';
      case 'probation':
        return 'bg-yellow-50 text-yellow-700 ring-yellow-600/20';
      default:
        return 'bg-surface-2 text-foreground ring-gray-600/20';
    }
  }, [emp?.employee_status]);

  const statusLabel = useMemo(() => {
    const map: Record<string, string> = {
      active: t('Active'),
      inactive: t('Inactive'),
      probation: t('Probation'),
      terminated: t('Terminated'),
    };
    return map[emp?.employee_status] || '-';
  }, [emp?.employee_status, t]);

  const Field = ({ label, value }: { label: string; value: any }) => (
    <div>
      <h3 className="text-xs font-medium text-muted-foreground dark:text-muted-foreground tracking-wide">{t(label)}</h3>
      <p className="text-sm font-medium text-foreground dark:text-foreground mt-1">{value || '-'}</p>
    </div>
  );

  return (
    <PageTemplate
      title={t('My Profile')}
      description={t('View your personal details, employment information and documents.')}
      url="/hr/my-profile"
      breadcrumbs={breadcrumbs}
    >
      <div className="grid grid-cols-1 xl:grid-cols-4 gap-4 lg:gap-6">
        {/* Profile Card */}
        <Card className="xl:col-span-1">
          <CardContent className="p-4 sm:p-6">
            <div className="flex flex-col items-center">
              <div className="h-24 w-24 sm:h-32 sm:w-32 rounded-full bg-primary text-white flex items-center justify-center text-2xl sm:text-3xl font-bold mb-4 overflow-hidden">
                {employee?.avatar ? (
                  <AvatarImg src={employee.avatar} alt={employee.name} className="h-full w-full object-cover" />
                ) : (
                  getInitials(employee?.name)
                )}
              </div>
              <h2 className="text-lg sm:text-xl font-bold mb-1 text-center text-foreground dark:text-foreground">{employee?.name}</h2>
              <p className="text-xs sm:text-sm text-muted-foreground dark:text-muted-foreground mb-2 text-center">{emp?.designation?.name || '-'}</p>
              <div className={`inline-flex items-center rounded-md px-2 py-1 text-xs font-medium ring-1 ring-inset mb-4 ${statusClasses}`}>
                {statusLabel}
              </div>

              <div className="w-full space-y-3">
                <div className="flex items-center">
                  <User className="h-4 w-4 mr-2 text-muted-foreground dark:text-muted-foreground" />
                  <span className="text-sm text-foreground dark:text-foreground">{t('Employee ID')}: {emp?.employee_id || '-'}</span>
                </div>
                <div className="flex items-center">
                  <Mail className="h-4 w-4 mr-2 text-muted-foreground dark:text-muted-foreground" />
                  <span className="text-sm text-foreground dark:text-foreground">{employee?.email}</span>
                </div>
                {emp?.phone && (
                  <div className="flex items-center">
                    <Phone className="h-4 w-4 mr-2 text-muted-foreground dark:text-muted-foreground" />
                    <span className="text-sm text-foreground dark:text-foreground">{emp.phone}</span>
                  </div>
                )}
                {emp?.date_of_birth && (
                  <div className="flex items-center">
                    <Calendar className="h-4 w-4 mr-2 text-muted-foreground dark:text-muted-foreground" />
                    <span className="text-sm text-foreground dark:text-foreground">{t('DOB')}: {formatDate(emp.date_of_birth)}</span>
                  </div>
                )}
                {emp?.date_of_joining && (
                  <div className="flex items-center">
                    <Calendar className="h-4 w-4 mr-2 text-muted-foreground dark:text-muted-foreground" />
                    <span className="text-sm text-foreground dark:text-foreground">{t('Joined')}: {formatDate(emp.date_of_joining)}</span>
                  </div>
                )}
                {emp?.department?.name && (
                  <div className="flex items-center">
                    <Building className="h-4 w-4 mr-2 text-muted-foreground dark:text-muted-foreground" />
                    <span className="text-sm text-foreground dark:text-foreground">{emp.department.name}</span>
                  </div>
                )}
                {emp?.branch?.name && (
                  <div className="flex items-center">
                    <Building className="h-4 w-4 mr-2 text-muted-foreground dark:text-muted-foreground" />
                    <span className="text-sm text-foreground dark:text-foreground">{emp.branch.name}</span>
                  </div>
                )}
                {emp?.employment_type && (
                  <div className="flex items-center">
                    <Briefcase className="h-4 w-4 mr-2 text-muted-foreground dark:text-muted-foreground" />
                    <span className="text-sm text-foreground dark:text-foreground">{emp.employment_type}</span>
                  </div>
                )}
              </div>
            </div>
          </CardContent>
        </Card>

        {/* Details Tabs */}
        <div className="xl:col-span-3">
          <Tabs value={activeTab} onValueChange={setActiveTab} className="w-full">
            <TabsList className="grid grid-cols-5 mb-4">
              <TabsTrigger value="basic_info">{t('Basic Info')}</TabsTrigger>
              <TabsTrigger value="employment">{t('Employment')}</TabsTrigger>
              <TabsTrigger value="contact">{t('Contact')}</TabsTrigger>
              <TabsTrigger value="banking">{t('Banking')}</TabsTrigger>
              <TabsTrigger value="documents">{t('Documents')}</TabsTrigger>
            </TabsList>

            {/* Basic Info */}
            <TabsContent value="basic_info">
              <Card>
                <CardHeader>
                  <CardTitle className="text-lg font-semibold text-foreground dark:text-foreground">{t('Basic Information')}</CardTitle>
                </CardHeader>
                <CardContent className="grid grid-cols-1 md:grid-cols-2 gap-4">
                  <Field label="Full Name" value={employee?.name} />
                  <Field label="Email" value={employee?.email} />
                  <Field label="Employee ID" value={emp?.employee_id} />
                  <Field label="Phone Number" value={emp?.phone} />
                  <Field label="Date of Birth" value={formatDate(emp?.date_of_birth)} />
                  <Field label="Gender" value={emp?.gender} />
                  <Field label="Employment Type" value={emp?.employment_type} />
                </CardContent>
              </Card>
            </TabsContent>

            {/* Employment */}
            <TabsContent value="employment">
              <Card>
                <CardHeader>
                  <CardTitle className="text-lg font-semibold text-foreground dark:text-foreground">{t('Employment Details')}</CardTitle>
                </CardHeader>
                <CardContent className="grid grid-cols-1 md:grid-cols-2 gap-4">
                  <Field label="Designation" value={emp?.designation?.name} />
                  <Field label="Department" value={emp?.department?.name} />
                  <Field label="Branch" value={emp?.branch?.name} />
                  <Field label="Shift" value={emp?.shift?.name} />
                  <Field label="Attendance Policy" value={emp?.attendancePolicy?.name} />
                  <Field label="Date of Joining" value={formatDate(emp?.date_of_joining)} />
                  <Field label="Employee Status" value={statusLabel} />
                  <p className="md:col-span-2 text-xs text-muted-foreground dark:text-muted-foreground">
                    {t('Employment details are maintained by HR. Contact your HR officer to request a change.')}
                  </p>
                </CardContent>
              </Card>
            </TabsContent>

            {/* Contact */}
            <TabsContent value="contact">
              <Card>
                <CardHeader className="flex flex-row items-center justify-between">
                  <CardTitle className="text-lg font-semibold text-foreground dark:text-foreground">{t('Contact Information')}</CardTitle>
                  {!isEditing ? (
                    <Button variant="outline" size="sm" onClick={() => setIsEditing(true)}>
                      <Pencil className="h-4 w-4 mr-2" />
                      {t('Edit')}
                    </Button>
                  ) : (
                    <Button variant="ghost" size="sm" onClick={cancelEdit}>
                      <X className="h-4 w-4 mr-2" />
                      {t('Cancel')}
                    </Button>
                  )}
                </CardHeader>
                <CardContent>
                  {!isEditing ? (
                    <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                      <Field label="Phone Number" value={emp?.phone} />
                      <Field label="Gender" value={emp?.gender} />
                      <Field label="Address Line 1" value={emp?.address_line_1} />
                      <Field label="Address Line 2" value={emp?.address_line_2} />
                      <Field label="City" value={emp?.city} />
                      <Field label="State" value={emp?.state} />
                      <Field label="Country" value={emp?.country} />
                      <Field label="Postal Code" value={emp?.postal_code} />
                      <div className="md:col-span-2 mt-2">
                        <h3 className="text-lg font-medium text-foreground dark:text-foreground mb-3">{t('Emergency Contact')}</h3>
                        <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
                          <Field label="Name" value={emp?.emergency_contact_name} />
                          <Field label="Relationship" value={emp?.emergency_contact_relationship} />
                          <Field label="Phone Number" value={emp?.emergency_contact_number} />
                        </div>
                      </div>
                    </div>
                  ) : (
                    <form onSubmit={submitContact} className="space-y-4">
                      <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
                        <div className="space-y-2">
                          <Label htmlFor="phone">{t('Phone Number')}</Label>
                          <Input id="phone" value={contact.phone} onChange={(e) => handleContactChange('phone', e.target.value)} />
                          <InputError message={contactErrors.phone} />
                        </div>
                        <div className="space-y-2">
                          <Label htmlFor="date_of_birth">{t('Date of Birth')}</Label>
                          <Input id="date_of_birth" type="date" value={contact.date_of_birth} onChange={(e) => handleContactChange('date_of_birth', e.target.value)} />
                          <InputError message={contactErrors.date_of_birth} />
                        </div>
                        <div className="space-y-2">
                          <Label htmlFor="gender">{t('Gender')}</Label>
                          <select
                            id="gender"
                            value={contact.gender}
                            onChange={(e) => handleContactChange('gender', e.target.value)}
                            className="flex h-10 w-full rounded-md border border-input bg-background px-3 py-2 text-sm ring-offset-background focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2"
                          >
                            <option value="">{t('Select gender')}</option>
                            <option value="male">{t('Male')}</option>
                            <option value="female">{t('Female')}</option>
                            <option value="other">{t('Other')}</option>
                          </select>
                          <InputError message={contactErrors.gender} />
                        </div>
                        <div className="space-y-2">
                          <Label htmlFor="postal_code">{t('Postal Code')}</Label>
                          <Input id="postal_code" value={contact.postal_code} onChange={(e) => handleContactChange('postal_code', e.target.value)} />
                          <InputError message={contactErrors.postal_code} />
                        </div>
                        <div className="space-y-2">
                          <Label htmlFor="address_line_1">{t('Address Line 1')}</Label>
                          <Input id="address_line_1" value={contact.address_line_1} onChange={(e) => handleContactChange('address_line_1', e.target.value)} />
                          <InputError message={contactErrors.address_line_1} />
                        </div>
                        <div className="space-y-2">
                          <Label htmlFor="address_line_2">{t('Address Line 2')}</Label>
                          <Input id="address_line_2" value={contact.address_line_2} onChange={(e) => handleContactChange('address_line_2', e.target.value)} />
                          <InputError message={contactErrors.address_line_2} />
                        </div>
                        <div className="space-y-2">
                          <Label htmlFor="city">{t('City')}</Label>
                          <Input id="city" value={contact.city} onChange={(e) => handleContactChange('city', e.target.value)} />
                          <InputError message={contactErrors.city} />
                        </div>
                        <div className="space-y-2">
                          <Label htmlFor="state">{t('State')}</Label>
                          <Input id="state" value={contact.state} onChange={(e) => handleContactChange('state', e.target.value)} />
                          <InputError message={contactErrors.state} />
                        </div>
                        <div className="space-y-2">
                          <Label htmlFor="country">{t('Country')}</Label>
                          <Input id="country" value={contact.country} onChange={(e) => handleContactChange('country', e.target.value)} />
                          <InputError message={contactErrors.country} />
                        </div>
                      </div>

                      <div className="pt-2">
                        <h3 className="text-lg font-medium text-foreground dark:text-foreground mb-3">{t('Emergency Contact')}</h3>
                        <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
                          <div className="space-y-2">
                            <Label htmlFor="emergency_contact_name">{t('Name')}</Label>
                            <Input id="emergency_contact_name" value={contact.emergency_contact_name} onChange={(e) => handleContactChange('emergency_contact_name', e.target.value)} />
                            <InputError message={contactErrors.emergency_contact_name} />
                          </div>
                          <div className="space-y-2">
                            <Label htmlFor="emergency_contact_relationship">{t('Relationship')}</Label>
                            <Input id="emergency_contact_relationship" value={contact.emergency_contact_relationship} onChange={(e) => handleContactChange('emergency_contact_relationship', e.target.value)} />
                            <InputError message={contactErrors.emergency_contact_relationship} />
                          </div>
                          <div className="space-y-2">
                            <Label htmlFor="emergency_contact_number">{t('Phone Number')}</Label>
                            <Input id="emergency_contact_number" value={contact.emergency_contact_number} onChange={(e) => handleContactChange('emergency_contact_number', e.target.value)} />
                            <InputError message={contactErrors.emergency_contact_number} />
                          </div>
                        </div>
                      </div>

                      <div className="flex justify-end gap-2 pt-2">
                        <Button type="button" variant="outline" onClick={cancelEdit}>
                          {t('Cancel')}
                        </Button>
                        <Button type="submit" disabled={savingContact}>
                          {savingContact ? t('Saving...') : t('Save Changes')}
                        </Button>
                      </div>
                    </form>
                  )}
                </CardContent>
              </Card>
            </TabsContent>

            {/* Banking */}
            <TabsContent value="banking">
              <Card>
                <CardHeader>
                  <CardTitle className="text-lg font-semibold text-foreground dark:text-foreground">{t('Banking Information')}</CardTitle>
                </CardHeader>
                <CardContent className="grid grid-cols-1 md:grid-cols-2 gap-4">
                  <Field label="Bank Name" value={emp?.bank_name} />
                  <Field label="Account Holder Name" value={emp?.account_holder_name} />
                  <Field label="Account Number" value={emp?.account_number} />
                  <Field label="Bank Identifier Code" value={emp?.bank_identifier_code} />
                  <Field label="Bank Branch" value={emp?.bank_branch} />
                  <Field label="Tax Payer ID" value={emp?.tax_payer_id} />
                  <p className="md:col-span-2 text-xs text-muted-foreground dark:text-muted-foreground">
                    <CreditCard className="inline h-3.5 w-3.5 mr-1" />
                    {t('Banking information is maintained by HR. Contact your HR officer to request a change.')}
                  </p>
                </CardContent>
              </Card>
            </TabsContent>

            {/* Documents */}
            <TabsContent value="documents">
              <Card>
                <CardHeader>
                  <CardTitle className="text-lg font-semibold text-foreground dark:text-foreground">{t('Documents')}</CardTitle>
                </CardHeader>
                <CardContent className="space-y-6">
                  {/* Upload form */}
                  <form onSubmit={submitDocument} className="grid grid-cols-1 md:grid-cols-4 gap-3 items-end border rounded-lg p-4 bg-muted/30">
                    <div className="space-y-2">
                      <Label htmlFor="document_type_id">{t('Document Type')}</Label>
                      <select
                        id="document_type_id"
                        value={documentTypeId}
                        onChange={(e) => setDocumentTypeId(e.target.value)}
                        className="flex h-10 w-full rounded-md border border-input bg-background px-3 py-2 text-sm ring-offset-background focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2"
                      >
                        <option value="">{t('Select document type')}</option>
                        {(documentTypes || []).map((type: any) => (
                          <option key={type.id} value={type.id}>
                            {type.name}{type.is_required ? ' *' : ''}
                          </option>
                        ))}
                      </select>
                      <InputError message={uploadErrors.document_type_id} />
                    </div>
                    <div className="space-y-2">
                      <Label htmlFor="document_file">{t('File')}</Label>
                      <Input
                        key={fileInputKey}
                        id="document_file"
                        type="file"
                        accept=".jpg,.jpeg,.png,.pdf,.doc,.docx"
                        onChange={(e) => setDocumentFile(e.target.files?.[0] || null)}
                      />
                      <InputError message={uploadErrors.file} />
                    </div>
                    <div className="space-y-2">
                      <Label htmlFor="expiry_date">{t('Expiry Date')}</Label>
                      <Input id="expiry_date" type="date" value={expiryDate} onChange={(e) => setExpiryDate(e.target.value)} />
                      <InputError message={uploadErrors.expiry_date} />
                    </div>
                    <Button type="submit" disabled={uploading}>
                      <Upload className="h-4 w-4 mr-2" />
                      {uploading ? t('Uploading...') : t('Upload')}
                    </Button>
                  </form>

                  {/* Document list */}
                  {emp?.documents && emp.documents.length > 0 ? (
                    <div className="space-y-3">
                      {emp.documents.map((document: any) => (
                        <div key={document.id} className="flex items-center justify-between border rounded-lg p-3">
                          <div className="flex items-center min-w-0">
                            <FileText className="h-8 w-8 mr-3 text-muted-foreground shrink-0" />
                            <div className="min-w-0">
                              <p className="text-sm font-medium text-foreground dark:text-foreground truncate">
                                {document.document_type?.name || document.documentType?.name || t('Document')}
                              </p>
                              <div className="flex flex-wrap items-center gap-2 mt-1">
                                <span
                                  className={`inline-flex items-center rounded-md px-2 py-0.5 text-xs font-medium ring-1 ring-inset ${
                                    document.verification_status === 'verified'
                                      ? 'bg-green-50 text-green-700 ring-green-600/20'
                                      : document.verification_status === 'rejected'
                                        ? 'bg-red-50 text-red-700 ring-red-600/20'
                                        : 'bg-yellow-50 text-yellow-700 ring-yellow-600/20'
                                  }`}
                                >
                                  {document.verification_status === 'verified'
                                    ? t('Verified')
                                    : document.verification_status === 'rejected'
                                      ? t('Rejected')
                                      : t('Pending')}
                                </span>
                                {document.expiry_date && (
                                  <span className="text-xs text-muted-foreground">
                                    {t('Expires')}: {formatDate(document.expiry_date)}
                                  </span>
                                )}
                              </div>
                            </div>
                          </div>
                          <div className="flex items-center gap-2 ml-3">
                            <Button variant="outline" size="icon" onClick={() => handleDownloadDocument(document.id)} title={t('Download')}>
                              <Download className="h-4 w-4" />
                            </Button>
                            <Button variant="outline" size="icon" onClick={() => handleDeleteDocument(document.id)} title={t('Delete')}>
                              <Trash2 className="h-4 w-4" />
                            </Button>
                          </div>
                        </div>
                      ))}
                    </div>
                  ) : (
                    <div className="text-center py-8 text-muted-foreground dark:text-muted-foreground">
                      <FileText className="h-12 w-12 mx-auto mb-2 opacity-50" />
                      <p>{t('No documents found')}</p>
                    </div>
                  )}
                </CardContent>
              </Card>
            </TabsContent>
          </Tabs>
        </div>
      </div>
    </PageTemplate>
  );
}
