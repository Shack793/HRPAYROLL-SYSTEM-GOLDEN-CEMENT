// Server page for Stock and production: checks access, then shows the view.
import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Stock and production" };

export default async function Page() {
  await requirePageAccess("/procurement/stock");
  return <View />;
}
