import { Monogram } from '@/components/brand';
import { SVGAttributes } from 'react';

/** The Golden Cement eagle on its ivory tile. Replaces the starter-kit glyph. */
export default function AppLogoIcon({ className }: SVGAttributes<SVGElement>) {
    return <Monogram className={className} />;
}
