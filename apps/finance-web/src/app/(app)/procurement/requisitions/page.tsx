// Server page for Requisitions: checks access, then shows the view.
import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Requisitions" };

export default async function Page() {
  await requirePageAccess("/procurement/requisitions");
  return <View />;
}
