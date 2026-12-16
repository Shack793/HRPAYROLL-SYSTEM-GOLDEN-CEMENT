// Server page for the CA&C dashboard: checks access, then shows the view.
import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "CA&C dashboard" };

export default async function Page() {
  await requirePageAccess("/corporate");
  return <View />;
}
