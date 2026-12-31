import type { Metadata } from "next";
import { Suspense } from "react";
import { redirect } from "next/navigation";
import { AppShell } from "@/components/shell/app-shell";
import { Emeet } from "@/components/meet/emeet";
import { currentViewer } from "@/server/access";
import { canAccessEmeet } from "@/lib/access";
import { env } from "@/server/env";
import { hasHrRole } from "@/lib/modules";

export const metadata: Metadata = { title: "eMeet · Golden Cement Ghana Ltd" };
export default async function Page() {
  const me = await currentViewer();
  if (!canAccessEmeet(me)) redirect("/unavailable?reason=no-access");
  const hrUrl = hasHrRole(me.roles) ? new URL("hr/dashboard", env.hrUrl).toString() : undefined;
  return <Suspense><AppShell me={me} hrUrl={hrUrl}><Emeet /></AppShell></Suspense>;
}
