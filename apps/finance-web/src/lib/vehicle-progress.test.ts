import { describe, expect, it } from "vitest";
import type { Appointment, GatePass, LoadingSlip } from "./operations";
import type { TripLoad } from "./fleet";
import { appointmentJourney, appointmentState, chronologyIssues, durationText, gateJourney, gateRecordIssues, pickupProgress } from "./vehicle-progress";

const gate = { purpose: "CEMENT_DISPATCH", status: "ON_SITE", enteredAt: "2026-12-17T10:00:00Z", tareKg: "15000", tareAt: "2026-12-17T10:10:00Z", slipStatus: "WEIGHED_IN" } as GatePass;
const booking = { purpose: "RAW_MATERIAL_PICKUP", status: "SCHEDULED", tripsPlanned: 4, tripsDone: 0, createdAt: "2026-12-10T10:00:00Z", departAt: "2026-12-12T06:00:00Z", returnBy: "2026-12-12T18:00:00Z", expectedTonnes: "28", departedAt: null, completedAt: null } as Appointment;
const load = (tripNo: number, status: TripLoad["status"], extra: Partial<TripLoad> = {}) => ({ tripNo, status, netTonnes: null, departedAt: null, loadedAt: null, returnedAt: null, ...extra } as TripLoad);

describe("plant visit progress", () => {
  it("uses the fresh slip state instead of the older board snapshot", () => {
    const stages = gateJourney(gate, { status: "LOADED", loadedAt: "2026-12-17T10:30:00Z" } as LoadingSlip);
    expect(stages.find((stage) => !stage.done)?.pending).toBe("Weigh loaded");
  });
  it("does not advance the timeline from a leftover loading timestamp", () => {
    const slip = { status: "WEIGHED_IN", loadedAt: "2026-12-17T09:30:00Z" } as LoadingSlip;
    expect(gateJourney(gate, slip).find((stage) => !stage.done)?.pending).toBe("Awaiting loading");
    expect(gateRecordIssues(gate, slip)[0]).toContain("current slip does not confirm loading");
  });
  it("flags reversed timestamps without treating valid overnight events as reversed", () => {
    expect(chronologyIssues(gateJourney(gate, { status: "LOADED", loadedAt: "2026-12-17T09:30:00Z" } as LoadingSlip))).toEqual(["Loaded was recorded before weighed in."]);
    expect(chronologyIssues(gateJourney({ ...gate, enteredAt: "2026-12-16T23:50:00Z", tareAt: "2026-12-17T00:10:00Z" }))).toEqual([]);
  });
  it("never converts progress into permission to leave", () => {
    const p = { ...gate, grossKg: "29000", mayExit: false };
    expect(gateJourney(p)[3].done).toBe(true);
    expect(p.mayExit).toBe(false);
    expect(gateJourney(p)[4].done).toBe(false);
  });
});

describe("repeat pickup journeys", () => {
  it("starts the next load at awaiting departure instead of reusing the previous load's completion", () => {
    const a = { ...booking, status: "BETWEEN_TRIPS", tripsDone: 1, departedAt: "2026-12-12T06:00:00Z" };
    const prior = load(1, "IN", { loadedAt: "2026-12-12T07:00:00Z", returnedAt: "2026-12-12T08:00:00Z", netTonnes: "28" });
    expect(pickupProgress(a, [prior]).number).toBe(2);
    expect(appointmentJourney(a, [prior]).slice(1).every((stage) => !stage.done)).toBe(true);
  });
  it("shows the active load's own loading record and timestamps", () => {
    const a = { ...booking, status: "DEPARTED", tripsDone: 1 };
    const loads = [load(1, "IN", { netTonnes: "28", loadedAt: "2026-12-12T07:00:00Z" }), load(2, "OUT", { departedAt: "2026-12-13T06:00:00Z" })];
    expect(appointmentJourney(a, loads)[2]).toMatchObject({ done: false, at: null, pending: "Awaiting loading" });
    loads[1] = { ...loads[1], status: "LOADED", loadedAt: "2026-12-13T07:00:00Z" };
    expect(appointmentJourney(a, loads)[2]).toMatchObject({ done: true, at: "2026-12-13T07:00:00Z" });
  });
  it("separates planned tonnage, known received weight, and absent weighing records", () => {
    expect(pickupProgress(booking, [])).toMatchObject({ done: 0, weightKnown: false, expected: 112 });
    expect(pickupProgress({ ...booking, tripsDone: 1 }, [load(1, "IN")]).weightKnown).toBe(false);
    expect(pickupProgress({ ...booking, tripsDone: 1 }, [load(1, "IN", { netTonnes: "0" })])).toMatchObject({ tonnes: 0, weightKnown: true });
    expect(pickupProgress({ ...booking, tripsDone: 1 }, [load(1, "IN", { netTonnes: "27.5" }), load(2, "LOADED", { waybillTonnes: "28" })])).toMatchObject({ tonnes: 27.5, weightKnown: true });
  });
  it("does not count abandoned loads as received", () => {
    expect(pickupProgress(booking, [load(1, "ABANDONED", { netTonnes: "28" })])).toMatchObject({ done: 0, weightKnown: false });
  });
  it("labels an overdue departure as pending, never departed or held", () => {
    expect(appointmentState(booking, Date.parse("2026-12-13T06:00:00Z"))).toEqual({ label: "Awaiting departure", overdue: true, delay: "1 day" });
    expect(appointmentJourney(booking)[1]).toMatchObject({ done: false, pending: "Awaiting departure" });
    expect(appointmentState({ ...booking, status: "COMPLETED" }, Date.parse("2026-12-17T06:00:00Z")).overdue).toBe(false);
  });
});

describe("duration labels", () => {
  it("keeps units explicit for minutes, hours and multi-day visits", () => {
    expect(durationText(75 * 60 + 31)).toBe("3 days 3 h 31 min");
    expect(durationText(90)).toBe("1 h 30 min");
    expect(durationText(0)).toBe("0 min");
  });
});
