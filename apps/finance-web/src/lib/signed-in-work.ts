/**
 * What someone was in the middle of, kept in this browser so a reload doesn't lose it: unsent orders and visit notes.
 * It belongs to that sign-in only. Signing out forgets it, and so does the next sign-in, however the last one ended
 * (signed out, timed out, signed out everywhere), so nobody comes back to a half-made order or finds someone else's.
 * The screen's own settings (theme, sound, menu, the weighbridge's queue of weighings waiting for the network) stay:
 * they belong to the device, and the queue holds weighings that must still be sent.
 */
const WORK_PREFIXES = ["golden-draft:", "sales-visit:"];

/** Set by sign-in (see api/auth/callback) when a new session starts; read once by the first page that loads. */
export const NEW_SIGN_IN_COOKIE = "pms_new_sign_in";

/**
 * The same clean-up as a few lines of plain script, for the welcome page to run the moment it arrives: before the
 * page's own code has loaded (seconds on a slow line), so closing the tab right after signing out leaves nothing.
 */
export const FORGET_WORK_SCRIPT =
  `try{var p=${JSON.stringify(WORK_PREFIXES)};Object.keys(localStorage).forEach(function(k){` +
  `if(p.some(function(x){return k.indexOf(x)===0}))localStorage.removeItem(k)})}catch(e){}`;

export function forgetSignedInWork() {
  try {
    for (const key of Object.keys(localStorage)) {
      if (WORK_PREFIXES.some((p) => key.startsWith(p))) localStorage.removeItem(key);
    }
  } catch { /* Browsers may disable storage: then nothing was kept. */ }
}

/** On the first page after a sign-in: start clean. Runs before any screen reads its draft back. */
export function forgetWorkIfNewSignIn() {
  if (typeof document === "undefined") return;
  if (!document.cookie.split(";").some((c) => c.trim().startsWith(`${NEW_SIGN_IN_COOKIE}=`))) return;
  forgetSignedInWork();
  document.cookie = `${NEW_SIGN_IN_COOKIE}=; Max-Age=0; Path=/; SameSite=Lax${location.protocol === "https:" ? "; Secure" : ""}`;
}
