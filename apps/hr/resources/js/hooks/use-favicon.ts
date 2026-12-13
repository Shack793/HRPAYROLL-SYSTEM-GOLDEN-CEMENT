import { useEffect } from 'react';

/** The Golden Cement eagle is the favicon on every page. */
export function useFavicon() {
  useEffect(() => {
    const asset = (window as unknown as { asset?: (path: string) => string }).asset;
    const href = asset ? asset('brand/golden-cement-eagle.webp') : '/brand/golden-cement-eagle.webp';

    let link = document.querySelector("link[rel*='icon']") as HTMLLinkElement | null;
    if (!link) {
      link = document.createElement('link');
      link.rel = 'icon';
      document.head.appendChild(link);
    }

    link.type = 'image/webp';
    link.href = href;
  }, []);
}
