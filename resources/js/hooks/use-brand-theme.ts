import { useEffect } from 'react';
import { useBrand } from '@/contexts/BrandContext';
import { applyThemeColor } from '@/lib/theme-color';
import { THEME_COLORS } from '@/hooks/use-appearance';

export function useBrandTheme() {
  const { themeColor, customColor, themeMode } = useBrand();

  useEffect(() => {
    // Apply theme color
    const color = themeColor === 'custom' ? customColor : THEME_COLORS[themeColor as keyof typeof THEME_COLORS];
    if (color) {
      const isDark = document.documentElement.classList.contains('dark');
      applyThemeColor(themeColor, color, isDark);
    }
  }, [themeColor, customColor, themeMode]);

  useEffect(() => {
    // Apply theme mode
    const prefersDark = window.matchMedia('(prefers-color-scheme: dark)').matches;
    const isDark = themeMode === 'dark' || (themeMode === 'system' && prefersDark);
    document.documentElement.classList.toggle('dark', isDark);
  }, [themeMode]);
}