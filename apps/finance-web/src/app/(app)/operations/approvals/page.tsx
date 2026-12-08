import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Operations approvals" };

export default async function Page() {
  await requirePageAccess("/operations/approvals");
  return <View />;
}
