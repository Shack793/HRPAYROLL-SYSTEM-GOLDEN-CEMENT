import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Register a distributor" };

export default async function Page() {
  await requirePageAccess("/sales/applications/new");
  return <View />;
}
