import type { Query, QueryClient } from "@tanstack/react-query";

/** Every query on the open screens, except the command centre's, which the stream sends whole. */
export const EVERYTHING = "*";

/**
 * Live events come in bursts: one payment writes an invoice, its journal and its allocation together, and every open
 * tab in an office hears each one. A burst refreshes the screens once, a moment after it starts, without cancelling
 * requests already on their way; a tab in the background only marks its data out of date and fetches it when someone
 * looks at it again. Refreshing per event let a few postings send hundreds of requests at once.
 */
export function liveRefresher(
  qc: Pick<QueryClient, "invalidateQueries">,
  { delay = 800, hidden = () => typeof document !== "undefined" && document.hidden }: { delay?: number; hidden?: () => boolean } = {},
) {
  const pending = new Set<string>();
  let timer: ReturnType<typeof setTimeout> | undefined;
  const flush = () => {
    timer = undefined;
    const prefixes = [...pending];
    pending.clear();
    const everything = prefixes.includes(EVERYTHING);
    const predicate = (q: Pick<Query, "queryKey">) => {
      const key = q.queryKey[0];
      if (typeof key !== "string") return false;
      return everything ? !key.includes("command-centre") : prefixes.some((p) => key.startsWith(p));
    };
    void qc.invalidateQueries({ predicate, refetchType: hidden() ? "none" : "active" }, { cancelRefetch: false });
  };
  return {
    /** Queries whose path starts with {@code prefix} ({@link EVERYTHING} for all) are refreshed with the rest of the burst. */
    refresh(prefix: string) {
      pending.add(prefix);
      timer ??= setTimeout(flush, delay);
    },
    cancel() {
      clearTimeout(timer);
      timer = undefined;
      pending.clear();
    },
  };
}
