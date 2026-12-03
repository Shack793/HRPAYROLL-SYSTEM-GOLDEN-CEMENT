import React from 'react';
import { QrCode, Smartphone, Share2, BarChart3, Globe, Shield, Star, Zap, Users, Lock, Wifi, Heart, Coins, Clock, UserPlus, Award, BarChart2 } from 'lucide-react';
import { useTranslation } from 'react-i18next';
import { useScrollAnimation } from '../../../hooks/useScrollAnimation';

interface Feature {
  title: string;
  description: string;
  icon: string;
}

interface FeaturesSectionProps {
  brandColor?: string;
  settings: any;
  sectionData: {
    title?: string;
    description?: string;
    features_list?: Feature[];
    background_color?: string;
    columns?: number;
    layout?: string;
    show_icons?: boolean;
    image?: string;
  };
}

// Icon mapping for dynamic icons
const iconMap: Record<string, React.ComponentType<any>> = {
  'qr-code': QrCode,
  'smartphone': Smartphone,
  'share': Share2,
  'bar-chart': BarChart3,
  'globe': Globe,
  'shield': Shield,
  'star': Star,
  'zap': Zap,
  'users': Users,
  'lock': Lock,
  'wifi': Wifi,
  'heart': Heart,
  'dollar-sign': Coins,
  coins: Coins,
  'clock' : Clock,
  'user-plus' : UserPlus,
  'award' : Award,
  'bar-chart-2' : BarChart2,
};

export default function FeaturesSection({ settings, sectionData, brandColor = '#3b82f6' }: FeaturesSectionProps) {
  const { t } = useTranslation();
  const { ref, isVisible } = useScrollAnimation();

  const getImageUrl = (path?: string) => {
    if (!path) return null;
    if (path.startsWith('http')) return path;
    return `${window.appSettings.imageUrl}${path}`;
  };

  const sectionImage = getImageUrl(sectionData.image);
  const backgroundColor = sectionData.background_color || '#f9fafb';
  const columns = sectionData.columns || 3;
  const layout = sectionData.layout || 'grid';
  const showIcons = sectionData.show_icons !== false;
  // Default features if none provided
  const defaultFeatures = [
    {
      icon: 'users',
      title: t('Employee Management'),
      description: t('Keep employee profiles, departments, branches, and role information organized.')
    },
    {
      icon: 'coins',
      title: t('Payroll Automation'),
      description: t('Manage payroll records, allowances, deductions, and employee payslips.')
    },
    {
      icon: 'users',
      title: t('Connected Factory Teams'),
      description: t('Connect factory, office, and field teams through consistent workforce workflows.')
    },
    {
      icon: 'clock',
      title: t('Leave & Attendance'),
      description: t('Track shifts, attendance, leave, and workforce availability.')
    },
    {
      icon: 'user-plus',
      title: t('Recruitment & Onboarding'),
      description: t('Support hiring and onboarding workflows for authorized team members.')
    },

    {
      icon: 'award',
      title: t('Employee Development'),
      description: t('Organize training, goals, and development information for employees.')
    },

    {
      icon: 'bar-chart-2',
      title: t('Workforce Insights'),
      description: t('Review workforce and attendance information to support operational planning.')
    },
  ];

  const features = sectionData.features_list && sectionData.features_list.length > 0
    ? sectionData.features_list
    : defaultFeatures;

  return (
    <section id="features" className="py-12 sm:py-16 lg:py-20" style={{ backgroundColor }} ref={ref}>
      <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8">
        <div className={`text-center mb-8 sm:mb-12 lg:mb-16 transition-all duration-700 ${isVisible ? 'opacity-100 translate-y-0' : 'opacity-0 translate-y-8'}`}>
          <h2 className="text-3xl md:text-4xl font-bold text-foreground mb-4">
            {sectionData.title || t('One connected workplace for Golden Cement')}
          </h2>
          <p className="text-lg text-muted-foreground max-w-3xl mx-auto leading-relaxed font-medium">
            {sectionData.description || t('Connect workforce records, payroll, shifts, and attendance for Golden Cement teams across plant, office, and field operations.')}
          </p>
        </div>

        {sectionImage && (
          <div className="mb-8 sm:mb-12 text-center">
            <img src={sectionImage} alt="Features" className="max-w-full h-auto rounded-xl shadow-lg mx-auto" />
          </div>
        )}

        {/* grid layout */}
        {layout === 'grid' && (
          <div className={`grid grid-cols-1 ${columns >= 2 ? 'sm:grid-cols-2' : ''} ${columns >= 3 ? 'lg:grid-cols-3' : ''} ${columns >= 4 ? 'xl:grid-cols-4' : ''} gap-6 sm:gap-8 transition-all duration-700 delay-200 ${isVisible ? 'opacity-100 translate-y-0' : 'opacity-0 translate-y-8'}`}>
            {features.map((feature, index) => {
              const IconComponent = iconMap[feature.icon] || QrCode;
              return (
                <div key={index} className="bg-card p-8 rounded-xl border border-border hover:border-border hover:shadow-lg transition-all duration-200">
                  {showIcons && (
                    <div className="w-12 h-12 rounded-lg flex items-center justify-center mb-6" style={{ backgroundColor: `${brandColor}15` }}>
                      <IconComponent className="w-6 h-6" style={{ color: brandColor }} />
                    </div>
                  )}
                  <h3 className="text-xl font-bold text-foreground mb-4">{feature.title}</h3>
                  <p className="text-muted-foreground leading-relaxed">{feature.description}</p>
                </div>
              );
            })}
          </div>
        )}

        {/* list layout */}
        {layout === 'list' && (
          <div className={`space-y-4 transition-all duration-700 delay-200 ${isVisible ? 'opacity-100 translate-y-0' : 'opacity-0 translate-y-8'}`}>
            {features.map((feature, index) => {
              const IconComponent = iconMap[feature.icon] || QrCode;
              return (
                <div key={index} className="bg-card p-6 rounded-xl border border-border hover:border-border hover:shadow-md transition-all duration-200 flex items-start gap-5">
                  {showIcons && (
                    <div className="w-12 h-12 rounded-lg flex-shrink-0 flex items-center justify-center" style={{ backgroundColor: `${brandColor}15` }}>
                      <IconComponent className="w-6 h-6" style={{ color: brandColor }} />
                    </div>
                  )}
                  <div>
                    <h3 className="text-lg font-bold text-foreground mb-1">{feature.title}</h3>
                    <p className="text-muted-foreground leading-relaxed">{feature.description}</p>
                  </div>
                </div>
              );
            })}
          </div>
        )}

        {/* card layout */}
        {layout === 'cards' && (
          <div className={`grid grid-cols-1 ${columns >= 2 ? 'sm:grid-cols-2' : ''} ${columns >= 3 ? 'lg:grid-cols-3' : ''} ${columns >= 4 ? 'xl:grid-cols-4' : ''} gap-6 sm:gap-8 transition-all duration-700 delay-200 ${isVisible ? 'opacity-100 translate-y-0' : 'opacity-0 translate-y-8'}`}>
            {features.map((feature, index) => {
              const IconComponent = iconMap[feature.icon] || QrCode;
              return (
                <div key={index} className="bg-card rounded-xl shadow-md hover:shadow-xl transition-all duration-200 overflow-hidden">
                  <div className="h-2 w-full" style={{ backgroundColor: brandColor }} />
                  <div className="p-6">
                    {showIcons && (
                      <div className="w-14 h-14 rounded-full flex items-center justify-center mb-4" style={{ backgroundColor: `${brandColor}15` }}>
                        <IconComponent className="w-7 h-7" style={{ color: brandColor }} />
                      </div>
                    )}
                    <h3 className="text-lg font-bold text-foreground mb-2">{feature.title}</h3>
                    <p className="text-muted-foreground text-sm leading-relaxed">{feature.description}</p>
                  </div>
                </div>
              );
            })}
          </div>
        )}

        {/* alternating layout */}
        {layout === 'alternating' && (
          <div className={`space-y-6 transition-all duration-700 delay-200 ${isVisible ? 'opacity-100 translate-y-0' : 'opacity-0 translate-y-8'}`}>
            {features.map((feature, index) => {
              const IconComponent = iconMap[feature.icon] || QrCode;
              const isEven = index % 2 === 0;
              return (
                <div
                  key={index}
                  className={`flex flex-col lg:flex-row items-center gap-6 bg-white/15 backdrop-blur-sm border border-white/25 rounded-2xl p-6 hover:bg-white/25 transition-all duration-200 ${!isEven ? 'lg:flex-row-reverse' : ''}`}
                >
                  {showIcons && (
                    <div
                      className="flex-shrink-0 w-16 h-16 rounded-xl flex items-center justify-center shadow-md"
                      style={{ backgroundColor: brandColor }}
                    >
                      <IconComponent className="w-8 h-8 text-white" />
                    </div>
                  )}
                  <div className={`flex-1 ${!isEven ? 'lg:text-right' : ''}`}>
                    <h3 className="text-xl font-bold text-white mb-2">{feature.title}</h3>
                    <p className="text-white/80 leading-relaxed">{feature.description}</p>
                  </div>
                </div>
              );
            })}
          </div>
        )}
      </div>
    </section>
  );
}