import type { Metadata } from "next";
import { ConfirmedView } from "./view";

export const metadata: Metadata = { title: "Confirmed" };

/** Where the small 2FA window lands once the code is entered: it tells the page that asked, then closes. */
export default function Confirmed() {
  return <ConfirmedView />;
}
