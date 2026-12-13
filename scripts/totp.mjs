#!/usr/bin/env node
/*
 * Development only: the current authenticator code for the demo users that have one in
 * infra/keycloak/realm-pms.json (manager and sysadmin), so step-up sign-in can be tried without a phone.
 * To use a phone instead, add the account in any authenticator app with the key printed by --keys.
 *
 *   node scripts/totp.mjs manager        prints the six-digit code and how long it lasts
 *   node scripts/totp.mjs --keys         prints the setup keys (base32)
 */
import { createHmac } from "node:crypto";
import { pathToFileURL } from "node:url";

export const DEMO_SECRETS = { manager: "PmsDemoManagerTotp26", sysadmin: "PmsDemoSysadminTotp6" };

export function totp(secret, at = Date.now(), period = 30, digits = 6) {
  const counter = Buffer.alloc(8);
  counter.writeBigUInt64BE(BigInt(Math.floor(at / 1000 / period)));
  const mac = createHmac("sha1", Buffer.from(secret, "utf8")).update(counter).digest();
  const offset = mac[mac.length - 1] & 0x0f;
  const value = (mac.readUInt32BE(offset) & 0x7fffffff) % 10 ** digits;
  return String(value).padStart(digits, "0");
}

function base32(text) {
  const alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
  let bits = "";
  for (const byte of Buffer.from(text, "utf8")) bits += byte.toString(2).padStart(8, "0");
  let out = "";
  for (let i = 0; i < bits.length; i += 5) out += alphabet[parseInt(bits.slice(i, i + 5).padEnd(5, "0"), 2)];
  return out;
}

if (import.meta.url === pathToFileURL(process.argv[1]).href) {
  const who = process.argv[2];
  if (who === "--keys") {
    for (const [user, secret] of Object.entries(DEMO_SECRETS)) console.log(`${user.padEnd(9)} ${base32(secret)}  (Golden Cement Ghana Ltd., SHA1, 6 digits, 30 s)`);
  } else if (DEMO_SECRETS[who]) {
    const left = 30 - (Math.floor(Date.now() / 1000) % 30);
    console.log(`${totp(DEMO_SECRETS[who])}  (${left}s left)`);
  } else {
    console.error(`Usage: node scripts/totp.mjs <${Object.keys(DEMO_SECRETS).join("|")}> | --keys`);
    process.exit(1);
  }
}
