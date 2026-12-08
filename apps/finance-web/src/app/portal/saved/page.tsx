"use client";
import { SavedOrders } from "@/components/portal/widgets";
import { PortalPageIntro } from "@/components/portal/page-intro";
export default function Page() { return <div className="portal-lounge portal-enter"><PortalPageIntro kind="saved" /><SavedOrders /></div>; }
