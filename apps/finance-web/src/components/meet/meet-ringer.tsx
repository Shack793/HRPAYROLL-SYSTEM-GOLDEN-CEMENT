"use client";

import { useQueryClient } from "@tanstack/react-query";
import { usePathname, useRouter } from "next/navigation";
import { toast } from "@pms/ui";
import { chime } from "@/lib/chat";
import { useLiveEvents } from "@/lib/live";
import { clockTime, dayLabel, enterRoom, MEET } from "@/lib/meet";

/**
 * eMeet invitations reach people wherever they are in the app: a meeting starting now rings with a Join button; one
 * booked for later shows quietly with a View button. The eMeet badge and lists refresh either way.
 */
export function MeetRinger() {
  const qc = useQueryClient();
  const router = useRouter();
  const pathname = usePathname();
  useLiveEvents((event, data) => {
    if (event !== "meet") return;
    void qc.invalidateQueries({ predicate: (q) => typeof q.queryKey[0] === "string" && (q.queryKey[0] as string).startsWith(MEET) });
    if (data.kind !== "invite" || typeof data.code !== "string") return;
    const code = data.code;
    if (pathname === `/emeet/${code}`) return;
    const title = String(data.title ?? "a meeting");
    const host = String(data.host ?? "A colleague");
    if (data.instant) {
      chime(true);
      toast(`${host} is calling you`, {
        description: title,
        duration: 45_000,
        action: { label: "Join", onClick: () => enterRoom(code) },
        cancel: { label: "Later", onClick: () => undefined },
      });
    } else {
      chime();
      const when = typeof data.startsAt === "string" ? `${dayLabel(data.startsAt)} at ${clockTime(data.startsAt)}` : "";
      toast(`${host} invited you to a meeting`, {
        description: when ? `${title} · ${when}` : title,
        duration: 12_000,
        action: { label: "View", onClick: () => router.push(`/emeet?show=invitations&m=${code}`) },
      });
    }
  });
  return null;
}
