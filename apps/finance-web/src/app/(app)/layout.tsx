import { redirect } from "next/navigation";
import { AppShell } from "@/components/shell/app-shell";
import { currentViewer, homeAddress } from "@/server/access";
import { getSession } from "@/server/session";
import { env } from "@/server/env";
import { hasHrRole } from "@/lib/modules";

export default async function AppLayout({ children }: { children: React.ReactNode }) {
  const session = await getSession();
  if (!session) redirect(`${env.appUrl}/api/auth/login`);
  const me = await currentViewer();
  const staff = (me.permissions ?? []).some((p) => p === "FINANCE_VIEW" || p === "OPERATIONS_VIEW" || p === "STAFF_MANAGE");
  // Distributors to the portal, HR-only people into HR, anyone with nothing yet to the page that says so. Not to the
  // welcome page: it would only bring them back here.
  if (!staff) redirect(await homeAddress());
  // HR & Payroll runs beside this app on the same host (/hr), so its link is the shared home plus hr/.
  const hrUrl = hasHrRole(me.roles) ? new URL("hr/dashboard", env.moduleChooserUrl).toString() : undefined;
  return <AppShell me={me} hrUrl={hrUrl}>{children}</AppShell>;
}
