"use client";

import * as React from "react";
import { forgetSignedInWork } from "@/lib/signed-in-work";

/** On the welcome page, where every sign-out ends: nothing from the last sign-in stays in this browser. */
export function ForgetSignedInWork() {
  React.useEffect(() => forgetSignedInWork(), []);
  return null;
}
