import { createParser } from "nuqs";

/** A yes/no URL flag such as ?new=1 (also accepts ?new=true). Cleared from the URL when false. */
export const parseAsFlag = createParser({
  parse: (v: string) => v === "1" || v === "true",
  serialize: (v: boolean) => (v ? "1" : ""),
}).withDefault(false);
