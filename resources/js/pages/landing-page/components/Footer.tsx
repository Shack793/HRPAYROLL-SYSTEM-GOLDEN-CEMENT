import React, { useState } from 'react';
import { Link, usePage, useForm } from '@inertiajs/react';
import { Facebook, Twitter, Linkedin, Instagram, Mail, Phone, MapPin } from 'lucide-react';
import { useTranslation } from 'react-i18next';
import { toast } from '@/components/custom-toast';
import { getImagePath } from '@/utils/helpers';
import type { PageProps as InertiaPageProps } from '@inertiajs/core';

type FooterLink = { name: string; href: string };
type FooterLinks = {
  product?: FooterLink[];
  company?: FooterLink[];
  support?: FooterLink[];
  legal?: FooterLink[];
};

interface FooterPageProps extends InertiaPageProps {
  flash?: {
    success?: string;
    error?: string;
  };
}

interface FooterProps {
  brandColor?: string;
  settings: {
    company_name: string;
    contact_email: string;
    contact_phone: string;
    contact_address: string;
    footerText?: string;
  };
  sectionData?: {
    description?: string;
    newsletter_title?: string;
    newsletter_subtitle?: string;
    links?: FooterLinks;
    social_links?: Array<{
      name: string;
      icon: string;
      href: string;
    }>;
    section_titles?: {
      product: string;
      company: string;
      support: string;
      legal: string;
    };
  };
}

export default function Footer({ settings, sectionData = {}, brandColor = '#3b82f6' }: FooterProps) {
  const { t } = useTranslation();
  const { globalSettings } = usePage<FooterPageProps>().props as any;
  const currentYear = new Date().getFullYear();

  const themeMode = globalSettings?.themeMode || 'light';
  const isDark = themeMode === 'dark';
  const logoLight = globalSettings?.logoLight || 'logo/logo-light.png';
  const logoDark = globalSettings?.logoDark || 'logo/logo-dark.png';
  const footerText = typeof globalSettings?.footerText === 'string'
    && !/\bHRM(?:Go)?\b|HR Management|HR SaaS|HR software/i.test(globalSettings.footerText)
    ? globalSettings.footerText
    : `© ${currentYear} ${settings.company_name}. ${t('All rights reserved.')}.`;

  const { data, setData, post, processing, errors, reset } = useForm({
    email: ''
  });

  const handleNewsletterSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    toast.loading(t('Subscribing to newsletter...'));
    
    post(route('landing-page.subscribe'), {
      onSuccess: (page) => {
        reset();
        toast.dismiss();
        const flash = page.props.flash as FooterPageProps['flash'];
        if (flash?.success) {
          toast.success(t(flash.success));
        } else if (flash?.error) {
          toast.error(t(flash.error));
        }
      },
      onError: (errors) => {
        toast.dismiss();
        if (typeof errors === 'string') {
          toast.error(t(errors));
        } else {
          toast.error(t('Failed to subscribe: {{errors}}', { errors: Object.values(errors).join(', ') }));
        }
      }
    });
  };

  const configuredFooterLinks: FooterLinks = sectionData.links || {
    product: [
      { name: 'Workforce Features', href: '#features' },
      { name: 'Plans', href: '#pricing' }
    ],
    company: [
      { name: 'About Golden Cement', href: '#about' },
      { name: 'Contact', href: '#contact' }
    ]
  };
  const withoutRemovedLinks = (links?: FooterLink[]) =>
    (links || []).filter((link) =>
      !/refund|privacy[\s-]*policy|terms[\s-]*of[\s-]*service|contact[\s-]*us|\bfaq\b/i.test(`${link.name} ${link.href}`)
    );
  const footerLinks: FooterLinks = {
    product: withoutRemovedLinks(configuredFooterLinks.product),
    company: withoutRemovedLinks(configuredFooterLinks.company),
    support: withoutRemovedLinks(configuredFooterLinks.support),
    legal: withoutRemovedLinks(configuredFooterLinks.legal)
  };
  const footerGroups = [
    { key: 'product', title: sectionData.section_titles?.product || t('Product'), links: footerLinks.product || [] },
    { key: 'company', title: sectionData.section_titles?.company || t('Company'), links: footerLinks.company || [] },
    { key: 'support', title: sectionData.section_titles?.support || t('Support'), links: footerLinks.support || [] },
    { key: 'legal', title: sectionData.section_titles?.legal || t('Legal'), links: footerLinks.legal || [] }
  ].filter((group) => group.links.length > 0);

  const iconMap: Record<string, any> = {
    Facebook,
    Twitter,
    Linkedin,
    Instagram
  };

  const socialLinks = sectionData.social_links || [
    {
      name: 'Facebook',
      icon: 'Facebook',
      href: '#'
    },
    {
      name: 'Twitter',
      icon: 'Twitter',
      href: '#'
    },
    {
      name: 'LinkedIn',
      icon: 'LinkedIn',
      href: '#'
    },
  ];

  return (
    <footer className="bg-ink text-white">
      <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8">
        {/* Main Footer Content */}
        <div className="py-12 sm:py-16">
          <div className="grid lg:grid-cols-6 gap-8 sm:gap-12">
            {/* Company Info */}
            <div className="lg:col-span-2">
              <Link href="/" className="flex items-center mb-6 hover:opacity-80 transition-opacity">
                <img 
                  src={getImagePath(logoLight)} 
                  alt={settings.company_name}
                  className="h-8 w-auto"
                  onError={(e) => {
                    e.currentTarget.style.display = 'none';
                    e.currentTarget.nextElementSibling?.classList.remove('hidden');
                  }}
                />
                <span className="hidden text-2xl font-bold text-white">
                  {settings.company_name}
                </span>
              </Link>
              <p className="text-muted-foreground mb-8 leading-relaxed">
                {sectionData.description || t('A connected digital workplace for Golden Cement teams and operations.')}
              </p>

              {/* Contact Info */}
              <div className="space-y-3">
                <div className="flex items-center gap-3">
                  <Mail className="w-4 h-4 text-muted-foreground" />
                  <span className="text-muted-foreground text-sm">{settings.contact_email}</span>
                </div>
                <div className="flex items-center gap-3">
                  <Phone className="w-4 h-4 text-muted-foreground" />
                  <span className="text-muted-foreground text-sm">{settings.contact_phone}</span>
                </div>
                <div className="flex items-center gap-3">
                  <MapPin className="w-4 h-4 text-muted-foreground" />
                  <span className="text-muted-foreground text-sm">{settings.contact_address}</span>
                </div>
              </div>
            </div>

            {footerGroups.map((group) => (
              <div key={group.key}>
                <h3 className="text-white font-semibold mb-4">{group.title}</h3>
                <ul className="space-y-3">
                  {group.links.map((link) => (
                    <li key={link.name}>
                      <a
                        href={link.href}
                        className="text-muted-foreground hover:text-white transition-colors text-sm"
                      >
                        {link.name}
                      </a>
                    </li>
                  ))}
                </ul>
              </div>
            ))}
          </div>
        </div>

        {/* Newsletter Section */}
        {(sectionData.newsletter_title || sectionData.newsletter_subtitle) && (
          <div className="border-t border-gray-800 py-8 sm:py-12">
            <div className="text-center max-w-2xl mx-auto">
              <h3 className="text-xl font-bold text-white mb-4">
                {sectionData.newsletter_title || t('Stay Updated with Our Latest Features')}
              </h3>
              <p className="text-muted-foreground mb-6">
                {sectionData.newsletter_subtitle || t('Receive company and platform updates from Golden Cement')}
              </p>
              <form onSubmit={handleNewsletterSubmit} className="flex flex-col sm:flex-row gap-4 max-w-md mx-auto">
                <div className="flex-1">
                  <input
                    type="email"
                    value={data.email}
                    onChange={(e) => setData('email', e.target.value)}
                    placeholder={t('Enter your email')}
                    className="w-full px-4 py-3 bg-ink border border-gray-700 rounded-lg text-white placeholder-muted-foreground focus:ring-2 focus:ring-gray-600 focus:border-gray-600 disabled:opacity-50 disabled:cursor-not-allowed"
                    required
                    disabled={processing}
                  />
                  {errors.email && (
                    <p className="text-red-400 text-sm mt-1">{errors.email}</p>
                  )}
                </div>
                <button 
                  type="submit"
                  disabled={processing}
                  className="cursor-pointer text-white px-6 py-3 rounded-lg transition-colors font-semibold disabled:opacity-50 disabled:cursor-not-allowed flex items-center justify-center gap-2 min-w-[120px]" 
                  style={{ backgroundColor: brandColor }}
                >
                  {processing && (
                    <div className="w-4 h-4 border-2 border-white border-t-transparent rounded-full animate-spin"></div>
                  )}
                  {processing ? t('Subscribing...') : t('Subscribe')}
                </button>
              </form>
            </div>
          </div>
        )}

        {/* Bottom Footer */}
        <div className="border-t border-gray-800 py-4 sm:py-6">
          <div className="flex flex-col md:flex-row justify-between items-center gap-3 sm:gap-4">
            {/* Copyright */}
            <div className="text-muted-foreground text-sm">
              {footerText}
            </div>

            {/* Social Links */}
            {socialLinks.length > 0 && (
              <div className="flex items-center gap-4">
                <span className="text-muted-foreground text-sm">{t('Follow us:')}</span>
                <div className="flex gap-3">
                  {socialLinks.map((social) => {
                    const IconComponent = iconMap[social.icon] || Facebook;
                    return (
                      <a
                        key={social.name}
                        href={social.href}
                        className="w-8 h-8 bg-ink rounded-lg flex items-center justify-center hover:bg-ink transition-colors"
                        aria-label={social.name}
                      >
                        <IconComponent className="w-4 h-4 text-muted-foreground" />
                      </a>
                    );
                  })}
                </div>
              </div>
            )}
          </div>
        </div>
      </div>
    </footer>
  );
}