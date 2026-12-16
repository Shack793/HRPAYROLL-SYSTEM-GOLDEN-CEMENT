// Server page for Training and standards: checks access, then shows the view.
import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Training and standards" };

export default async function Page() {
  await requirePageAccess("/operations/hse/standards");
  return <View />;
}
