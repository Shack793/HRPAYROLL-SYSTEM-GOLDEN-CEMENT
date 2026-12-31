import type { Metadata } from "next";
import { notFound, redirect } from "next/navigation";
import { MeetRoom } from "@/components/meet/meet-room";
import { currentViewer } from "@/server/access";
import { canAccessEmeet } from "@/lib/access";
import { LiveProvider } from "@/lib/live";
import { MeProvider } from "@/lib/me";
import { meetingCode } from "@/lib/meet";

export const metadata: Metadata = { title: "eMeet · Golden Cement Ghana Ltd" };

/** A meeting room fills the window: no menus, just the call. */
export default async function Page({ params }: { params: Promise<{ code: string }> }) {
  const me = await currentViewer();
  if (!canAccessEmeet(me)) redirect("/unavailable?reason=no-access");
  const { code: raw } = await params;
  const code = meetingCode(decodeURIComponent(raw));
  if (!code) notFound();
  if (code !== raw) redirect(`/emeet/${code}`);
  return (
    <MeProvider me={me}>
      <LiveProvider>
        <MeetRoom code={code} />
      </LiveProvider>
    </MeProvider>
  );
}
