import React from 'react';
import { Linkedin, Twitter, Mail } from 'lucide-react';
import { useTranslation } from 'react-i18next';

interface TeamSectionProps {
  brandColor?: string;
  settings?: any;
  sectionData?: {
    title?: string;
    subtitle?: string;
    members?: Array<{
      name: string;
      role: string;
      bio: string;
      image?: string;
      linkedin?: string;
      twitter?: string;
      email?: string;
    }>;
    cta_title?: string;
    cta_description?: string;
    cta_button_text?: string;
  };
}

export default function TeamSection({ settings, sectionData, brandColor = '#3b82f6' }: TeamSectionProps) {
  const { t } = useTranslation();
  const defaultMembers = [
    {
      name: t('Plant Operations'),
      role: t('Factory Teams'),
      bio: t('Coordinating the people and shifts that support Golden Cement production.'),
      image: '',
      linkedin: '',
      twitter: '',
      email: ''
    },
    {
      name: t('People & Culture'),
      role: t('Workforce Services'),
      bio: t('Supporting employee services, recruitment, and workplace engagement.'),
      image: '',
      linkedin: '',
      twitter: '',
      email: ''
    },
    {
      name: t('Payroll & Finance'),
      role: t('Business Operations'),
      bio: t('Helping teams keep payroll information and business processes organized.'),
      image: '',
      linkedin: '',
      twitter: '',
      email: ''
    },
    {
      name: t('Digital Workplace'),
      role: t('Technology'),
      bio: t('Maintaining secure and reliable digital services for Golden Cement teams.'),
      image: '',
      linkedin: '',
      twitter: '',
      email: ''
    },


  ];

  const teamMembers = sectionData?.members && sectionData.members.length > 0
    ? sectionData.members
    : defaultMembers;

  return (
    <section className="py-12 sm:py-16 lg:py-20 bg-card">
      <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8">
        <div className="text-center mb-8 sm:mb-12 lg:mb-16">
          <h2 className="text-3xl md:text-4xl font-bold text-foreground mb-4">
            {sectionData?.title || t('Meet Our Team')}
          </h2>
          <p className="text-lg text-muted-foreground max-w-3xl mx-auto leading-relaxed font-medium">
            {sectionData?.subtitle || t('We\'re a dedicated team of HR and technology experts.')}
          </p>
        </div>

        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-6 sm:gap-8">
          {teamMembers.map((member, index) => (
            <div key={index} className="bg-surface-2 rounded-xl p-6 border border-border hover:border-border transition-colors">
              {/* Profile Image */}
              <div className="w-20 h-20 rounded-full mx-auto mb-4 flex items-center justify-center" style={{ backgroundColor: brandColor }}>
                <span className="text-white text-lg font-bold">
                  {member.name.split(' ').map(n => n[0]).join('')}
                </span>
              </div>

              {/* Member Info */}
              <div className="text-center">
                <h3 className="text-lg font-semibold text-foreground mb-1">
                  {member.name}
                </h3>
                <p className="text-foreground font-medium mb-3">
                  {member.role}
                </p>
                <p className="text-muted-foreground text-sm leading-relaxed mb-4">
                  {member.bio}
                </p>

                {/* Social Links */}
                <div className="flex justify-center gap-2">
                  {member.linkedin && (
                    <a
                      href={member.linkedin}
                      className="w-8 h-8 bg-card rounded-full flex items-center justify-center border border-border hover:border-border transition-colors"
                    >
                      <Linkedin className="w-4 h-4 text-muted-foreground" />
                    </a>
                  )}
                  {member.twitter && (
                    <a
                      href={member.twitter}
                      className="w-8 h-8 bg-card rounded-full flex items-center justify-center border border-border hover:border-border transition-colors"
                    >
                      <Twitter className="w-4 h-4 text-muted-foreground" />
                    </a>
                  )}
                  {member.email && (
                    <a
                      href={`mailto:${member.email}`}
                      className="w-8 h-8 bg-card rounded-full flex items-center justify-center border border-border hover:border-border transition-colors"
                    >
                      <Mail className="w-4 h-4 text-muted-foreground" />
                    </a>
                  )}
                </div>
              </div>
            </div>
          ))}
        </div>

        {/* Join Team CTA */}
        {(sectionData?.cta_title || sectionData?.cta_description || sectionData?.cta_button_text) && (
          <div className="text-center mt-8 sm:mt-12 lg:mt-16">
            <div className="bg-surface-2 rounded-xl p-8 border border-border max-w-2xl mx-auto">
              <h3 className="text-2xl font-bold text-foreground mb-4">
                {sectionData?.cta_title || t('Want to Join Our Team?')}
              </h3>
              <p className="text-muted-foreground mb-6">
                {sectionData?.cta_description || t('Explore opportunities to join Golden Cement’s operations and support teams.')}
              </p>
              <a
                href="#contact"
                className="inline-flex items-center px-8 py-3 rounded-lg transition-all font-semibold border"
                style={{ backgroundColor: brandColor, color: 'white', borderColor: brandColor }}
                onMouseEnter={(e) => {
                  e.currentTarget.style.backgroundColor = 'white';
                  e.currentTarget.style.color = brandColor;
                }}
                onMouseLeave={(e) => {
                  e.currentTarget.style.backgroundColor = brandColor;
                  e.currentTarget.style.color = 'white';
                }}
              >
                {sectionData?.cta_button_text || t('View Open Positions')}
              </a>
            </div>
          </div>
        )}
      </div>
    </section>
  );
}