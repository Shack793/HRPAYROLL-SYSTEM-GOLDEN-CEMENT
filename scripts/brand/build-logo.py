"""
Builds the Golden Cement wordmark (stacked), the one-line mark and the G monogram as SVG path data.

    python3 -m venv /tmp/brand && /tmp/brand/bin/pip install fonttools uharfbuzz
    /tmp/brand/bin/python scripts/brand/build-logo.py logo.json

The output feeds apps/finance-web/src/components/brand.tsx, apps/finance-web/src/app/icon.svg, the
Keycloak sign-in template (infra/keycloak/themes/pms/login/template.ftl, img/mark.svg) and the print PNG
in apps/finance-api/src/main/resources/brand/. Fonts: Great Vibes and Cinzel, SIL Open Font Licence.
"""
import json, sys
from pathlib import Path
HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
from shape import shape
F = str(HERE / "fonts") + "/"
SCRIPT, CAPS = F + "GreatVibes-Regular.ttf", F + "Cinzel[wght].ttf"
r = lambda v: round(v, 1)

# Stacked: "Golden" in script, "CEMENT" in spaced capitals beneath, gold rules either side.
g, gb, _ = shape(SCRIPT, "Golden", 100, 0, 100)
cap0, cb0, cadv = shape(CAPS, "CEMENT", 25, 0, 0, tracking=0.34, wght=600)
# tracking adds space after the last letter too: centre on the ink, not the advance
ink_w = cb0[2] - cb0[0]
cx = (gb[0] + gb[2]) / 2 - ink_w / 2 - cb0[0]
cap, cb, _ = shape(CAPS, "CEMENT", 25, cx, gb[3] + 30, tracking=0.34, wght=600)
rule_y = (cb[1] + cb[3]) / 2
pad = 4
x0, y0 = min(gb[0], cb[0] - 64) - pad, gb[1] - pad
x1, y1 = max(gb[2], cb[2] + 64) + pad, cb[3] + pad
stacked = {
    "viewBox": f"{r(x0)} {r(y0)} {r(x1 - x0)} {r(y1 - y0)}",
    "script": g, "caps": cap,
    "rules": f"M{r(cb[0] - 62)} {r(rule_y)}H{r(cb[0] - 14)}M{r(cb[2] + 14)} {r(rule_y)}H{r(cb[2] + 62)}",
    "ruleBox": [r(cb[0] - 62), r(rule_y), r(cb[2] + 62)],
}

# One line, both words in script.
l, lb, _ = shape(SCRIPT, "Golden Cement", 100, 0, 100)
line = {"viewBox": f"{r(lb[0] - pad)} {r(lb[1] - pad)} {r(lb[2] - lb[0] + 2 * pad)} {r(lb[3] - lb[1] + 2 * pad)}", "script": l}

# Monogram: the script G, centred optically in a 64 square.
G, Gb, _ = shape(SCRIPT, "G", 43, 0, 0)
w, h = Gb[2] - Gb[0], Gb[3] - Gb[1]
dx, dy = 32 - (Gb[0] + w / 2) + 1, 32.5 - (Gb[1] + h / 2)
G, Gb2, _ = shape(SCRIPT, "G", 43, dx, dy)
mono = {"viewBox": "0 0 64 64", "g": G, "bounds": [r(v) for v in Gb2]}

json.dump({"stacked": stacked, "line": line, "monogram": mono}, open(sys.argv[1] if len(sys.argv) > 1 else "logo.json", "w"), indent=1)
print("stacked", stacked["viewBox"], "| line", line["viewBox"], "| mono G bounds", mono["bounds"])
