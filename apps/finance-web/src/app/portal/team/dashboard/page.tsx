import { redirect } from "next/navigation";

/** Team members are retailers now, with their own home; owners have theirs. Old links land on the portal's front door. */
export default function TeamDashboard() {
  redirect("/portal");
}
