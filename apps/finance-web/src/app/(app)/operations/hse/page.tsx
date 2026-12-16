// Server page for the safety dashboard: checks access, then shows the view.
import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Safety dashboard" };

export default async function Page() {
  await requirePageAccess("/operations/hse");
  return <View />;
}
