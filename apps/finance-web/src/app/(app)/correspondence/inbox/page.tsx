import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "My letter inbox" };

export default async function Page() {
  await requirePageAccess("/correspondence/inbox");
  return <View />;
}
