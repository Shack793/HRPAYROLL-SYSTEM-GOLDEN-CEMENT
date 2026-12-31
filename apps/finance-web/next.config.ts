import type { NextConfig } from 'next';

/**
 * Each module has its own address: / (welcome and sign-in), /finance, /operations, /sales, /portal, /executive; HR is
 * a separate app at /hr. Until December 2026 everything here lived under /finance, with the plant at /finance/plant:
 * those addresses (bookmarks, links in texts and emails already sent) move to the new ones.
 */
const MOVED: [string, string][] = [
    ['/finance/welcome', '/'],
    ['/welcome', '/'],
    ['/finance/plant', '/operations'],
    ['/finance/plant/:path*', '/operations/:path*'],
    ...['sales', 'portal', 'executive', 'profile', 'account', 'register', 'verify', 'privacy', 'unavailable', 'staff-test']
        .flatMap((page): [string, string][] => [[`/finance/${page}`, `/${page}`], [`/finance/${page}/:path*`, `/${page}/:path*`]]),
    // Sign-in in progress, sign-out and file links issued before the move (the brand files are in link previews).
    ['/finance/api/:path*', '/api/:path*'],
    ['/finance/brand/:path*', '/brand/:path*'],
    ['/finance/share/:path*', '/share/:path*'],
];

const config: NextConfig = {
    distDir: process.env.NEXT_DIST_DIR || '.next',
    // The container image runs the self-contained server; local `next start` keeps the default.
    output: process.env.NEXT_OUTPUT === 'standalone' ? 'standalone' : undefined,
    // Keep the development badge from covering the mobile portal navigation.
    devIndicators: false,
    transpilePackages: ['@pms/ui', '@pms/api-client'],
    poweredByHeader: false,
    // Temporary (307/308 keep the method), so the old addresses can be reused later if ever needed.
    async redirects() {
        return MOVED.map(([source, destination]) => ({ source, destination, permanent: false }));
    },
    reactStrictMode: true,
    async headers() {
        return [
            {
                source: '/:path*',
                headers: [
                    { key: 'X-Content-Type-Options', value: 'nosniff' },
                    { key: 'Referrer-Policy', value: 'strict-origin-when-cross-origin' },
                    { key: 'Permissions-Policy', value: 'camera=(), microphone=(), geolocation=(self), payment=(), usb=()' },
                    { key: 'Cross-Origin-Opener-Policy', value: 'same-origin' },
                    { key: 'Cross-Origin-Resource-Policy', value: 'same-origin' },
                    { key: 'X-Permitted-Cross-Domain-Policies', value: 'none' },
                ],
            },
            {
                // An eMeet call needs the camera, the microphone and screen sharing; everywhere else they stay off.
                source: '/emeet/:code',
                headers: [
                    { key: 'Permissions-Policy', value: 'camera=(self), microphone=(self), display-capture=(self), speaker-selection=(self), fullscreen=(self), geolocation=(self), payment=(), usb=()' },
                ],
            },
            {
                // The plant scene beside the registration form: framed by this app only, sandboxed without same-origin
                // access, so its own files must be loadable from the frame's opaque origin.
                source: '/plant-scene/:path*',
                headers: [
                    { key: 'X-Frame-Options', value: 'SAMEORIGIN' },
                    { key: 'Cross-Origin-Resource-Policy', value: 'cross-origin' },
                    {
                        key: 'Content-Security-Policy',
                        value: "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; frame-ancestors 'self'; base-uri 'none'; object-src 'none'; form-action 'none'",
                    },
                    // Every address in the scene carries ?v=<date> (plant-scene.tsx, index.html, scene.js), changed whenever
                    // a file changes, so browsers keep the files for a week instead of asking again on every visit.
                    { key: 'Cache-Control', value: 'public, max-age=604800, stale-while-revalidate=2592000' },
                ],
            },
            {
                // The logo and the link-preview image: kept a day, then refreshed in the background.
                source: '/:dir(brand|share)/:path*',
                headers: [{ key: 'Cache-Control', value: 'public, max-age=86400, stale-while-revalidate=2592000' }],
            },
            {
                // Answers from the API are never stored. Map tiles are the exception: their route sets its own caching
                // (a week in the browser), and a header set here would win over it.
                source: '/api/:path((?!map/tiles/).*)',
                headers: [{ key: 'Cache-Control', value: 'no-store' }],
            },
        ];
    },
};

export default config;
