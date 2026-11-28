import React, { useEffect, useState } from 'react';
import { ChevronLeft, ChevronRight, Factory } from 'lucide-react';
import { useTranslation } from 'react-i18next';
import { useScrollAnimation } from '../../../hooks/useScrollAnimation';

interface ScreenshotsSectionProps {
  brandColor?: string;
  sectionData?: {
    title?: string;
    subtitle?: string;
  };
}

const factorySlides = [
  {
    image: 'https://images.unsplash.com/photo-1516937941344-00b4e0337589?auto=format&fit=crop&w=2000&q=85',
    alt: 'Industrial cement production facility',
    title: 'Built for the factory floor',
    description: 'A clear view of the people and operations that keep production moving.'
  },
  {
    image: 'https://images.unsplash.com/photo-1581092918056-0c4c3acd3789?auto=format&fit=crop&w=2000&q=85',
    alt: 'Engineer working inside a modern industrial facility',
    title: 'Every shift, connected',
    description: 'Keep teams, shifts, attendance, and workforce information in sync.'
  },
  {
    image: 'https://images.unsplash.com/photo-1504307651254-35680f356dfd?auto=format&fit=crop&w=2000&q=85',
    alt: 'Industrial construction and manufacturing site',
    title: 'One Golden Cement workplace',
    description: 'A secure, multi-tenant-ready platform shaped around Golden Cement.'
  }
];

export default function ScreenshotsSection({ brandColor = '#3b82f6', sectionData }: ScreenshotsSectionProps) {
  const { t } = useTranslation();
  const { ref, isVisible } = useScrollAnimation();
  const [activeSlide, setActiveSlide] = useState(0);

  useEffect(() => {
    if (window.matchMedia('(prefers-reduced-motion: reduce)').matches) {
      return;
    }

    const timer = window.setInterval(() => {
      setActiveSlide((current) => (current + 1) % factorySlides.length);
    }, 6500);

    return () => window.clearInterval(timer);
  }, []);

  const showSlide = (direction: number) => {
    setActiveSlide((current) => (current + direction + factorySlides.length) % factorySlides.length);
  };
  const slide = factorySlides[activeSlide];

  return (
    <section id="factory" className="overflow-hidden bg-slate-950 py-16 text-white sm:py-20" ref={ref}>
      <div className={`mx-auto max-w-7xl px-4 transition-all duration-700 sm:px-6 lg:px-8 ${isVisible ? 'translate-y-0 opacity-100' : 'translate-y-8 opacity-0'}`}>
        <div className="mb-8 max-w-3xl">
          <p className="mb-3 text-sm font-bold uppercase tracking-[0.3em]" style={{ color: brandColor }}>
            {t('Golden Cement')}
          </p>
          <h2 className="mb-4 text-3xl font-black leading-tight sm:text-4xl">
            {sectionData?.title && !sectionData.title.toLowerCase().includes('hrm') ? sectionData.title : t('A closer look at our industrial world')}
          </h2>
          <p className="text-base leading-relaxed text-slate-300 sm:text-lg">
            {sectionData?.subtitle && !sectionData.subtitle.toLowerCase().includes('hrm')
              ? sectionData.subtitle
              : t('Factory imagery and a connected digital workplace for the teams behind Golden Cement.')}
          </p>
        </div>

        <div className="relative isolate min-h-[420px] overflow-hidden rounded-[2rem] border border-white/10 bg-slate-800 shadow-2xl sm:min-h-[560px]">
          <img
            key={slide.image}
            src={slide.image}
            alt={slide.alt}
            className="absolute inset-0 h-full w-full animate-[factory-image-in_700ms_ease-out] object-cover"
            onError={(event) => {
              event.currentTarget.style.display = 'none';
            }}
          />
          <div className="absolute inset-0 bg-gradient-to-r from-slate-950/90 via-slate-950/50 to-slate-950/10" />
          <div className="absolute inset-0 bg-gradient-to-t from-slate-950/80 via-transparent to-transparent" />
          <svg
            aria-hidden="true"
            viewBox="0 0 360 260"
            className="absolute right-5 top-16 w-40 opacity-75 [perspective:900px] sm:right-14 sm:top-16 sm:w-72"
          >
            <defs>
              <linearGradient id="factory-front" x1="0" x2="1" y1="0" y2="1">
                <stop offset="0" stopColor="#fbbf24" />
                <stop offset="1" stopColor="#b45309" />
              </linearGradient>
              <linearGradient id="factory-side" x1="0" x2="1">
                <stop offset="0" stopColor="#92400e" />
                <stop offset="1" stopColor="#78350f" />
              </linearGradient>
              <linearGradient id="factory-silo" x1="0" x2="1">
                <stop offset="0" stopColor="#e2e8f0" />
                <stop offset="0.5" stopColor="#94a3b8" />
                <stop offset="1" stopColor="#475569" />
              </linearGradient>
            </defs>
            <g className="animate-[factory-float_6s_ease-in-out_infinite]" style={{ transformOrigin: '180px 220px' }}>
              <polygon points="45,210 194,230 325,170 178,151" fill="#334155" opacity="0.8" />
              <polygon points="83,178 187,194 187,111 83,97" fill="url(#factory-front)" />
              <polygon points="187,194 268,158 268,76 187,111" fill="url(#factory-side)" />
              <polygon points="83,97 164,61 268,76 187,111" fill="#fcd34d" />
              <polygon points="99,116 99,171 119,174 119,119" fill="#422006" opacity="0.7" />
              <polygon points="139,122 139,178 159,181 159,125" fill="#422006" opacity="0.7" />
              <polygon points="203,116 203,174 218,167 218,109" fill="#fef3c7" opacity="0.75" />
              <polygon points="237,101 237,159 251,153 251,95" fill="#fef3c7" opacity="0.55" />
              <ellipse cx="293" cy="99" rx="20" ry="9" fill="#cbd5e1" />
              <path d="M273 99v69c0 5 9 10 20 10s20-5 20-10V99" fill="url(#factory-silo)" />
              <ellipse cx="293" cy="168" rx="20" ry="9" fill="#64748b" />
              <path d="M281 98V57l12-6 12 6v42" fill="#64748b" />
              <path d="M284 57v-9l9-5 9 5v9" fill="#e2e8f0" />
              <circle className="animate-[factory-smoke_3s_ease-out_infinite]" cx="293" cy="35" r="8" fill="#e2e8f0" opacity="0.65" />
              <circle className="animate-[factory-smoke_3s_1s_ease-out_infinite]" cx="301" cy="28" r="6" fill="#cbd5e1" opacity="0.45" />
            </g>
          </svg>
          <div className="absolute inset-0 flex items-end p-6 sm:p-12 lg:p-16">
            <div className="max-w-2xl [perspective:900px]">
              <div className="mb-5 inline-flex items-center gap-2 rounded-full border border-white/20 bg-white/10 px-4 py-2 text-sm font-semibold backdrop-blur-md">
                <Factory className="h-4 w-4" style={{ color: brandColor }} />
                {t('People. Production. Progress.')}
              </div>
              <h3 className="mb-4 text-4xl font-black leading-tight [text-shadow:0_3px_0_rgba(120,53,15,0.8),0_10px_24px_rgba(0,0,0,0.55)] sm:text-6xl">
                {t(slide.title)}
              </h3>
              <p className="max-w-xl text-base leading-relaxed text-white/85 sm:text-lg">{t(slide.description)}</p>
            </div>
          </div>
          <div className="absolute right-5 top-5 flex gap-2 sm:right-8 sm:top-8">
            <button type="button" onClick={() => showSlide(-1)} aria-label={t('Previous factory image')} className="rounded-full border border-white/30 bg-black/30 p-3 text-white backdrop-blur transition hover:bg-black/60">
              <ChevronLeft className="h-5 w-5" />
            </button>
            <button type="button" onClick={() => showSlide(1)} aria-label={t('Next factory image')} className="rounded-full border border-white/30 bg-black/30 p-3 text-white backdrop-blur transition hover:bg-black/60">
              <ChevronRight className="h-5 w-5" />
            </button>
          </div>
          <div className="absolute bottom-6 right-6 flex gap-2 sm:bottom-9 sm:right-10" role="tablist" aria-label={t('Factory image slides')}>
            {factorySlides.map((item, index) => (
              <button
                key={item.image}
                type="button"
                role="tab"
                aria-label={t('Show slide {{number}}', { number: index + 1 })}
                aria-selected={activeSlide === index}
                onClick={() => setActiveSlide(index)}
                className={`h-2.5 rounded-full transition-all ${activeSlide === index ? 'w-9 bg-white' : 'w-2.5 bg-white/50 hover:bg-white/80'}`}
              />
            ))}
          </div>
        </div>
      </div>
    </section>
  );
}