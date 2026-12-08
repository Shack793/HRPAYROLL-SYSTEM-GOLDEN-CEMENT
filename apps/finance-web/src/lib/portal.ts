"use client";
import { api, useAction, useApi } from "./api";
export type PortalPreferences = { readIds?: string[]; templates?: { name: string; orderId: string }[]; preferredSite?: string; preferredTrucks?: string[]; motion?: boolean };
export type PortalEvent = { id: string; order_id: string; order_no: string; kind: string; at: string; note: string | null; actor_name: string | null };
export function usePortalPreferences() {
  const query = useApi<PortalPreferences>("/api/v1/portal/preferences");
  const save = useAction((change: { key: keyof PortalPreferences; value: unknown }) => api<PortalPreferences>(`/api/v1/portal/preferences/${change.key}`, { method: "PUT", body: { value: change.value } }), { invalidate: ["/api/v1/portal/preferences"] });
  return { ...query, save };
}
