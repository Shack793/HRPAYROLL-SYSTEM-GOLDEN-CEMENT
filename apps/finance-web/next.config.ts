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
                // The plant scene beside the registration form: framed by this app only, sandboxed without same-origin
                // access, so its own files must be loadable from the frame's opaque origin.
                source: '/operations/:path*',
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
                source: '/api/:path*',
                headers: [{ key: 'Cache-Control', value: 'no-store' }],
            },
        ];
    },
};

export default config;
