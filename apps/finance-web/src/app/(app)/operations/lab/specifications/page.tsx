// Server page for Specifications: checks access, then shows the view.
import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Specifications" };

export default async function Page() {
  await requirePageAccess("/operations/lab/specifications");
  return <View />;
}
