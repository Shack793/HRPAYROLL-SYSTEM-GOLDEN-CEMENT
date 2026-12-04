"use client";

import * as React from "react";
import { financePath } from "@/lib/paths";

/**
 * The animated plant scene beside the public pages (welcome, unavailable, registration), on wide screens only, where the
 * side panel shows. Below that the frame is never created, so phones skip its images. It runs sandboxed, without access
 * to this page.
 */
export function PlantScene() {
  const [wide, setWide] = React.useState(false);
  const [ready, setReady] = React.useState(false);
  React.useEffect(() => {
    const query = window.matchMedia("(min-width: 1000px)");
    const update = () => setWide(query.matches);
    update();
    query.addEventListener("change", update);
    return () => query.removeEventListener("change", update);
  }, []);
  return (
    <aside className="auth-brand auth-scene" aria-label="Golden Cement plant">
      {wide ? (
        <iframe className="auth-scene-frame" data-ready={ready || undefined} onLoad={() => setReady(true)}
          src={financePath("/operations/index.html")} title="Golden Cement factory operations illustration" sandbox="allow-scripts" />
      ) : null}
    </aside>
  );
}
