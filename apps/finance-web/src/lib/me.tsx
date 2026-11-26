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

/** True when the signed-in person has the permission (PERMISSION names from the API). */
export function useCan() {
  const me = React.useContext(MeContext);
  return React.useCallback((p: string) => !!me?.permissions?.includes(p), [me]);
}
