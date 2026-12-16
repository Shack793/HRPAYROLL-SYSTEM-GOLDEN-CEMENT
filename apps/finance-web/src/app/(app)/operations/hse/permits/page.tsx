// Server page for Permits to work: checks access, then shows the view.
import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Permits to work" };

export default async function Page() {
  await requirePageAccess("/operations/hse/permits");
  return <View />;
}
