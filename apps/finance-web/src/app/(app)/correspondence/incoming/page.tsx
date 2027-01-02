import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Incoming letters" };

export default async function Page() {
  await requirePageAccess("/correspondence/incoming");
  return <View />;
}
