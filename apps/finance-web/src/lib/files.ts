/** Files people attach as proof or photos: what the server accepts, and the checks made before anything is sent. */

export const MB = 1024 * 1024;

/** Photos and PDFs: payment proof, claim photos, registration documents. */
export const IMAGE_OR_PDF = ["image/jpeg", "image/png", "image/webp", "image/heic", "application/pdf"];
/** Photos only, as a field visit takes them. */
export const PHOTOS = ["image/jpeg", "image/png"];

export type FileRules = {
  /** Files at most. */
  max: number;
  /** Bytes each file can be. */
  maxBytes: number;
  /** Bytes all of them together can be: one upload carries them all, and the gateway takes up to 25 MB. */
  totalBytes: number;
  /** Content types accepted. */
  accept: string[];
};

/** Documents such as registration papers: up to five photos or PDFs of 5 MB each. */
export const PROOF_RULES: FileRules = { max: 5, maxBytes: 5 * MB, totalBytes: 20 * MB, accept: IMAGE_OR_PDF };
/** A payment's evidence: up to five photos or PDFs of 3 MB each. */
export const PAYMENT_PROOF_RULES: FileRules = { max: 5, maxBytes: 3 * MB, totalBytes: 15 * MB, accept: IMAGE_OR_PDF };
/** Evidence for a report or record: up to five JPEG, PNG or PDF files, sent one by one. */
export const EVIDENCE_RULES: FileRules = { max: 5, maxBytes: 5 * MB, totalBytes: 25 * MB, accept: ["image/jpeg", "image/png", "application/pdf"] };
/** A retailer payment's evidence: like any evidence, but 3 MB a file. */
export const PAYMENT_EVIDENCE_RULES: FileRules = { ...EVIDENCE_RULES, maxBytes: 3 * MB, totalBytes: 15 * MB };

export const fileSize = (bytes: number) => bytes < MB ? `${Math.max(1, Math.round(bytes / 1024))} KB` : `${(bytes / MB).toFixed(1).replace(/\.0$/, "")} MB`;

/** "PDF", "JPEG", "PNG": what a file is, for its card. */
export const fileKind = (type: string) => type === "application/pdf" ? "PDF" : type.startsWith("image/") ? type.slice(6).toUpperCase() : "File";

export const sameFile = (a: File, b: File) => a.name === b.name && a.size === b.size && a.lastModified === b.lastModified;

/** What the accepted types are called in a sentence. */
export function acceptedNames(accept: string[]): string {
  if (accept.every((t) => t.startsWith("image/"))) return `${accept.map(fileKind).join(" or ")} photo`;
  return "photo or PDF";
}

/**
 * Adds what was picked or dropped to what is already chosen, in order. Skips a file chosen twice, and says why any
 * file was left out: the wrong type, empty, too big, one too many, or too much together.
 */
export function addFiles(current: File[], incoming: File[], rules: FileRules): { files: File[]; errors: string[] } {
  const files = [...current];
  const errors: string[] = [];
  let total = files.reduce((sum, f) => sum + f.size, 0);
  for (const f of incoming) {
    if (files.some((c) => sameFile(c, f))) continue;
    if (!rules.accept.includes(f.type)) { errors.push(`${f.name} isn't a ${acceptedNames(rules.accept)}.`); continue; }
    if (!f.size) { errors.push(`${f.name} is empty.`); continue; }
    if (f.size > rules.maxBytes) { errors.push(`${f.name} is ${fileSize(f.size)}. Each file can be up to ${fileSize(rules.maxBytes)}.`); continue; }
    if (files.length >= rules.max) { errors.push(`You can add up to ${rules.max} files.`); break; }
    if (total + f.size > rules.totalBytes) { errors.push(`${f.name} doesn't fit: together the files can be up to ${fileSize(rules.totalBytes)}.`); continue; }
    files.push(f);
    total += f.size;
  }
  return { files, errors: [...new Set(errors)] };
}
