"use client";

import Link from "next/link";
import * as React from "react";
import { canAccessPage } from "@/lib/access";
import { useMe } from "@/lib/me";

type Props = React.ComponentProps<typeof Link> & { textOnly?: boolean };
/** Keep record labels as text when needed, without offering an unauthorized action. */
export const AccessLink = React.forwardRef<HTMLAnchorElement, Props>(function AccessLink({ textOnly, children, ...props }, ref) {
  const me = useMe();
  const href = typeof props.href === "string" ? props.href : props.href.pathname ?? "";
  const internalPage = href.startsWith("/") && !href.startsWith("/api/") && !href.startsWith("/verify/") && !href.startsWith("/account/");
  if (internalPage && !canAccessPage(me, href)) return textOnly ? <span>{children}</span> : null;
  return <Link ref={ref} {...props}>{children}</Link>;
});
