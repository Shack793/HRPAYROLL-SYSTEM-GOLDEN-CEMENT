import type { NextConfig } from 'next';

const config: NextConfig = {
    basePath: '/finance',
    // The container image runs the self-contained server; local `next start` keeps the default.
    output: process.env.NEXT_OUTPUT === 'standalone' ? 'standalone' : undefined,
    // Keep the development badge from covering the mobile portal navigation.
    devIndicators: false,
    transpilePackages: ['@pms/ui', '@pms/api-client'],
    poweredByHeader: false,
    // The bare address of this server (local development) opens the app; behind the proxy "/" is the shared home.
    async redirects() {
        return [{ source: '/', destination: '/finance', basePath: false, permanent: false }];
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
