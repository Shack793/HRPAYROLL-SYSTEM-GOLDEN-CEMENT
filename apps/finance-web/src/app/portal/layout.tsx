import type { Me } from "@pms/api-client";
import type { Metadata } from "next";
import { redirect } from "next/navigation";
import { AppShell } from "@/components/shell/app-shell";
import { serverApi } from "@/server/api";
import { getSession } from "@/server/session";
import { env } from "@/server/env";

export const metadata: Metadata = { title: { default: "Distributor portal", template: "%s · Distributor portal" } };

/** The distributor portal: for people whose sign-in is linked to one distributor account. Staff are sent to the finance app, anyone else to the shared home. */
export default async function PortalLayout({ children }: { children: React.ReactNode }) {
  const session = await getSession();
  if (!session) redirect(`${env.appUrl}/api/auth/login?returnTo=/portal`);
  const me = await serverApi<Me>("/api/v1/me");
  if (!(me.permissions ?? []).includes("PORTAL_SELF")) redirect((me.permissions ?? []).includes("FINANCE_VIEW") ? env.appUrl : env.moduleChooserUrl);
  return <AppShell me={me} portal>{children}</AppShell>;
}
