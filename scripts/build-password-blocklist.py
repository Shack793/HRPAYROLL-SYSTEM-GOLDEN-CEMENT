#!/usr/bin/env python3
"""
Builds infra/keycloak/password-blacklists/pms-blocklist.txt: passwords that pass the realm's length and
character rules but are among the first anyone would guess here (company, place and team names, seasons
and years, keyboard runs). Keycloak's passwordBlacklist policy refuses them, ignoring case.

    python3 scripts/build-password-blocklist.py
"""
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "infra/keycloak/password-blacklists/pms-blocklist.txt"

WORDS = """
password passw0rd p@ssword p@ssw0rd pa55word welcome welcome1 letmein changeme default secret master admin
administrator superuser qwerty qwertyuiop asdfghjkl iloveyou trustno1 sunshine princess dragon football
monkey shadow freedom whatever jesuschrist godisgood blessed
cement cementpms pmscement pms finance financeteam accounts account billing invoice payroll treasury
cashier credit manager supervisor auditor sysadmin officer customer
ghacem diamond dangote cimaf ghana ghana1957 accra kumasi tema takoradi tamale cape coast volta
blackstars blackstar asante ashanti chelsea arsenal manchester liverpool barcelona madrid
january february march april may june july august september october november december
monday tuesday wednesday thursday friday saturday sunday summer winter spring autumn harmattan christmas easter
""".split()
YEARS = [str(y) for y in range(2015, 2031)] + ["1957", "123", "1234", "12345", "123456"]
JOINS = ["", "@", "#", "!", "_", "."]
TAILS = ["", "!", "@", "#", "1", "1!"]
# The documented password of the development demo users (realm-pms.json): Keycloak checks imported
# users against the policy, so it can't be on the list. The production realm has no demo users.
ALLOWED_FOR_DEMO = {"cement@2026!"}
RUNS = """
123456789012 1234567890ab 1234567890!@ 0987654321qw qwertyuiop12 qwertyuiop!@ 1qaz2wsx3edc 1qaz2wsx3edc4rfv
zaq12wsxcde3 1q2w3e4r5t6y 1q2w3e4r5t6y7u q1w2e3r4t5y6 a1b2c3d4e5f6 abcdefghijkl abcdef123456 aa123456789!
""".split()


def main() -> None:
    out: set[str] = set(RUNS)
    for w in WORDS:
        for y in YEARS:
            for j in JOINS:
                for t in TAILS:
                    for cand in (w + j + y + t,) + ((y + w + t,) if j == "" else ()):
                        if 12 <= len(cand) <= 64:
                            out.add(cand.lower())
        for t in ("123456789", "12345678!", "1234567!", "@123456", "#123456", "!1234567"):
            cand = w + t
            if 12 <= len(cand) <= 64:
                out.add(cand.lower())
    out -= ALLOWED_FOR_DEMO
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text("\n".join(sorted(out)) + "\n", encoding="utf-8")
    print(f"{len(out):,} passwords -> {OUT.relative_to(ROOT)}")


if __name__ == "__main__":
    main()
