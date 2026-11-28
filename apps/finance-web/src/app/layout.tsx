import { GeistMono } from "geist/font/mono";
import { GeistSans } from "geist/font/sans";
import type { Metadata, Viewport } from "next";
import { headers } from "next/headers";
import { Providers, themeScript } from "@/components/providers";
import "./globals.css";

export const metadata: Metadata = {
  title: { default: "Finance · Golden Cement Ghana Ltd.", template: "%s · Golden Cement Ghana Ltd." },
  description: "Finance & Billing for the cement plant: billing, receivables, credit control, ledger, payables and reporting.",
  robots: { index: false },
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
