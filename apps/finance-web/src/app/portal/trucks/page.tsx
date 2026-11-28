"use client";

import { PortalPageIntro } from "@/components/portal/page-intro";
import { FleetAndSites } from "@/components/sales/fleet";
import { useApi } from "@/lib/api";

export default function PortalTrucks() {
  const home = useApi<{ access: string }>("/api/v1/portal/home");
  return (
    <div className="portal-lounge portal-enter">
      <PortalPageIntro kind="fleet" />
      <FleetAndSites base="/api/v1/portal" canEdit={home.data?.access === "OWNER" || home.data?.access === "BUYER"} />
    </div>
  );
}
