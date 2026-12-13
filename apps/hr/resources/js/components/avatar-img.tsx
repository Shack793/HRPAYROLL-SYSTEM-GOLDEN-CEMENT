import { useEffect, useState, type ImgHTMLAttributes } from 'react';

import { cn } from '@/lib/utils';

function initialsOf(name?: string): string {
    const words = (name || '').trim().split(/\s+/).filter(Boolean);

    if (words.length === 0) return '';
    if (words.length === 1) return words[0].charAt(0).toUpperCase();

    return `${words[0].charAt(0)}${words[words.length - 1].charAt(0)}`.toUpperCase();
}

type AvatarImgProps = Omit<ImgHTMLAttributes<HTMLImageElement>, 'alt'> & {
    alt?: string;
};

/**
 * A person's picture that never shows the alt text: when there is no image or the file
 * cannot be loaded, the person's initials are drawn instead (taking the same box as the image).
 */
export default function AvatarImg({ src, alt, className, style, ...props }: AvatarImgProps) {
    const [failed, setFailed] = useState(false);

    useEffect(() => {
        setFailed(false);
    }, [src]);

    if (!src || failed) {
        return (
            <span
                role="img"
                aria-label={alt}
                style={style}
                className={cn(
                    'flex shrink-0 select-none items-center justify-center overflow-hidden bg-primary text-xs font-semibold text-primary-foreground',
                    className,
                )}
            >
                {initialsOf(alt)}
            </span>
        );
    }

    return <img {...props} src={src} alt={alt ?? ''} className={className} style={style} onError={() => setFailed(true)} />;
}
