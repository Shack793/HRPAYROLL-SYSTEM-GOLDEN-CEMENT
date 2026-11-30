import { redirect } from "next/navigation";
import { AppShell } from "@/components/shell/app-shell";
import { currentViewer } from "@/server/access";
import { getSession } from "@/server/session";

export default async function AppLayout({ children }: { children: React.ReactNode }) {
  const session = await getSession();
  if (!session) redirect("/api/auth/login");
  const me = await currentViewer();
  const staff = (me.permissions ?? []).some((p) => p === "FINANCE_VIEW" || p === "OPERATIONS_VIEW");
  if (!staff) redirect((me.permissions ?? []).includes("PORTAL_SELF") ? "/portal" : "/signed-out?error=no-access");
  return <AppShell me={me}>{children}</AppShell>;
}
