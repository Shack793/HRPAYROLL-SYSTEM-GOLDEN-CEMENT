import "server-only";
import type { Me } from "@pms/api-client";
import { cache } from "react";
import { redirect } from "next/navigation";
import { canAccessPage, homeFor } from "@/lib/access";
import { HR_ROLES } from "@/lib/modules";
import { serverApi } from "./api";
import { env } from "./env";

export const currentViewer = cache(() => serverApi<Me>("/api/v1/me"));

/**
 * Where a signed-in person starts: staff on the first page their work allows (homeFor: /finance, /operations/...,
 * /sales/..., /executive), distributors in /portal, HR-only people in HR (beside this app at /hr), and anyone with
 * nothing yet on the page that says so.
 */
export async function homeAddress(): Promise<string> {
  const me = await currentViewer();
  const permissions = me.permissions ?? [];
  if (permissions.some((p) => p === "FINANCE_VIEW" || p === "OPERATIONS_VIEW" || p === "STAFF_MANAGE")) return homeFor(me);
  if (permissions.includes("PORTAL_SELF")) return permissions.includes("PORTAL_ACCOUNT") ? "/portal" : "/portal/retailer";
  if ((me.roles ?? []).some((role) => HR_ROLES.includes(role))) return new URL("hr/portal/login", env.moduleChooserUrl).toString();
  return "/unavailable?reason=no-access";
}

/** Each page checks independently, including client navigation and pasted URLs. */
export async function requirePageAccess(path: string) {
  const me = await currentViewer();
  if (!canAccessPage(me, path)) redirect(homeFor(me));
  return me;
}
