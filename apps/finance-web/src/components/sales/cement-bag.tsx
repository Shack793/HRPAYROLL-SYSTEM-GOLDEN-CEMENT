"use client";

import { cn } from "@pms/ui";
import * as React from "react";

/** Strength class colours on the bag's ribbon: 32.5 green, 42.5 red, 52.5 blue. */
const RIBBON: Record<string, [string, string]> = {
  "32.5": ["#1f7a4a", "#0f4f2e"],
  "42.5": ["#b3261e", "#7a1410"],
  "52.5": ["#1d4f9c", "#10306a"],
};

/** "Cement CEM II/A-L 42.5R, 50 kg bag" → type CEM II/A-L, class 42.5R. */
export function cementGrade(name: string): { type: string; strength: string } {
  const m = name.match(/(CEM\s+[IVX]+(?:\/[AB](?:-[A-Z]+)?)?)\s+(\d{2}\.\d\s?[RN]?)/i);
  return m ? { type: m[1].toUpperCase().replace(/\s+/g, " "), strength: m[2].replace(/\s/g, "").toUpperCase() } : { type: "CEMENT", strength: "" };
}

const SHAPE = "M22 31 Q20 22 29 20 C70 14 130 14 171 20 Q180 22 178 31 C186 92 186 168 178 221 Q177 230 169 231 C130 237 70 237 31 231 Q23 230 22 221 C14 168 14 92 22 31 Z";

/**
 * A Golden Cement bag, drawn: kraft paper with grain, pillowed by the cement inside, the eagle and the wordmark,
 * the strength class on its ribbon and the 50 kg seal. It tilts toward the pointer with a moving sheen, settles
 * with a puff of dust when tapped, and stacks up as bags are added ({@code stack}, 0–3).
 */
export function CementBag({ name, kg = 50, stack = 0, bump = 0, className }: {
  name: string;
  kg?: number;
  stack?: number;
  /** Changes when the quantity changes: the bag drops into place. */
  bump?: number;
  className?: string;
}) {
  const raw = React.useId();
  const id = (s: string) => `cb${raw.replace(/[^a-zA-Z0-9]/g, "")}-${s}`;
  const { type, strength } = cementGrade(name);
  const [c1, c2] = RIBBON[strength.slice(0, 4)] ?? ["#8f611a", "#5e3d0c"];
  const kind = /CEM\s+I(?![IV])/i.test(type) ? "PORTLAND CEMENT" : /-L|-LL/i.test(type) ? "PORTLAND-LIMESTONE CEMENT" : "COMPOSITE CEMENT";
  const box = React.useRef<HTMLDivElement>(null);
  const [thump, setThump] = React.useState(0);
  const [drop, setDrop] = React.useState(false);
  const first = React.useRef(true);

  React.useEffect(() => {
    if (first.current) { first.current = false; return; }
    setDrop(true);
    const t = setTimeout(() => setDrop(false), 520);
    return () => clearTimeout(t);
  }, [bump]);

  const move = (e: React.PointerEvent) => {
    const el = box.current;
    if (!el) return;
    const r = el.getBoundingClientRect();
    const x = Math.max(-1, Math.min(1, ((e.clientX - r.left) / r.width) * 2 - 1));
    const y = Math.max(-1, Math.min(1, ((e.clientY - r.top) / r.height) * 2 - 1));
    el.style.setProperty("--cb-x", x.toFixed(3));
    el.style.setProperty("--cb-y", y.toFixed(3));
  };
  const leave = () => {
    box.current?.style.setProperty("--cb-x", "0");
    box.current?.style.setProperty("--cb-y", "0");
  };
  const behind = Math.max(0, Math.min(3, Math.floor(stack)));

  return (
    <div ref={box} className={cn("cbag", drop && "is-drop", className)} onPointerMove={move} onPointerLeave={leave}
      onClick={() => setThump((n) => n + 1)} role="img" aria-label={`Golden Cement ${type} ${strength}, ${kg} kg bag`}>
      <svg viewBox="-6 -24 232 290" className="cbag-svg" aria-hidden focusable="false">
        <defs>
          <clipPath id={id("clip")}><path d={SHAPE} /></clipPath>
          <linearGradient id={id("paper")} x1="0" y1="0" x2="0" y2="1">
            <stop offset="0" stopColor="#f7f0df" />
            <stop offset=".55" stopColor="#efe4c9" />
            <stop offset="1" stopColor="#e2d2ae" />
          </linearGradient>
          <linearGradient id={id("band")} x1="0" y1="0" x2="1" y2="1">
            <stop offset="0" stopColor="#3b2715" />
            <stop offset=".5" stopColor="#2a1a0c" />
            <stop offset="1" stopColor="#1b1007" />
          </linearGradient>
          <linearGradient id={id("gold")} x1="0" y1="0" x2="1" y2="0">
            <stop offset="0" stopColor="#8a5c14" />
            <stop offset=".22" stopColor="#e7c46c" />
            <stop offset=".5" stopColor="#fff0bf" />
            <stop offset=".78" stopColor="#d6a845" />
            <stop offset="1" stopColor="#8a5c14" />
          </linearGradient>
          <linearGradient id={id("goldText")} x1="0" y1="0" x2="0" y2="1">
            <stop offset="0" stopColor="#fff2c4" />
            <stop offset=".45" stopColor="#e9c46a" />
            <stop offset="1" stopColor="#a8761f" />
          </linearGradient>
          <linearGradient id={id("ribbon")} x1="0" y1="0" x2="0" y2="1">
            <stop offset="0" stopColor={c1} />
            <stop offset="1" stopColor={c2} />
          </linearGradient>
          <radialGradient id={id("seal")} cx=".35" cy=".3" r=".8">
            <stop offset="0" stopColor="#fff3c9" />
            <stop offset=".45" stopColor="#e2b553" />
            <stop offset="1" stopColor="#8a5c14" />
          </radialGradient>
          <radialGradient id={id("volume")} cx=".5" cy=".46" r=".62">
            <stop offset="0" stopColor="#ffffff" stopOpacity=".26" />
            <stop offset=".55" stopColor="#ffffff" stopOpacity="0" />
            <stop offset="1" stopColor="#000000" stopOpacity=".34" />
          </radialGradient>
          <linearGradient id={id("sides")} x1="0" y1="0" x2="1" y2="0">
            <stop offset="0" stopColor="#000" stopOpacity=".32" />
            <stop offset=".1" stopColor="#000" stopOpacity="0" />
            <stop offset=".88" stopColor="#000" stopOpacity="0" />
            <stop offset="1" stopColor="#000" stopOpacity=".38" />
          </linearGradient>
          <linearGradient id={id("ends")} x1="0" y1="0" x2="0" y2="1">
            <stop offset="0" stopColor="#fff" stopOpacity=".18" />
            <stop offset=".08" stopColor="#fff" stopOpacity="0" />
            <stop offset=".9" stopColor="#000" stopOpacity="0" />
            <stop offset="1" stopColor="#000" stopOpacity=".3" />
          </linearGradient>
          <radialGradient id={id("sheen")}>
            <stop offset="0" stopColor="#fff" stopOpacity=".55" />
            <stop offset=".6" stopColor="#fff" stopOpacity=".08" />
            <stop offset="1" stopColor="#fff" stopOpacity="0" />
          </radialGradient>
          <filter id={id("grain")} x="0" y="0" width="100%" height="100%">
            <feTurbulence type="fractalNoise" baseFrequency=".9" numOctaves="2" seed="7" result="n" />
            <feColorMatrix in="n" type="matrix" values="0 0 0 0 .32  0 0 0 0 .24  0 0 0 0 .14  0 0 0 .55 0" />
          </filter>
          <filter id={id("weave")} x="0" y="0" width="100%" height="100%">
            <feTurbulence type="turbulence" baseFrequency=".02 .9" numOctaves="1" seed="3" result="w" />
            <feColorMatrix in="w" type="matrix" values="0 0 0 0 1  0 0 0 0 1  0 0 0 0 1  0 0 0 .18 0" />
          </filter>
          <filter id={id("soft")} x="-30%" y="-80%" width="160%" height="260%"><feGaussianBlur stdDeviation="5" /></filter>
          <filter id={id("lift")} x="-20%" y="-20%" width="140%" height="140%">
            <feDropShadow dx="0" dy="1.2" stdDeviation="1.2" floodColor="#1b1007" floodOpacity=".45" />
          </filter>
        </defs>

        <ellipse className="cbag-floor" cx="100" cy="242" rx="74" ry="8" fill="#1b1007" opacity=".38" filter={`url(#${id("soft")})`} />

        {Array.from({ length: behind }, (_, i) => behind - i).map((n) => (
          <g key={n} className="cbag-back" style={{ transform: `translate(${n * 9}px, ${-n * 8}px)` }}>
            <path d={SHAPE} fill={`url(#${id("paper")})`} />
            <path d={SHAPE} fill="#000" opacity={0.14 + n * 0.06} />
            <g clipPath={`url(#${id("clip")})`}>
              <rect x="0" y="0" width="200" height="64" fill={`url(#${id("band")})`} />
              <rect x="0" y="204" width="200" height="40" fill={`url(#${id("band")})`} />
              <rect x="0" y="0" width="200" height="250" fill={`url(#${id("volume")})`} />
            </g>
            <path d={SHAPE} fill="none" stroke="#1b1007" strokeOpacity=".35" strokeWidth=".8" />
          </g>
        ))}

        <g key={`front${thump}`} className={cn("cbag-front", thump > 0 && "is-thump")}>
          <path d={SHAPE} fill={`url(#${id("paper")})`} />
          <g clipPath={`url(#${id("clip")})`}>
            {/* Header and foot bands */}
            <rect x="0" y="0" width="200" height="64" fill={`url(#${id("band")})`} />
            <rect x="0" y="62.5" width="200" height="3.2" fill={`url(#${id("gold")})`} />
            <rect x="0" y="65.7" width="200" height=".7" fill="#fff6d8" opacity=".55" />
            <rect x="0" y="203" width="200" height="2.4" fill={`url(#${id("gold")})`} />
            <rect x="0" y="205.4" width="200" height="40" fill={`url(#${id("band")})`} />

            {/* Wordmark */}
            <text x="100" y="41" textAnchor="middle" textLength="122" lengthAdjust="spacingAndGlyphs" className="cbag-word" fill={`url(#${id("goldText")})`} filter={`url(#${id("lift")})`}>GOLDEN CEMENT</text>
            <text x="100" y="53" textAnchor="middle" className="cbag-sub" fill="#e9c46a" opacity=".85">GHANA LTD · TSOPOLI</text>
            <path d="M46 46.5 H68 M132 46.5 H154" stroke={`url(#${id("gold")})`} strokeWidth=".9" opacity=".7" />

            {/* The eagle */}
            <image href="/brand/golden-cement-eagle.webp" x="52" y="70" width="96" height="80" preserveAspectRatio="xMidYMid meet" filter={`url(#${id("lift")})`} />

            {/* Strength class ribbon, curved with the bag */}
            <path d="M0 154 C60 150 140 150 200 154 L200 178 C140 174 60 174 0 178 Z" fill={`url(#${id("ribbon")})`} />
            <path d="M0 154 C60 150 140 150 200 154" stroke="#fff" strokeOpacity=".35" strokeWidth=".8" fill="none" />
            <path d="M0 178 C60 174 140 174 200 178" stroke="#000" strokeOpacity=".3" strokeWidth=".8" fill="none" />
            <text x="100" y="168.5" textAnchor="middle" className="cbag-grade" fill="#fff">
              <tspan className="cbag-type">{type}</tspan>
              <tspan dx="6" className="cbag-strength">{strength}</tspan>
            </text>

            {/* Use and care line */}
            <text x="38" y="194" className="cbag-fine" fill="#5b4220" textLength={kind.length > 16 ? 96 : undefined} lengthAdjust="spacingAndGlyphs">{kind}</text>
            <text x="38" y="200" className="cbag-micro" fill="#7a5e35">GS EN 197-1 · KEEP DRY</text>

            {/* Foot */}
            <text x="100" y="221" textAnchor="middle" className="cbag-foot" fill="#e9c46a">GOLDEN CEMENT GHANA LTD.</text>
            <text x="100" y="228.5" textAnchor="middle" className="cbag-micro" fill="#cfa041" opacity=".8">TSOPOLI · GREATER ACCRA · GHANA</text>

            {/* Paper: woven grain, volume, edges */}
            <rect x="0" y="0" width="200" height="250" filter={`url(#${id("grain")})`} opacity=".55" style={{ mixBlendMode: "multiply" }} />
            <rect x="0" y="0" width="200" height="250" filter={`url(#${id("weave")})`} opacity=".5" style={{ mixBlendMode: "soft-light" }} />
            <rect x="0" y="0" width="200" height="250" fill={`url(#${id("volume")})`} />
            <rect x="0" y="0" width="200" height="250" fill={`url(#${id("sides")})`} />
            <rect x="0" y="0" width="200" height="250" fill={`url(#${id("ends")})`} />

            {/* Creases where the cement settled */}
            <g fill="none" strokeLinecap="round">
              <path d="M30 70 C38 110 34 150 40 196" stroke="#000" strokeOpacity=".09" strokeWidth="2.2" />
              <path d="M31.5 70 C39.5 110 35.5 150 41.5 196" stroke="#fff" strokeOpacity=".22" strokeWidth="1" />
              <path d="M168 76 C162 118 167 160 160 200" stroke="#000" strokeOpacity=".1" strokeWidth="2.4" />
              <path d="M166.6 76 C160.6 118 165.6 160 158.6 200" stroke="#fff" strokeOpacity=".2" strokeWidth="1" />
              <path d="M56 226 C80 219 120 219 146 227" stroke="#000" strokeOpacity=".16" strokeWidth="1.6" />
              <path d="M60 28 C90 33 112 33 142 27" stroke="#fff" strokeOpacity=".12" strokeWidth="1.4" />
            </g>

            {/* Pasted ends: crimp lines */}
            <path d="M28 25.5 C70 20 130 20 172 25.5" fill="none" stroke="#e9c46a" strokeOpacity=".5" strokeWidth=".7" strokeDasharray="2.2 1.6" />
            <path d="M30 226.5 C70 231 130 231 170 226.5" fill="none" stroke="#e9c46a" strokeOpacity=".45" strokeWidth=".7" strokeDasharray="2.2 1.6" />

            {/* Sheen that follows the pointer */}
            <ellipse className="cbag-sheen" cx="100" cy="110" rx="80" ry="64" fill={`url(#${id("sheen")})`} />
          </g>

          {/* Valve sleeve at the top corner */}
          <path d="M19 27 L31 19 L35.5 28.5 L23 34.5 Z" fill="#d9c79f" />
          <path d="M19 27 L31 19 L35.5 28.5 L23 34.5 Z" fill="#000" opacity=".12" />
          <path d="M31 19 L35.5 28.5" stroke="#fff" strokeOpacity=".5" strokeWidth=".7" />
          <path d="M23 34.5 L35.5 28.5" stroke="#000" strokeOpacity=".25" strokeWidth=".7" />

          {/* 50 kg seal */}
          <g className="cbag-seal" transform="translate(158 190)">
            <circle r="17.5" fill="#1b1007" opacity=".35" transform="translate(.8 1.4)" />
            <circle r="17" fill={`url(#${id("seal")})`} />
            <circle r="14" fill="none" stroke="#7c5310" strokeWidth=".8" strokeDasharray="1.1 1.1" />
            <circle r="17" fill="none" stroke="#fff3c9" strokeOpacity=".7" strokeWidth=".6" />
            <text y="3.2" textAnchor="middle" className="cbag-kg" fill="#3b2715">{kg}</text>
            <text y="10.5" textAnchor="middle" className="cbag-kgu" fill="#3b2715">KG NET</text>
          </g>

          <path d={SHAPE} fill="none" stroke="#1b1007" strokeOpacity=".42" strokeWidth=".9" />
          <path d={SHAPE} fill="none" stroke="#fff" strokeOpacity=".22" strokeWidth=".6" transform="translate(.6 .6) scale(.994)" />
        </g>

        {thump ? (
          <g key={thump} className="cbag-dust" aria-hidden>
            {[[-58, 0.9], [-40, 1.2], [-20, 0.8], [0, 1.3], [22, 0.9], [44, 1.1], [62, 0.8]].map(([dx, s], i) => (
              <circle key={i} cx={100 + dx} cy="238" r={3.2 * s} fill="#c9b48c" style={{ ["--dx" as string]: `${dx * 0.5}px`, animationDelay: `${i * 18}ms` }} />
            ))}
          </g>
        ) : null}
      </svg>
    </div>
  );
}
