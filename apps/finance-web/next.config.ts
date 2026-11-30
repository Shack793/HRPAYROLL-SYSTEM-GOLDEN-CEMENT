import type { NextConfig } from 'next';

const developmentFrameAncestors =
    process.env.NODE_ENV === 'development'
        ? "'self' http://localhost:8000 http://127.0.0.1:8000 http://localhost:8010 http://127.0.0.1:8010"
        : "'self'";

const config: NextConfig = {
    basePath: '/finance',
    // The container image runs the self-contained server; local `next start` keeps the default.
    output: process.env.NEXT_OUTPUT === 'standalone' ? 'standalone' : undefined,
    // Keep the development badge from covering the mobile portal navigation.
    devIndicators: false,
    transpilePackages: ['@pms/ui', '@pms/api-client'],
    poweredByHeader: false,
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
                // The operations scene is framed by this app's own pages (sandboxed, without same-origin access).
                source: '/operations/:path*',
                headers: [
                    ...(process.env.NODE_ENV === 'development' ? [] : [{ key: 'X-Frame-Options', value: 'SAMEORIGIN' }]),
                    // The sandboxed frame has no origin of its own, so its images and scripts must be loadable cross-origin.
                    { key: 'Cross-Origin-Resource-Policy', value: 'cross-origin' },
                    {
                        key: 'Content-Security-Policy',
                        value: `default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; frame-ancestors ${developmentFrameAncestors}; base-uri 'none'; object-src 'none'`,
                    },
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
