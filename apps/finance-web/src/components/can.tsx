"use client";
import * as React from "react";
import { hasAnyPermission } from "@/lib/access";
import { useMe } from "@/lib/me";

/** Unauthorized forms are not mounted, rather than rendered disabled. */
export function Can({ any, children }: { any: readonly string[]; children: React.ReactNode }) {
  return hasAnyPermission(useMe(), any) ? children : null;
}
