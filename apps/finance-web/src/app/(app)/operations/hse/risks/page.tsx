// Server page for Risks and inspections: checks access, then shows the view.
import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Risks and inspections" };

export default async function Page() {
  await requirePageAccess("/operations/hse/risks");
  return <View />;
}
