"use client";

import Link from "next/link";
import { ArrowUpRight } from "lucide-react";
import { Button, PageHeader } from "@pms/ui";

/** Compact task-page heading; the large welcome banner belongs on Home. */
export function PortalPageIntro({ kind }: { kind: "tracking" | "fleet" | "saved" }) {
  const page = {
    tracking: { title: "Truck board", description: "Loading stages, dispatch updates and loading slips.", href: "/portal/trucks", action: "Trucks and sites" },
    fleet: { title: "Trucks and sites", description: "Manage your trucks, drivers and delivery destinations.", href: "/portal/tracking", action: "Truck board" },
    saved: { title: "Saved orders", description: "Reuse your favourites with current prices and availability.", href: "/portal/orders", action: "Browse orders" },
  }[kind];

  return <PageHeader title={page.title} description={page.description}
    actions={<Button asChild><Link href={page.href}>{page.action}<ArrowUpRight /></Link></Button>} />;
}
