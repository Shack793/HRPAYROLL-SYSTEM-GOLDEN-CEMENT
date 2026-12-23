import { describe, expect, it } from "vitest";
import { loadsText, planBags, tankerLoads } from "./truck-loads";

describe("planBags", () => {
  it("shares bags evenly over the fewest trucks of 800 to 1,000", () => {
    expect(planBags(800, 800, 1000)).toEqual({ ok: true, loads: [800] });
    expect(planBags(1800, 800, 1000)).toEqual({ ok: true, loads: [900, 900] });
    expect(planBags(2500, 800, 1000)).toEqual({ ok: true, loads: [834, 833, 833] });
  });
  it("refuses what can't fill trucks and suggests what would", () => {
    expect(planBags(799, 800, 1000)).toMatchObject({ ok: false, message: "At least 800 bags fill a truck." });
    const gap = planBags(1500, 800, 1000);
    expect(gap).toMatchObject({ ok: false, message: "1,500 bags can't be shared over trucks of 800 to 1,000 bags. Order 1,000 bags (1 truck) or 1,600 bags (2 trucks)." });
    expect(gap.ok ? [] : gap.suggestions).toEqual([{ bags: 1000, trucks: 1 }, { bags: 1600, trucks: 2 }]);
  });
  it("treats an empty box as nothing ordered", () => {
    expect(planBags(0, 800, 1000)).toEqual({ ok: true, loads: [] });
  });
});

describe("tankers", () => {
  it("lists one tonnage per tanker, largest first", () => {
    expect(tankerLoads({ "30": 1, "50": 2 })).toEqual([50, 50, 30]);
    expect(tankerLoads({ "30": 0 })).toEqual([]);
  });
  it("describes the loads briefly", () => {
    expect(loadsText([900, 900], "bags")).toBe("900 + 900 bags");
    expect(loadsText([1000, 1000, 1000], "bags")).toBe("3 × 1,000 bags");
    expect(loadsText([50, 30], "t")).toBe("50 + 30 t");
  });
});
