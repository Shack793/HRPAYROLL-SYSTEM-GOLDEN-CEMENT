import { GeistMono } from "geist/font/mono";
import { GeistSans } from "geist/font/sans";
import type { Metadata, Viewport } from "next";
import { cookies } from "next/headers";
import { Providers } from "@/components/providers";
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
  themeColor: [{ media: "(prefers-color-scheme: light)", color: "#fbf8f1" }, { media: "(prefers-color-scheme: dark)", color: "#12100c" }],
};

export default async function RootLayout({ children }: { children: React.ReactNode }) {
  const theme = (await cookies()).get("pms-theme")?.value;
  const themeClass = theme === "dark" || theme === "light" ? theme : "";
  return (
    <html lang="en-GH" className={`${GeistSans.variable} ${GeistMono.variable} ${themeClass}`} suppressHydrationWarning>
      <body>
        <Providers>{children}</Providers>
      </body>
    </html>
  );
}
