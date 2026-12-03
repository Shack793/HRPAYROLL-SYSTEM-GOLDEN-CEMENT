"use client";

import { themeScript } from "@/components/providers";

/**
 * Sets light or dark mode before the first paint. The script is sent only in the server's HTML, where the
 * browser runs it while parsing <head>, so the page never flashes the wrong theme. The browser's own render
 * leaves it out: React never runs a script it renders itself (and reports one in development), and React 19
 * skips the server's extra <head> tag when it hydrates.
 */
export function ThemeScript({ nonce }: { nonce?: string }) {
  if (typeof window !== "undefined") return null;
  return <script nonce={nonce} dangerouslySetInnerHTML={{ __html: themeScript }} />;
}
