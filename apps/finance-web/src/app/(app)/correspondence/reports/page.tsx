import type { Metadata } from "next";
import { requirePageAccess } from "@/server/access";
import View from "./view";

export const metadata: Metadata = { title: "Correspondence reports" };

export default async function Page() {
  await requirePageAccess("/correspondence/reports");
  return <View />;
}
