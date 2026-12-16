// Server page for Bag weights: checks access, then shows the view.
import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Bag weights" };

export default async function Page() {
  await requirePageAccess("/operations/lab/bags");
  return <View />;
}
