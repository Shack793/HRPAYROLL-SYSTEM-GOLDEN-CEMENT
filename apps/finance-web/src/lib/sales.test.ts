import { describe, expect, it } from "vitest";
import { changeNote, eventNote, eventTitle } from "./sales";

describe("changeNote", () => {
  it("splits an order-changed note into its lead and its changes", () => {
    const n = changeNote("Changed after approval, so it needs approving again. Pickup day: Tue 8 Dec 2026 → Wed 9 Dec 2026; Note: Walk-through → Please load before 9 am");
    expect(n?.lead).toBe("Changed after approval, so it needs approving again.");
    expect(n?.changes).toEqual([
      { what: "Pickup day", before: "Tue 8 Dec 2026", after: "Wed 9 Dec 2026" },
      { what: "Note", before: "Walk-through", after: "Please load before 9 am" },
    ]);
  });

  it("keeps product names, prices and commas whole", () => {
    const n = changeNote("Changed again since it was approved. Cement CEM II/B-L 32.5R, 50 kg bag: 600 bags → Removed; Total: GHS 51,840.00 → GHS 59,220.00");
    expect(n?.changes).toEqual([
      { what: "Cement CEM II/B-L 32.5R, 50 kg bag", before: "600 bags", after: "Removed" },
      { what: "Total", before: "GHS 51,840.00", after: "GHS 59,220.00" },
    ]);
  });

  it("drops a change cut short when stored, and leaves other notes as written", () => {
    expect(changeNote("Changed after approval, so it needs approving again. Trucks: GR 1 → GR 2; Collection: Pickup at the pl…")?.changes)
      .toEqual([{ what: "Trucks", before: "GR 1", after: "GR 2" }]);
    expect(changeNote("Cashier verified payment and linked the posted receipt")).toBeNull();
    expect(changeNote("Note: load first → please; and then the rest")).toBeNull();
    expect(changeNote(null)).toBeNull();
  });
});

describe("eventTitle", () => {
  it("says when an order was cancelled because it wasn't collected in time", () => {
    expect(eventTitle({ kind: "CANCELLED", note: "48-hour collection deadline expired. Uncollected quantities cancelled; the unused money is back in your wallet." }))
      .toBe("Cancelled: not collected in time");
    expect(eventTitle({ kind: "CANCELLED", note: "Customer asked" })).toBe("Cancelled");
    expect(eventTitle({ kind: "SOMETHING_NEW", note: null })).toBe("Something new");
  });

  it("hides the stored note where the title already says it", () => {
    expect(eventNote({ kind: "PICKUP_DEADLINE_SET", note: "Collect within 48 hours of full payment." })).toBeNull();
    expect(eventNote({ kind: "PAYMENT_NOTICE", note: "Paid GHS 10" })).toBe("Paid GHS 10");
  });
});
