"use client";

import { useQueryClient } from "@tanstack/react-query";
import { usePathname, useRouter } from "next/navigation";
import * as React from "react";
import { toast } from "@pms/ui";
import { chime } from "@/lib/chat";
import { useLiveEvents } from "@/lib/live";

const MAIL = "/api/v1/mail";

/**
 * New e-mail: the server says so on the live stream ("mail"), My MailBox's badge moves at once, the bell rings and a
 * short note offers to open it (not while My MailBox is already on screen, where the list simply refreshes).
 */
export function MailNotifier() {
  const qc = useQueryClient();
  const router = useRouter();
  const pathname = usePathname();
  const onMailbox = pathname?.startsWith("/webmail") ?? false;

  useLiveEvents(React.useCallback((event, data) => {
    if (event !== "mail") return;
    const unread = typeof data.unread === "number" ? data.unread : undefined;
    if (unread !== undefined) qc.setQueryData([`${MAIL}/unread`, {}], { unread });
    void qc.invalidateQueries({ predicate: (q) => typeof q.queryKey[0] === "string" && (q.queryKey[0] as string).startsWith(MAIL) && q.queryKey[0] !== `${MAIL}/unread` });
    if (!data.fresh) return;
    chime();
    if (!onMailbox) {
      toast("New email", {
        description: unread ? `${unread} unread in My MailBox` : "In My MailBox",
        action: { label: "Open", onClick: () => router.push("/webmail") },
      });
    }
  }, [qc, router, onMailbox]));
  return null;
}
