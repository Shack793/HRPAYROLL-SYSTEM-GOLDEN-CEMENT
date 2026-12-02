import React from 'react';
import { Eye, Layout, Palette, Type, Phone, Mail, Globe, CheckCircle, AlertCircle } from 'lucide-react';
import { Separator } from '@/components/ui/separator';
import { useBrand } from '@/contexts/BrandContext';
import { THEME_COLORS } from '@/hooks/use-appearance';
import { useTranslation } from 'react-i18next';

interface LivePreviewProps {
  data: any;
  activeSection: string;
}

export default function LivePreview({ data, activeSection }: LivePreviewProps) {
  const { t } = useTranslation();
  const { themeColor, customColor } = useBrand();
  const brandColor = themeColor === 'custom' ? customColor : THEME_COLORS[themeColor as keyof typeof THEME_COLORS];
  const getSectionData = (key: string) => {
    return data.config_sections?.sections?.find((section: any) => section.key === key) || {};
  };

  const getCompletionStatus = () => {
    const requiredFields = [
      { key: 'company_name', value: data.company_name, label: t('Company Name') },
      { key: 'hero_title', value: getSectionData('hero').title, label: t('Hero Title') },
      { key: 'contact_email', value: data.contact_email, label: t('Contact Email') }
    ];
    
    const completed = requiredFields.filter(field => field.value).length;
    return { completed, total: requiredFields.length, fields: requiredFields };
  };

  const status = getCompletionStatus();
  const completionPercentage = Math.round((status.completed / status.total) * 100);

  const renderSectionPreview = () => {
    switch (activeSection) {
      case 'hero':
        const heroData = getSectionData('hero');
        return (
          <div className="space-y-3">
            <div className="text-sm font-medium text-foreground dark:text-foreground">{t("Hero Section")}</div>
            <div className="p-3 bg-surface-2 dark:bg-muted rounded-lg border dark:border-border">
              <div className="text-xs font-semibold text-foreground dark:text-foreground mb-1">
                {heroData.title || 'Your Hero Title'}
              </div>
              <div className="text-xs text-muted-foreground dark:text-foreground mb-2">
                {heroData.subtitle || 'Your hero subtitle will appear here...'}
              </div>
              <div className="flex gap-1">
                <div className="px-2 py-1 text-xs rounded" style={{ backgroundColor: data.config_sections?.theme?.primary_color || '#3b82f6', color: 'white' }}>
                  {heroData.primary_button_text || 'Primary Button'}
                </div>
                <div className="px-2 py-1 text-xs border rounded">
                  {heroData.secondary_button_text || 'Secondary'}
                </div>
              </div>
            </div>
          </div>
        );
      
      case 'features':
        const featuresData = getSectionData('features');
        return (
          <div className="space-y-3">
            <div className="text-sm font-medium text-foreground dark:text-foreground">{t("Features Section")}</div>
            <div className="p-3 bg-surface-2 dark:bg-muted rounded-lg border dark:border-border">
              <div className="text-xs font-semibold text-foreground dark:text-foreground mb-1">
                {featuresData.title || 'Features Title'}
              </div>
              <div className="text-xs text-muted-foreground dark:text-foreground mb-2">
                {featuresData.description || 'Features description...'}
              </div>
              <div className="grid grid-cols-2 gap-1">
                {(featuresData.features_list || []).slice(0, 4).map((feature: any, index: number) => (
                  <div key={index} className="p-1 bg-card dark:bg-muted rounded text-xs dark:text-foreground">
                    {feature.title || `Feature ${index + 1}`}
                  </div>
                ))}
              </div>
            </div>
          </div>
        );
      
      case 'about':
        const aboutData = getSectionData('about');
        return (
          <div className="space-y-3">
            <div className="text-sm font-medium text-foreground dark:text-foreground">{t("About Section")}</div>
            <div className="p-3 bg-surface-2 dark:bg-muted rounded-lg border dark:border-border">
              <div className="text-xs font-semibold text-foreground dark:text-foreground mb-1">
                {aboutData.title || 'About Title'}
              </div>
              <div className="text-xs text-muted-foreground dark:text-foreground">
                {aboutData.description || 'About description...'}
              </div>
            </div>
          </div>
        );
      
      default:
        return (
          <div className="space-y-3">
            <div className="text-sm font-medium text-foreground">{t("Section Preview")}</div>
            <div className="p-3 bg-surface-2 dark:bg-muted rounded-lg border dark:border-border text-center">
              <div className="text-xs text-muted-foreground dark:text-muted-foreground">
                {t("Select a section to see live preview")}
              </div>
            </div>
          </div>
        );
    }
  };

  return (
    <div className="sticky top-20 space-y-6">
      {/* Completion Status */}
      <div className="bg-gradient-to-br rounded-xl p-6 shadow-sm border" style={{ backgroundColor: brandColor + '10', borderColor: brandColor + '30' }}>
        <div className="flex items-center gap-3 mb-4">
          <div className="p-2 rounded-lg" style={{ backgroundColor: brandColor + '20' }}>
            <Eye className="h-5 w-5" style={{ color: brandColor }} />
          </div>
          <h3 className="font-semibold text-foreground dark:text-foreground">{t("Setup Progress")}</h3>
        </div>
        
        <div className="mb-4">
          <div className="flex justify-between items-center mb-2">
            <span className="text-sm text-muted-foreground dark:text-muted-foreground">{t("Completion")}</span>
            <span className="text-sm font-medium text-foreground dark:text-foreground">{completionPercentage}%</span>
          </div>
          <div className="w-full bg-muted rounded-full h-2">
            <div 
              className="h-2 rounded-full transition-all duration-300" 
              style={{ width: `${completionPercentage}%`, backgroundColor: brandColor }}
            ></div>
          </div>
        </div>
        
        <div className="space-y-2">
          {status.fields.map((field, index) => (
            <div key={index} className="flex items-center gap-2 text-xs">
              {field.value ? (
                <CheckCircle className="h-3 w-3 text-green-600" />
              ) : (
                <AlertCircle className="h-3 w-3 text-red-500" />
              )}
              <span className={field.value ? 'text-green-700' : 'text-red-600'}>
                {field.label}
              </span>
            </div>
          ))}
        </div>
      </div>

      {/* Live Section Preview */}
      <div className="bg-card dark:bg-muted border border-border dark:border-border rounded-xl p-6 shadow-sm">
        <div className="flex items-center gap-3 mb-4">
          <div className="p-2 bg-purple-100 rounded-lg">
            <Layout className="h-5 w-5 text-purple-600" />
          </div>
          <h3 className="font-semibold text-foreground dark:text-foreground">{t("Live Preview")}</h3>
        </div>
        
        {renderSectionPreview()}
      </div>

      {/* Theme Colors */}
      <div className="bg-card dark:bg-muted border border-border dark:border-border rounded-xl p-6 shadow-sm">
        <div className="flex items-center gap-3 mb-4">
          <div className="p-2 bg-pink-100 rounded-lg">
            <Palette className="h-5 w-5 text-pink-600" />
          </div>
          <h3 className="font-semibold text-foreground dark:text-foreground">{t("Color Scheme")}</h3>
        </div>
        
        <div className="flex gap-3">
          <div className="flex flex-col items-center gap-1">
            <div 
              className="w-8 h-8 rounded-lg shadow-sm border-2 border-white" 
              style={{ backgroundColor: data.config_sections?.theme?.primary_color || '#3b82f6' }}
            ></div>
            <span className="text-xs text-muted-foreground dark:text-muted-foreground">{t("Primary")}</span>
          </div>
          <div className="flex flex-col items-center gap-1">
            <div 
              className="w-8 h-8 rounded-lg shadow-sm border-2 border-white" 
              style={{ backgroundColor: data.config_sections?.theme?.secondary_color || '#8b5cf6' }}
            ></div>
            <span className="text-xs text-muted-foreground dark:text-muted-foreground">{t("Secondary")}</span>
          </div>
          <div className="flex flex-col items-center gap-1">
            <div 
              className="w-8 h-8 rounded-lg shadow-sm border-2 border-white" 
              style={{ backgroundColor: data.config_sections?.theme?.accent_color || '#10b77f' }}
            ></div>
            <span className="text-xs text-muted-foreground dark:text-muted-foreground">{t("Accent")}</span>
          </div>
        </div>
      </div>

      {/* Contact Info */}
      <div className="bg-card dark:bg-muted border border-border dark:border-border rounded-xl p-6 shadow-sm">
        <div className="flex items-center gap-3 mb-4">
          <div className="p-2 bg-green-100 rounded-lg">
            <Phone className="h-5 w-5 text-green-600" />
          </div>
          <h3 className="font-semibold text-foreground dark:text-foreground">{t("Contact Info")}</h3>
        </div>
        
        <div className="space-y-2">
          <div className="flex items-center gap-2 text-xs">
            <Mail className="h-3 w-3 text-muted-foreground" />
            <span className={data.contact_email ? 'text-foreground dark:text-foreground' : 'text-red-500'}>
              {data.contact_email || 'Email not set'}
            </span>
          </div>
          <div className="flex items-center gap-2 text-xs">
            <Phone className="h-3 w-3 text-muted-foreground" />
            <span className={data.contact_phone ? 'text-foreground dark:text-foreground' : 'text-red-500'}>
              {data.contact_phone || 'Phone not set'}
            </span>
          </div>
          <div className="flex items-center gap-2 text-xs">
            <Globe className="h-3 w-3 text-muted-foreground" />
            <span className={data.contact_address ? 'text-foreground dark:text-foreground' : 'text-red-500'}>
              {data.contact_address || 'Address not set'}
            </span>
          </div>
        </div>
      </div>
    </div>
  );
}