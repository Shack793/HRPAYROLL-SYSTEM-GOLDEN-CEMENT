// Server page for licences and permits: checks access, then shows the view.
import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Licences and permits" };

export default async function Page() {
  await requirePageAccess("/corporate/licences");
  return <View />;
}
