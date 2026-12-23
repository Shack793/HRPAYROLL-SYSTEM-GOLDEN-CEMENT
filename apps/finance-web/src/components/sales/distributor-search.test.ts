import { describe, expect, it } from "vitest";
import { matchDistributors } from "./distributor-search";

const list = [
  { id: "a", name: "Tema Depot Distributors", code: "CUS-00012" },
  { id: "b", name: "Kasoa Building Supplies", code: "CUS-00003" },
  { id: "c", name: "Accra Cement Traders", code: "CUS-00120" },
];

describe("matchDistributors", () => {
  it("finds the distributor ID however it is typed", () => {
    for (const q of ["CUS-00012", "cus-12", "cus12", "12", "00012"]) expect(matchDistributors(list, q)[0]?.id).toBe("a");
  });
  it("finds names by their start or any word", () => {
    expect(matchDistributors(list, "kas").map((d) => d.id)).toEqual(["b"]);
    expect(matchDistributors(list, "depot").map((d) => d.id)).toEqual(["a"]);
  });
  it("lists everyone when empty and nobody for nonsense", () => {
    expect(matchDistributors(list, "")).toHaveLength(3);
    expect(matchDistributors(list, "zzz")).toHaveLength(0);
  });
});
