import "server-only";
import type { Me } from "@pms/api-client";
import { cache } from "react";
import { redirect } from "next/navigation";
import { canAccessPage, homeFor } from "@/lib/access";
import { serverApi } from "./api";

export const currentViewer = cache(() => serverApi<Me>("/api/v1/me"));

/** Each page checks independently, including client navigation and pasted URLs. */
export async function requirePageAccess(path: string) {
  const me = await currentViewer();
  if (!canAccessPage(me, path)) redirect(homeFor(me));
  return me;
}
