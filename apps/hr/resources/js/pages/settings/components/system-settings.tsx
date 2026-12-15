import { Button } from '@/components/ui/button';
import { Label } from '@/components/ui/label';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { Input } from '@/components/ui/input';
import { Switch } from '@/components/ui/switch';
import { useState, useEffect } from 'react';
import { Save } from 'lucide-react';
import { SettingsSection } from '@/components/settings-section';
import { useTranslation } from 'react-i18next';
import { router, usePage } from '@inertiajs/react';
import { toast } from '@/components/custom-toast';
import languageData from '@/../../resources/lang/language.json';
import ReactCountryFlag from 'react-country-flag';
import { isSaaS } from '@/utils/helpers';
interface SystemSettingsProps {
  settings?: Record<string, unknown>;
  timezones?: Record<string, string>;
  dateFormats?: Record<string, string>;
  timeFormats?: Record<string, string>;
  isCompanyUser?: boolean;
}

interface SystemSettingsState {
  defaultLanguage: string;
  dateFormat: string;
  timeFormat: string;
  calendarStartDay: string;
  defaultTimezone: string;
  emailVerification: boolean;
  landingPageEnabled: boolean;
  ipRestrictionEnabled: boolean;
  userRegistrationEnabled: boolean;
  termsConditionsUrl: string;
}

const getStringSetting = (value: unknown, fallback: string) =>
  typeof value === 'string' ? value : fallback;

const getBooleanSetting = (value: unknown, fallback: boolean) => {
  if (value === undefined) return fallback;
  return value === true || value === 1 || value === 'true' || value === '1';
};

export default function SystemSettings({
  settings = {},
  timezones = {},
  dateFormats = {},
  timeFormats = {},
  isCompanyUser = false
}: SystemSettingsProps) {
  const { t } = useTranslation();
  const pageProps = usePage().props as any;
  // Default settings
  const defaultSettings = {
    defaultLanguage: 'en',
    dateFormat: 'MM/DD/YYYY',
    timeFormat: '12h',
    calendarStartDay: 'sunday',
    defaultTimezone: 'UTC',
    emailVerification: false,
    landingPageEnabled: true,
    ipRestrictionEnabled: false,
    userRegistrationEnabled: true,
    termsConditionsUrl: ''
  };

  // Combine settings from props and page props
  const settingsData: Record<string, unknown> = Object.keys(settings).length > 0
    ? settings
    : (pageProps.settings || {});

  // Initialize state with merged settings
  const [timezoneSearch, setTimezoneSearch] = useState('');
  const [systemSettings, setSystemSettings] = useState<SystemSettingsState>(() => ({
    defaultLanguage: getStringSetting(settingsData.defaultLanguage, defaultSettings.defaultLanguage),
    dateFormat: getStringSetting(settingsData.dateFormat, defaultSettings.dateFormat),
    timeFormat: getStringSetting(settingsData.timeFormat, defaultSettings.timeFormat),
    calendarStartDay: getStringSetting(settingsData.calendarStartDay, defaultSettings.calendarStartDay),
    defaultTimezone: getStringSetting(settingsData.defaultTimezone, defaultSettings.defaultTimezone),
    emailVerification: getBooleanSetting(settingsData.emailVerification, defaultSettings.emailVerification),
    landingPageEnabled: getBooleanSetting(settingsData.landingPageEnabled, defaultSettings.landingPageEnabled),
    ipRestrictionEnabled: getBooleanSetting(settingsData.ipRestrictionEnabled, defaultSettings.ipRestrictionEnabled),
    userRegistrationEnabled: getBooleanSetting(settingsData.userRegistrationEnabled, defaultSettings.userRegistrationEnabled),
    termsConditionsUrl: getStringSetting(settingsData.termsConditionsUrl, defaultSettings.termsConditionsUrl)
  }));

  // Update state when settings change
  useEffect(() => {
    if (Object.keys(settingsData).length > 0) {
      setSystemSettings({
        defaultLanguage: getStringSetting(settingsData.defaultLanguage, defaultSettings.defaultLanguage),
        dateFormat: getStringSetting(settingsData.dateFormat, defaultSettings.dateFormat),
        timeFormat: getStringSetting(settingsData.timeFormat, defaultSettings.timeFormat),
        calendarStartDay: getStringSetting(settingsData.calendarStartDay, defaultSettings.calendarStartDay),
        defaultTimezone: getStringSetting(settingsData.defaultTimezone, defaultSettings.defaultTimezone),
        emailVerification: getBooleanSetting(settingsData.emailVerification, defaultSettings.emailVerification),
        landingPageEnabled: getBooleanSetting(settingsData.landingPageEnabled, defaultSettings.landingPageEnabled),
        ipRestrictionEnabled: getBooleanSetting(settingsData.ipRestrictionEnabled, defaultSettings.ipRestrictionEnabled),
        userRegistrationEnabled: getBooleanSetting(settingsData.userRegistrationEnabled, defaultSettings.userRegistrationEnabled),
        termsConditionsUrl: getStringSetting(settingsData.termsConditionsUrl, defaultSettings.termsConditionsUrl)
      });
    }
  }, [settingsData]);


  // Handle system settings form changes
  const handleSystemSettingsChange = <K extends keyof SystemSettingsState>(field: K, value: SystemSettingsState[K]) => {
    setSystemSettings(prev => ({
      ...prev,
      [field]: value
    }));
  };

  // Handle system settings form submission
  const submitSystemSettings = (e: React.FormEvent) => {
    e.preventDefault();

    // Create clean settings object
    const cleanSettings = {
      defaultLanguage: systemSettings.defaultLanguage,
      dateFormat: systemSettings.dateFormat,
      timeFormat: systemSettings.timeFormat,
      calendarStartDay: systemSettings.calendarStartDay,
      defaultTimezone: systemSettings.defaultTimezone,
      emailVerification: Boolean(systemSettings.emailVerification),
      landingPageEnabled: Boolean(systemSettings.landingPageEnabled),
      ipRestrictionEnabled: systemSettings.ipRestrictionEnabled ? 1 : 0,
      userRegistrationEnabled: systemSettings.userRegistrationEnabled ? 1 : 0,
      termsConditionsUrl: systemSettings.termsConditionsUrl
    };

    // Only include email verification, landing page and user registration for non-company users
    if (!isCompanyUser) {
      cleanSettings.emailVerification = Boolean(systemSettings.emailVerification);
      cleanSettings.landingPageEnabled = Boolean(systemSettings.landingPageEnabled);
      cleanSettings.userRegistrationEnabled = systemSettings.userRegistrationEnabled ? 1 : 0;
    }

    // IP Restriction is available for company users
    if (isCompanyUser) {
      cleanSettings.ipRestrictionEnabled = systemSettings.ipRestrictionEnabled ? 1 : 0;
    }

    // Submit to backend using Inertia
    router.post(route('settings.system.update'), cleanSettings, {
      preserveScroll: true,
      onSuccess: (page) => {
        const flash = page.props.flash as { success?: string; error?: string } | undefined;
        const successMessage = flash?.success;
        const errorMessage = flash?.error;

        if (successMessage) {
          toast.success(successMessage);
        } else if (errorMessage) {
          toast.error(errorMessage);
        }
      },
      onError: (errors) => {
        const errorMessage = errors.error || Object.values(errors).join(', ') || t('Failed to update system settings');
        toast.error(errorMessage);
      }
    });
  };

  // Filter timezones based on search
  const filteredTimezones = Object.entries(timezones).filter(([timezone, description]) =>
    timezone.toLowerCase().includes(timezoneSearch.toLowerCase()) ||
    description.toLowerCase().includes(timezoneSearch.toLowerCase())
  );

  return (
    <SettingsSection
      title={t("System Settings")}
      description={t("Configure system-wide settings for your application")}
      action={
        <Button type="submit" form="system-settings-form" size="sm">
          <Save className="h-4 w-4 mr-2" />
          {t("Save Changes")}
        </Button>
      }
    >
      <form id="system-settings-form" onSubmit={submitSystemSettings} className="space-y-6">
        <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
          <div className="grid gap-2">
            <Label htmlFor="defaultLanguage">{t("Default Language")}</Label>
            <Select
              value={systemSettings.defaultLanguage}
              onValueChange={(value) => handleSystemSettingsChange('defaultLanguage', value)}
            >
              <SelectTrigger>
                <SelectValue placeholder={t("Select language")}>
                  {systemSettings.defaultLanguage && (() => {
                    const selectedLang = languageData.find(lang => lang.code === systemSettings.defaultLanguage);
                    return selectedLang ? <div className="flex items-center space-x-2">
                      <ReactCountryFlag
                        countryCode={selectedLang.countryCode}
                        svg
                        style={{
                          width: '1.2em',
                          height: '1.2em',
                        }}
                      /> <span>
                        {selectedLang.name}
                      </span> </div> : t("Select language");
                  })()}
                </SelectValue>
              </SelectTrigger>
              <SelectContent>
                {languageData.map((language) => (
                  <SelectItem key={language.code} value={language.code}>
                    <div className="flex items-center space-x-2">
                      <ReactCountryFlag
                        countryCode={language.countryCode}
                        svg
                        style={{
                          width: '1.2em',
                          height: '1.2em',
                        }}
                      /> <span>
                        {language.name}
                      </span>
                    </div>
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </div>

          <div className="grid gap-2">
            <Label htmlFor="dateFormat">{t("Date Format")}</Label>
            <Select
              value={systemSettings.dateFormat}
              onValueChange={(value) => handleSystemSettingsChange('dateFormat', value)}
            >
              <SelectTrigger>
                <SelectValue placeholder={t("Select date format")} />
              </SelectTrigger>
              <SelectContent>
                {Object.keys(dateFormats).length > 0 ?
                  Object.entries(dateFormats).map(([format, example]) => (
                    <SelectItem key={format} value={format}>
                      <div className="flex items-center justify-between w-full">
                        <span>{format}</span>
                        <span className="text-muted-foreground text-sm ml-4">({example})</span>
                      </div>
                    </SelectItem>
                  )) : (
                    <>
                      <SelectItem value="M j, Y">Jan 1, 2025</SelectItem>
                      <SelectItem value="d-m-Y">01-01-2025</SelectItem>
                      <SelectItem value="Y-m-d">2025-01-01</SelectItem>
                      <SelectItem value="F j, Y">January 1, 2025</SelectItem>
                    </>
                  )
                }
              </SelectContent>
            </Select>
          </div>

          <div className="grid gap-2">
            <Label htmlFor="timeFormat">{t("Time Format")}</Label>
            <Select
              value={systemSettings.timeFormat}
              onValueChange={(value) => handleSystemSettingsChange('timeFormat', value)}
            >
              <SelectTrigger>
                <SelectValue placeholder={t("Select time format")} />
              </SelectTrigger>
              <SelectContent>
                {Object.keys(timeFormats).length > 0 ?
                  Object.entries(timeFormats).map(([format, example]) => (
                    <SelectItem key={format} value={format}>
                      <div className="flex items-center justify-between w-full">
                        <span>{format}</span>
                        <span className="text-muted-foreground text-sm ml-4">({example})</span>
                      </div>
                    </SelectItem>
                  )) : (
                    <>
                      <SelectItem value="g:i A">1:30 PM</SelectItem>
                      <SelectItem value="H:i">13:30</SelectItem>
                      <SelectItem value="g:i a">1:30 pm</SelectItem>
                    </>
                  )
                }
              </SelectContent>
            </Select>
          </div>

          {/* SaaS Version - Super Admin Only */}
          {!isCompanyUser && (
            <>
              <div className="grid gap-2">
                <Label htmlFor="calendarStartDay">{t("Calendar Start Day")}</Label>
                <Select
                  value={systemSettings.calendarStartDay}
                  onValueChange={(value) => handleSystemSettingsChange('calendarStartDay', value)}
                >
                  <SelectTrigger>
                    <SelectValue placeholder={t("Select start day")} />
                  </SelectTrigger>
                  <SelectContent>
                    <SelectItem value="sunday">{t("Sunday")}</SelectItem>
                    <SelectItem value="monday">{t("Monday")}</SelectItem>
                  </SelectContent>
                </Select>
              </div>
            </>)}

          <div className="grid gap-2 md:col-span-2">
            <Label htmlFor="defaultTimezone">{t("Default Timezone")}</Label>
            <Select
              value={systemSettings.defaultTimezone}
              onValueChange={(value) => handleSystemSettingsChange('defaultTimezone', value)}
            >
              <SelectTrigger>
                <SelectValue placeholder={t("Select timezone")} />
              </SelectTrigger>
              <SelectContent>
                <div className="p-2">
                  <Input
                    placeholder={t("Search timezones...")}
                    value={timezoneSearch}
                    onChange={(e) => setTimezoneSearch(e.target.value)}
                    className="mb-2"
                  />
                </div>
                <div className="max-h-60 overflow-y-auto">
                  {Object.keys(timezones).length > 0 ?
                    filteredTimezones.map(([timezone, description]) => (
                      <SelectItem key={timezone} value={timezone}>
                        {description}
                      </SelectItem>
                    )) : (
                      <>
                        <SelectItem value="UTC">UTC</SelectItem>
                        <SelectItem value="America/New_York">Eastern Time (ET)</SelectItem>
                        <SelectItem value="America/Chicago">Central Time (CT)</SelectItem>
                        <SelectItem value="Europe/London">London (GMT)</SelectItem>
                      </>
                    )
                  }
                </div>
              </SelectContent>
            </Select>
          </div>

          {/* SaaS Version - Super Admin Only */}
          {!isCompanyUser && (
            <>
              <div className="grid gap-2 md:col-span-2">
                <div className="flex items-center justify-between">
                  <div className="space-y-0.5">
                    <Label htmlFor="emailVerification">{t("Email Verification")}</Label>
                    <p className="text-sm text-muted-foreground">
                      {t("Require users to verify their email addresses")}
                    </p>
                  </div>
                  <Switch
                    id="emailVerification"
                    checked={systemSettings.emailVerification}
                    onCheckedChange={(checked) => handleSystemSettingsChange('emailVerification', checked)}
                  />
                </div>
              </div>

              <div className="grid gap-2 md:col-span-2">
                <div className="flex items-center justify-between">
                  <div className="space-y-0.5">
                    <Label htmlFor="landingPageEnabled">{t("Landing Page")}</Label>
                    <p className="text-sm text-muted-foreground">
                      {t("Enable or disable the public landing page")}
                    </p>
                  </div>
                  <Switch
                    id="landingPageEnabled"
                    checked={systemSettings.landingPageEnabled}
                    onCheckedChange={(checked) => handleSystemSettingsChange('landingPageEnabled', checked)}
                  />
                </div>
              </div>

              <div className="grid gap-2 md:col-span-2">
                <div className="flex items-center justify-between">
                  <div className="space-y-0.5">
                    <Label htmlFor="userRegistrationEnabled">{t("User Registration")}</Label>
                    <p className="text-sm text-muted-foreground">
                      {t("Allow new users to create accounts on your platform")}
                    </p>
                  </div>
                  <Switch
                    id="userRegistrationEnabled"
                    checked={systemSettings.userRegistrationEnabled}
                    onCheckedChange={(checked) => handleSystemSettingsChange('userRegistrationEnabled', checked)}
                  />
                </div>
              </div>

              <div className="grid gap-2 md:col-span-2">
                <Label htmlFor="termsConditionsUrl">{t("Terms and Conditions URL")}</Label>
                <Input
                  id="termsConditionsUrl"
                  type="url"
                  placeholder="https://example.com/terms"
                  value={systemSettings.termsConditionsUrl}
                  onChange={(e) => handleSystemSettingsChange('termsConditionsUrl', e.target.value)}
                />
                <p className="text-sm text-muted-foreground">
                  {t("Enter the URL for your Terms and Conditions page that will be linked in the registration form")}
                </p>
              </div>
            </>
          )}

          {/* Non-SaaS Version - Company Only */}
          {isCompanyUser && (
            <>
              <div className="grid gap-2 md:col-span-2">
                <div className="flex items-center justify-between">
                  <div className="space-y-0.5">
                    <Label htmlFor="ipRestrictionEnabled">{t("Attendance verification network")}</Label>
                    <p className="text-sm text-muted-foreground">
                      {systemSettings.ipRestrictionEnabled
                        ? t("Work-area network only: face or device-biometric clock-in and clock-out must come from a saved IP address or CIDR network.")
                        : t("Any network: employees can clock in and out with face or device biometrics from anywhere. Turn this on to require a saved work-area network.")}
                    </p>
                  </div>
                  <Switch
                    id="ipRestrictionEnabled"
                    checked={systemSettings.ipRestrictionEnabled}
                    onCheckedChange={(checked) => handleSystemSettingsChange('ipRestrictionEnabled', checked)}
                  />
                </div>
              </div>
            </>
          )}

          {!isSaaS() && isCompanyUser && (
            <>
               <div className="grid gap-2 md:col-span-2">
                <div className="flex items-center justify-between">
                  <div className="space-y-0.5">
                    <Label htmlFor="landingPageEnabled">{t("Landing Page")}</Label>
                    <p className="text-sm text-muted-foreground">
                      {t("Enable or disable the public landing page")}
                    </p>
                  </div>
                  <Switch
                    id="landingPageEnabled"
                    checked={systemSettings.landingPageEnabled}
                    onCheckedChange={(checked) => handleSystemSettingsChange('landingPageEnabled', checked)}
                  />
                </div>
              </div>
            </>
          )}
        </div>
      </form>
    </SettingsSection>
  );
}
