/**
 * A Ghana TIN: an organisation's letter and ten digits (C0012345678) or a person's Ghana Card number (GHA-123456789-0).
 * Every distributor and customer registers with one (the server checks the same), and it prints on their invoices.
 */
export const TIN_FORMAT = /^([A-Z][0-9]{10}|GHA-[0-9]{9}-[0-9])$/;

export const TIN_HINT = "C0012345678, or a Ghana Card number GHA-123456789-0";

export function isTin(value: string | null | undefined): boolean {
  return TIN_FORMAT.test((value ?? "").trim().toUpperCase());
}

/** What's wrong with a typed TIN, once something is typed; nothing while it is empty or right. */
export function tinError(value: string | null | undefined): string | undefined {
  const v = (value ?? "").trim();
  return v && !isTin(v) ? `As issued: ${TIN_HINT}` : undefined;
}
