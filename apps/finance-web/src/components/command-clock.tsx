"use client";

import * as React from "react";

export function CommandClock() {
  const [now, setNow] = React.useState<Date | null>(null);
  const [hour12, setHour12] = React.useState(false);
  const zone = "Africa/Accra";

  React.useEffect(() => {
    try { setHour12(localStorage.getItem("pms-clock-format") === "12"); } catch { /* Storage is optional. */ }
    const tick = () => { if (!document.hidden) setNow(new Date()); };
    tick();
    const timer = window.setInterval(tick, 1000);
    document.addEventListener("visibilitychange", tick);
    return () => { window.clearInterval(timer); document.removeEventListener("visibilitychange", tick); };
  }, []);

  const parts = now ? new Intl.DateTimeFormat("en-GB", {
    timeZone: zone, hour: "2-digit", minute: "2-digit", second: "2-digit", hourCycle: hour12 ? "h12" : "h23",
  }).formatToParts(now) : [];
  const part = (type: Intl.DateTimeFormatPartTypes) => parts.find(p => p.type === type)?.value ?? "--";
  const offset = now ? new Intl.DateTimeFormat("en-GB", { timeZone: zone, timeZoneName: "shortOffset" }).formatToParts(now).find(p => p.type === "timeZoneName")?.value : "";
  const city = zone.split("/").at(-1)?.replaceAll("_", " ");
  const seconds = Number(part("second")) || 0;
  const minutes = Number(part("minute")) || 0;
  const hours = Number(part("hour")) || 0;
  const toggle = () => {
    setHour12(!hour12);
    try { localStorage.setItem("pms-clock-format", hour12 ? "24" : "12"); } catch { /* Keep the in-memory choice. */ }
  };

  return (
    <div className="command-clock" title="Ghana time · Africa/Accra">
      <svg className="command-clock-dial" viewBox="0 0 48 48" aria-hidden="true">
        <circle className="clock-face" cx="24" cy="24" r="22" />
        {[0, 90, 180, 270].map(angle => <path key={angle} d="M24 5v3" transform={`rotate(${angle} 24 24)`} className="clock-tick" />)}
        <path d="M24 24V13" transform={`rotate(${hours % 12 * 30 + minutes / 2} 24 24)`} className="clock-hour" />
        <path d="M24 24V8" transform={`rotate(${minutes * 6 + seconds / 10} 24 24)`} className="clock-minute" />
        <path d="M24 28V7" transform={`rotate(${seconds * 6} 24 24)`} className="clock-second" />
        <circle cx="24" cy="24" r="2" className="clock-pin" />
      </svg>
      <div className="min-w-0">
        <p className="clock-eyebrow"><span aria-hidden="true" />Ghana time</p>
        <div className="clock-reading" role="timer" aria-live="off" aria-label={now ? `Ghana time ${part("hour")}:${part("minute")}:${part("second")}${hour12 ? ` ${part("dayPeriod")}` : ""}` : "Loading Ghana time"}>
          <time dateTime={now?.toISOString()}>{part("hour")}<span className="clock-colon">:</span>{part("minute")}</time>
          <span className="clock-seconds">{part("second")}</span>
          {hour12 ? <span className="clock-period">{part("dayPeriod")}</span> : null}
        </div>
        <p className="clock-zone">{city}{offset ? ` · ${offset}` : ""}</p>
      </div>
      <button type="button" className="clock-format" onClick={toggle} aria-label={`Switch to ${hour12 ? "24" : "12"}-hour time`} title="Change time format">{hour12 ? "12h" : "24h"}</button>
    </div>
  );
}
