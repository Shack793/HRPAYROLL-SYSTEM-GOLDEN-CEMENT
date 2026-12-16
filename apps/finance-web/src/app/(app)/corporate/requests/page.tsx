// Server page for requests: checks access, then shows the view.
import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Requests and approvals" };

export default async function Page() {
  await requirePageAccess("/corporate/requests");
  return <View />;
}
