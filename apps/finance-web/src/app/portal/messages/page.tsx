import type { Metadata } from "next";
import { Suspense } from "react";
import { Messenger } from "@/components/chat/messenger";
import { requirePageAccess } from "@/server/access";

export const metadata: Metadata = { title: "Messages" };

export default async function Page() {
  await requirePageAccess("/portal/messages");
  return <Suspense><Messenger portal /></Suspense>;
}
