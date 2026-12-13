"use client";

import type { Me } from "@pms/api-client";
import * as React from "react";

const MeContext = React.createContext<Me | null>(null);

export function MeProvider({ me, children }: { me: Me; children: React.ReactNode }) {
  return <MeContext.Provider value={me}>{children}</MeContext.Provider>;
}

export function useMe(): Me {
  const me = React.useContext(MeContext);
  if (!me) throw new Error("useMe outside MeProvider");
  return me;
}

/**
 * A retailer: signs in to the portal to order through a distributor's account, without the account's money
 * (invoices, statement, credit, the team). Distributors hold PORTAL_ACCOUNT; retailers don't.
 */
export function useRetailer(): boolean {
  const me = React.useContext(MeContext);
  return isRetailer(me);
}

export function isRetailer(me: Pick<Me, "permissions"> | null | undefined): boolean {
  const p = me?.permissions ?? [];
  return p.includes("PORTAL_SELF") && !p.includes("PORTAL_ACCOUNT");
}

/** True when the signed-in person has the permission (PERMISSION names from the API). */
export function useCan() {
  const me = React.useContext(MeContext);
  return React.useCallback((p: string) => !!me?.permissions?.includes(p), [me]);
}
