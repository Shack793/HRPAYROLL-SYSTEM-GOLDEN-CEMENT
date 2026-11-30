/**
 * Applies the chosen accent colour to the document.
 *
 * The default "gold" accent is the Golden Cement palette and comes from the CSS tokens (brighter in dark mode),
 * so nothing is written inline. Any other preset or a custom colour overrides the tokens as before.
 */
export const GOLD_LIGHT = '#8f611a';
export const GOLD_DARK = '#e2b553';

export function applyThemeColor(themeColor: string, color: string, isDark: boolean) {
    const root = document.documentElement;

    if (themeColor === 'gold') {
        root.style.setProperty('--theme-color', isDark ? GOLD_DARK : GOLD_LIGHT);
        root.style.removeProperty('--primary');
        root.style.removeProperty('--chart-1');
        return;
    }

    root.style.setProperty('--theme-color', color);
    root.style.setProperty('--primary', color);
    root.style.setProperty('--chart-1', color);
}
