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
                source: '/api/:path*',
                headers: [{ key: 'Cache-Control', value: 'no-store' }],
            },
        ];
    },
};

export default config;
