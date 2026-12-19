// Server page for Quotes: checks access, then shows the view.
import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Quotes" };

export default async function Page() {
  await requirePageAccess("/procurement/quotes");
  return <View />;
}
