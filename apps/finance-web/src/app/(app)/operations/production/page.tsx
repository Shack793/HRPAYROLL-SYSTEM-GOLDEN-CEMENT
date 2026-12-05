import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Production" };

export default async function Page() {
  await requirePageAccess("/operations/production");
  return <View />;
}
