// Server page for Report a safety concern: checks access, then shows the view.
import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Report a safety concern" };

export default async function Page() {
  await requirePageAccess("/operations/hse/report");
  return <View />;
}
