"use client";

import Link from "next/link";
import { ArrowUpRight } from "lucide-react";
import { Button, PageHeader } from "@pms/ui";

/** Compact task-page heading; the large welcome banner belongs on Home. */
export function PortalPageIntro({ kind }: { kind: "tracking" | "fleet" | "saved" }) {
  const page = {
    tracking: { title: "Truck board", href: "/portal/trucks", action: "Trucks and sites" },
    fleet: { title: "Trucks and sites", href: "/portal/tracking", action: "Truck board" },
    saved: { title: "Saved orders", href: "/portal/orders", action: "Browse orders" },
  }[kind];

  return <PageHeader title={page.title}
    actions={<Button asChild><Link href={page.href}>{page.action}<ArrowUpRight /></Link></Button>} />;
}
