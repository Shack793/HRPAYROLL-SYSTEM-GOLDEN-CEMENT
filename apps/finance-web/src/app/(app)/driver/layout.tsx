import type * as React from "react";
import { DriverSharing } from "@/components/fleet/sharing";

/** The driver's pages share the truck's location while a trip is out, whichever of them is open. */
export default function DriverLayout({ children }: { children: React.ReactNode }) {
  return <DriverSharing>{children}</DriverSharing>;
}
