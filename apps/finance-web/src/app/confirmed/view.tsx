"use client";

import { Card } from "@pms/ui";
import { ShieldCheck } from "lucide-react";
import Link from "next/link";
import * as React from "react";
import { BrandLockup } from "@/components/brand";
import { announceConfirmed } from "@/lib/second-factor";

/**
 * Tells the page that asked (over a BroadcastChannel) that the code was entered, then closes this window. A browser
 * that won't let a page close a window it moved through the sign-in service shows this card instead.
 */
export function ConfirmedView() {
  const [shown, setShown] = React.useState(false);
  React.useEffect(() => {
    announceConfirmed();
    window.close();
    const t = window.setTimeout(() => setShown(true), 500);
    return () => window.clearTimeout(t);
  }, []);
  return (
    <main className="grid min-h-dvh place-items-center bg-bg px-5 py-10">
      <Card className={`grid w-full max-w-sm justify-items-center gap-4 px-6 py-8 text-center transition-opacity duration-300 ${shown ? "opacity-100" : "opacity-0"}`}>
        <BrandLockup product="Golden Cement Ghana Ltd." markClassName="w-[72px]" />
        <span className="grid size-14 place-items-center rounded-full bg-good-soft text-good [&_svg]:size-7"><ShieldCheck /></span>
        <div className="grid gap-1">
          <h1 className="text-[18px] font-semibold text-ink">Confirmed</h1>
          <p className="text-[13.5px] text-muted">Close this window and carry on where you were.</p>
        </div>
        <Link href="/" className="text-[13px] font-medium text-accent-ink hover:underline">Back to SmartProSys</Link>
      </Card>
    </main>
  );
}
