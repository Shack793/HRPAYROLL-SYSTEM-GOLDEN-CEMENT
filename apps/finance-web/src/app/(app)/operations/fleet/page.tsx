import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Fleet" };

export default async function Page() {
  await requirePageAccess("/operations/fleet");
  return <View />;
}
