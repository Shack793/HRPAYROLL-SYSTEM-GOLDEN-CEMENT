// Server page for the materials list: checks access, then shows the view.
import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Materials" };

export default async function Page() {
  await requirePageAccess("/finance/materials");
  return <View />;
}
