// Server page for Samples and results: checks access, then shows the view.
import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Samples and results" };

export default async function Page() {
  await requirePageAccess("/operations/lab/samples");
  return <View />;
}
