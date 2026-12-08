import { describe, expect, it } from "vitest";
import { addFiles, fileKind, fileSize, MB, PHOTOS, PROOF_RULES } from "./files";

const file = (name: string, type: string, size: number, lastModified = 1) => {
  const f = new File(["x"], name, { type, lastModified });
  Object.defineProperty(f, "size", { value: size });
  return f;
};

describe("choosing several files", () => {
  it("adds files in order and skips one chosen twice", () => {
    const a = file("front.jpg", "image/jpeg", 200_000);
    const b = file("back.jpg", "image/jpeg", 300_000);
    const first = addFiles([], [a], PROOF_RULES);
    const again = addFiles(first.files, [a, b], PROOF_RULES);
    expect(again.files.map((f) => f.name)).toEqual(["front.jpg", "back.jpg"]);
    expect(again.errors).toEqual([]);
  });

  it("says why a file was left out: type, empty, size", () => {
    const out = addFiles([], [file("notes.txt", "text/plain", 10), file("empty.png", "image/png", 0), file("huge.pdf", "application/pdf", 6 * MB)], PROOF_RULES);
    expect(out.files).toEqual([]);
    expect(out.errors).toEqual(["notes.txt isn't a photo or PDF.", "empty.png is empty.", "huge.pdf is 6 MB. Each file can be up to 5 MB."]);
  });

  it("stops at the most files allowed, once", () => {
    const many = Array.from({ length: 7 }, (_, i) => file(`p${i}.png`, "image/png", 1000, i));
    const out = addFiles([], many, PROOF_RULES);
    expect(out.files).toHaveLength(5);
    expect(out.errors).toEqual(["You can add up to 5 files."]);
  });

  it("keeps all of them together under the total", () => {
    const rules = { ...PROOF_RULES, totalBytes: 8 * MB };
    const out = addFiles([file("a.pdf", "application/pdf", 4 * MB)], [file("b.pdf", "application/pdf", 5 * MB, 2), file("c.pdf", "application/pdf", 1 * MB, 3)], rules);
    expect(out.files.map((f) => f.name)).toEqual(["a.pdf", "c.pdf"]);
    expect(out.errors).toEqual(["b.pdf doesn't fit: together the files can be up to 8 MB."]);
  });

  it("takes photos only where only photos are allowed", () => {
    const out = addFiles([], [file("slip.pdf", "application/pdf", 100)], { ...PROOF_RULES, accept: PHOTOS });
    expect(out.errors).toEqual(["slip.pdf isn't a JPEG or PNG photo."]);
  });

  it("names sizes and kinds plainly", () => {
    expect(fileSize(300)).toBe("1 KB");
    expect(fileSize(1.5 * MB)).toBe("1.5 MB");
    expect(fileSize(2 * MB)).toBe("2 MB");
    expect(fileKind("application/pdf")).toBe("PDF");
    expect(fileKind("image/jpeg")).toBe("JPEG");
  });
});
