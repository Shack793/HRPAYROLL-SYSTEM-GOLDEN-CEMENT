import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Route and fuel approvals" };

export default async function Page() {
  await requirePageAccess("/operations/fleet-approvals");
  return <View />;
}
