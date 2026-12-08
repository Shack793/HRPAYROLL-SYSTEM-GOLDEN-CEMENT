import type { Metadata } from "next";
import { ProfileView } from "@/components/profile-view";
import { requirePageAccess } from "@/server/access";
import { profileProps } from "@/server/profile";

export const metadata: Metadata = { title: "Profile" };

export default async function Page() {
  await requirePageAccess("/portal/profile");
  return <ProfileView portal {...await profileProps()} />;
}
