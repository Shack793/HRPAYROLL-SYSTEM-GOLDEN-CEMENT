// Server page for the cement mill log: checks access, then shows the view.
import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Mill log" };

export default async function Page() {
  await requirePageAccess("/operations/mill-log");
  return <View />;
}
