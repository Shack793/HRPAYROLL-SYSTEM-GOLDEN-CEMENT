"use client";

import Image from "next/image";
import * as React from "react";
import { cn } from "@pms/ui";
import { version } from "../../package.json";

const RELEASE = version.split(".").slice(0, 2).join(".");
const COMPANY = "Golden Cement Ghana Ltd.";

/*
 * Golden Cement's official logo: the eagle inside "GOLDEN CEMENT GHANA LTD.". The files in
 * public/brand are cut from the company's artwork by scripts/brand/build-logo.mjs; rebuild them there.
 * The full logo goes wherever there is room; the eagle with the name set in the logo's gold goes where
 * the round lettering would be too small to read.
 */

/** The full logo, round lettering and all. */
export function Logo({ className, title = COMPANY, priority = false }: { className?: string; title?: string; priority?: boolean }) {
  return (
    <Image src="/brand/golden-cement-logo.webp" width={792} height={709} alt={title} priority={priority} unoptimized draggable={false}
      className={cn("block h-auto select-none", className)} />
  );
}

/** The eagle alone: the collapsed sidebar and other small spaces. */
export function Emblem({ className, title }: { className?: string; title?: string }) {
  return (
    <Image src="/brand/golden-cement-emblem.webp" width={515} height={470} alt={title ?? ""} aria-hidden={title ? undefined : true}
      unoptimized draggable={false} className={cn("block h-auto shrink-0 select-none", className)} />
  );
}

/** "GOLDEN CEMENT / GHANA LTD." in the logo's gold capitals. */
export function BrandName({ className }: { className?: string }) {
  return (
    <span className={cn("brand-name", className)}>
      <span>Golden Cement</span>
      <span>Ghana Ltd.</span>
    </span>
  );
}

/** The eagle and the name side by side, for dark headers. */
export function BrandMark({ className, emblemClassName }: { className?: string; emblemClassName?: string }) {
  return (
    <span className={cn("flex items-center gap-3", className)} role="img" aria-label={COMPANY}>
      <Emblem className={cn("w-11", emblemClassName)} />
      <BrandName />
    </span>
  );
}

function Release() {
  return (
    <span aria-label={`Version ${RELEASE}`} title={`${COMPANY} · Version ${version}`}
      className="inline-flex items-center gap-1.5 rounded-full border border-[var(--gold-3)] bg-surface-2 px-2 py-0.5 text-[10px] font-semibold leading-4 tracking-[0.08em] text-ink shadow-sm">
      <span aria-hidden="true" className="size-1.5 rounded-full bg-[var(--gold-2)]" />v{RELEASE}
    </span>
  );
}

/** The sidebar's brand: the eagle and name, then what this app is ("Finance, Billing & Sales" or "Distributor portal"). */
export function BrandLockup({ product, className }: { product: string; className?: string }) {
  return (
    <span className={cn("flex min-w-0 flex-col gap-2.5", className)}>
      <BrandMark emblemClassName="w-[50px] drop-shadow-[0_4px_10px_rgba(0,0,0,.28)]" />
      <span className="flex min-w-0 items-center gap-2">
        <span className="whitespace-nowrap text-[9.5px] font-medium uppercase tracking-[0.1em] text-faint">{product}</span>
        <Release />
      </span>
    </span>
  );
}

/** The full logo beside what this app is: sign-in style headers on light panels. */
export function LogoLockup({ product, className, logoClassName }: { product: string; className?: string; logoClassName?: string }) {
  return (
    <span className={cn("flex items-center gap-4", className)}>
      <Logo className={cn("w-[92px]", logoClassName)} priority />
      <span className="h-12 w-px shrink-0 bg-border" aria-hidden />
      <span className="flex min-w-0 flex-col items-start gap-2">
        <span className="max-w-[120px] text-[10.5px] font-medium uppercase leading-[1.4] tracking-[0.14em] text-faint">{product}</span>
        <Release />
      </span>
    </span>
  );
}
