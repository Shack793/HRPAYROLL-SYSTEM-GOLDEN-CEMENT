// Server page for the general manager's plant overview: checks access, then shows the view.
import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Plant overview" };

export default async function Page() {
  await requirePageAccess("/management");
  return <View />;
}
