import { GeistMono } from "geist/font/mono";
import { GeistSans } from "geist/font/sans";
import type { Metadata, Viewport } from "next";
import { headers } from "next/headers";
import { Providers, themeScript } from "@/components/providers";
import { SITE } from "@/lib/site";
import "./globals.css";

const shareTitle = SITE.label ? `${SITE.title} · ${SITE.label}` : SITE.title;
const shareText = SITE.label ? `${SITE.label}. ${SITE.shareDescription}` : SITE.shareDescription;
const image = { ...SITE.image, type: "image/jpeg" };

/** Read at server start (not at build), so each deployment's own address goes into the share links. */
export const metadata: Metadata = {
  metadataBase: new URL(process.env.APP_URL ?? "http://localhost:3000"),
  applicationName: `Golden Cement · ${SITE.product}`,
  title: { default: SITE.title, template: "%s · Golden Cement Ghana Ltd." },
  description: SITE.label ? `${SITE.label}. ${SITE.description}` : SITE.description,
  robots: { index: false, follow: false },
  formatDetection: { telephone: false },
  openGraph: {
    type: "website",
    url: "/",
    siteName: SITE.name,
    locale: "en_GH",
    title: shareTitle,
    description: shareText,
    images: [image],
  },
  twitter: { card: "summary_large_image", title: shareTitle, description: shareText, images: [image] },
};

export const viewport: Viewport = {
  themeColor: [{ media: "(prefers-color-scheme: light)", color: "#f2f4f6" }, { media: "(prefers-color-scheme: dark)", color: "#090d13" }],
};

export default async function RootLayout({ children }: { children: React.ReactNode }) {
  // The Content Security Policy only lets scripts with this request's nonce run (see proxy.ts).
  const nonce = (await headers()).get("x-nonce") ?? undefined;
  return (
    <html lang="en-GH" className={`${GeistSans.variable} ${GeistMono.variable}`} suppressHydrationWarning>
      <head>
        <script nonce={nonce} dangerouslySetInnerHTML={{ __html: themeScript }} />
      </head>
      <body>
        <Providers>{children}</Providers>
      </body>
    </html>
  );
}
