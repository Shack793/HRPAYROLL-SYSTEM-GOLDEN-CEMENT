import { type NextRequest, NextResponse } from 'next/server';

/**
 * Runs before every page:
 *  - a Content Security Policy with a fresh nonce, so only this app's own scripts run (Next applies the
 *    nonce to its scripts; the theme script in the root layout reads it from x-nonce);
 *  - HSTS and the other browser protections when served over HTTPS;
 *  - x-pms-path, so server components can send someone back to the page they asked for;
 *  - anyone without a session cookie goes to sign-in (the session itself is checked on the server),
 *    except link-preview bots, which are shown the public welcome page (/) so shared links get a preview.
 */
const PUBLIC = ['/verify', '/account/', '/unavailable', '/privacy', '/register',
    ...(process.env.NODE_ENV !== 'production' || process.env.STAFF_TEST_SITE === 'true' ? ['/staff-test'] : [])];
/** Crawlers that read a page's Open Graph tags to draw a link preview; they never sign in. */
const PREVIEW_BOTS = /whatsapp|facebookexternalhit|facebot|meta-externalagent|twitterbot|linkedinbot|slackbot|slack-imgproxy|telegrambot|discordbot|skypeuripreview|microsoftpreview|teamsbot|applebot|pinterest|redditbot|embedly|iframely|vkshare|viber|snapchat|kakaotalk|line-poker|mastodon|bluesky|cardyb|googlebot|bingbot|duckduckbot|yandex/i;
const secure = (process.env.APP_URL ?? '').startsWith('https://');
const appUrl = (process.env.APP_URL ?? 'http://localhost:3000').replace(/\/$/, '');
const dev = process.env.NODE_ENV !== 'production';

export function proxy(request: NextRequest) {
    const { pathname, search } = request.nextUrl;
    // The welcome page is exactly "/": every other address starts with "/", so it is never matched as a prefix.
    const isPublic = pathname === '/' || PUBLIC.some((p) => pathname === p || pathname.startsWith(p.endsWith('/') ? p : `${p}/`));
    const signedIn = !!(request.cookies.get('pms_session') || request.cookies.get('__Host-pms_session'));
    const previewBot = !isPublic && !signedIn && PREVIEW_BOTS.test(request.headers.get('user-agent') ?? '');
    if (!isPublic && !signedIn && !previewBot) {
        const url = new URL('/api/auth/login', appUrl);
        url.searchParams.set('returnTo', pathname + search);
        const response = NextResponse.redirect(url);
        response.headers.set('x-frame-options', 'DENY');
        return response;
    }

    const nonce = btoa(crypto.randomUUID());
    // eMeet calls go straight to the video server: its socket address and the same host over http(s).
    const meet = (process.env.MEET_LIVEKIT_URL ?? (dev ? 'ws://localhost:7880' : '')).trim().replace(/\/$/, '');
    const meetOrigins = /^wss?:\/\/[^\s/]+$/.test(meet) ? ` ${meet} ${meet.replace(/^ws/, 'http')}` : '';
    const csp = [
        "default-src 'self'",
        `script-src 'self' 'nonce-${nonce}' 'strict-dynamic'${dev ? " 'unsafe-eval'" : ''}`,
        "style-src 'self' 'unsafe-inline'",
        "img-src 'self' data: blob:",
        "font-src 'self' data:",
        `connect-src 'self'${dev ? ' ws: wss:' : ''}${meetOrigins}`,
        "media-src 'self' blob: mediastream:",
        "frame-src 'self'",
        "frame-ancestors 'none'",
        "form-action 'self'",
        "base-uri 'none'",
        "object-src 'none'",
        "worker-src 'self' blob:",
        "manifest-src 'self'",
        ...(secure ? ['upgrade-insecure-requests'] : []),
    ].join('; ');

    const requestHeaders = new Headers(request.headers);
    requestHeaders.set('x-nonce', nonce);
    requestHeaders.set('content-security-policy', csp);
    requestHeaders.set('x-pms-path', pathname + search);
    const response = previewBot
        ? NextResponse.rewrite(new URL('/', request.url), { request: { headers: requestHeaders } })
        : NextResponse.next({ request: { headers: requestHeaders } });
    if (previewBot) response.headers.set('vary', 'User-Agent');
    response.headers.set('content-security-policy', csp);
    response.headers.set('x-frame-options', 'DENY');
    if (secure) response.headers.set('strict-transport-security', 'max-age=63072000; includeSubDomains');
    return response;
}

export const config = {
    matcher: [
        {
            source: '/((?!_next/static|_next/image|api/|favicon|icon|.*\\.[a-z0-9]+$).*)',
            missing: [
                { type: 'header', key: 'next-router-prefetch' },
                { type: 'header', key: 'purpose', value: 'prefetch' },
            ],
        },
    ],
};
