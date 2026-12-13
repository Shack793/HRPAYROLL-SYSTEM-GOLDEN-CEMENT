"use client";

/**
 * Two-step sign-in (2FA) before wallet money moves. The API refuses a wallet payment, or an order the wallet pays, with
 * WALLET_CONFIRM_REQUIRED until the person has confirmed with their authenticator code (or a passkey) in the last few
 * minutes. useAction then asks here, and sends the same request again once they have.
 *
 * The code is entered in the application modal and verified by Keycloak. Its signed wallet-only proof
 * is held in the server-side session, so the original form stays in place.
 */

export const WALLET_CONFIRM = "WALLET_CONFIRM_REQUIRED";
export const SECOND_FACTOR_CHANNEL = "pms-second-factor";

export type SecondFactorStatus = {
  required: boolean;
  minutes: number;
  /** Until when the last code counts (ISO time), or null. */
  confirmedUntil: string | null;
  /** Whether an authenticator app is set up; null when the sign-in service couldn't be asked. */
  authenticator: boolean | null;
  passkeys: number | null;
};

export type SecondFactorAsk = { detail?: string; resolve: (confirmed: boolean) => void };

let host: ((ask: SecondFactorAsk) => void) | null = null;

/** The prompt mounted in the shell registers itself here; returns the way to unregister. */
export function registerSecondFactorHost(show: (ask: SecondFactorAsk) => void): () => void {
  host = show;
  return () => {
    if (host === show) host = null;
  };
}

/** Where Keycloak asks for the second factor on top of the current sign-in, then comes back to {@code returnTo}. */
export function secondFactorUrl(returnTo: string): string {
  return `/api/auth/login?mfa=1&returnTo=${encodeURIComponent(returnTo)}`;
}

/**
 * Asks the signed-in person to confirm it's them with their second factor. Resolves true once they have (send the
 * request again), false if they cancel or no modal host is mounted.
 */
export function confirmSecondFactor(detail?: string): Promise<boolean> {
  if (!host) {
    return Promise.resolve(false);
  }
  const show = host;
  return new Promise((resolve) => show({ detail, resolve }));
}

/** Tells the page that asked, in another window or tab, that the code was entered. */
export function announceConfirmed() {
  try {
    const channel = new BroadcastChannel(SECOND_FACTOR_CHANNEL);
    channel.postMessage({ type: "confirmed", at: Date.now() });
    channel.close();
  } catch {
    // no BroadcastChannel: the page that asked notices when it gets focus back
  }
}

/** "Confirm it's you with your authenticator code to pay from your wallet." → "pay from your wallet". */
export function purposeOf(detail?: string): string | null {
  const m = /^Confirm it's you with your authenticator code to (.+?)\.?$/.exec(detail ?? "");
  return m ? m[1] : null;
}
