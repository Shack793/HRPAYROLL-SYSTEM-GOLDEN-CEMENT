// Return addresses stay on this site.
import { describe, expect, it } from "vitest";
import { safePath } from "./safe-path";

describe("safePath", () => {
  it("keeps this site's own pages with their query", () => {
    expect(safePath("/operations/supply?tab=unmatched")).toBe("/operations/supply?tab=unmatched");
    expect(safePath("/")).toBe("/");
  });
  it("refuses addresses that would leave the site", () => {
    for (const bad of ["//evil.example", "/\\evil.example", "/\\/evil.example", "https://evil.example", "evil.example", "/\tevil", "/x\n/y", "", null, undefined]) {
      expect(safePath(bad)).toBe("/");
    }
  });
  it("uses the fallback given", () => {
    expect(safePath("//x", "/finance")).toBe("/finance");
  });
});
