// Server page for stock planning: checks access, then shows the view.
import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Stock planning" };

export default async function Page() {
  await requirePageAccess("/operations/planning");
  return <View />;
}
