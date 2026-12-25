// Server page for Waste weighing: checks access, then shows the view.
import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Waste weighing" };

export default async function Page() {
  await requirePageAccess("/operations/hse/waste");
  return <View />;
}
