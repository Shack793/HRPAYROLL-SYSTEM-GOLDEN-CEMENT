import type { Metadata } from "next";
import { Suspense } from "react";
import { redirect } from "next/navigation";
import { AppShell } from "@/components/shell/app-shell";
import { Webmail } from "@/components/mail/webmail";
import { currentViewer } from "@/server/access";
import { canAccessWebmail } from "@/lib/access";
import { env } from "@/server/env";
import { hasHrRole } from "@/lib/modules";

export const metadata: Metadata = { title: "My MailBox · Golden Cement Ghana Ltd" };
export default async function Page() {
  const me = await currentViewer();
  if (!canAccessWebmail(me)) redirect("/unavailable?reason=no-access");
  const hrUrl = hasHrRole(me.roles) ? new URL("hr/dashboard", env.hrUrl).toString() : undefined;
  return <Suspense><AppShell me={me} hrUrl={hrUrl}><Webmail /></AppShell></Suspense>;
}
