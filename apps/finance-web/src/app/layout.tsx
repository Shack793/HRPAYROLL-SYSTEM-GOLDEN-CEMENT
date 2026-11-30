import { GeistMono } from "geist/font/mono";
import { GeistSans } from "geist/font/sans";
import type { Metadata, Viewport } from "next";
import { cookies } from "next/headers";
import { Providers } from "@/components/providers";
import "./globals.css";

export const metadata: Metadata = {
  title: { default: "Finance · Golden Cement", template: "%s · Golden Cement" },
  description: "Finance & Billing for the cement plant: billing, receivables, credit control, ledger, payables and reporting.",
  robots: { index: false },
};

export const viewport: Viewport = {
  themeColor: [{ media: "(prefers-color-scheme: light)", color: "#f2f4f6" }, { media: "(prefers-color-scheme: dark)", color: "#090d13" }],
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
