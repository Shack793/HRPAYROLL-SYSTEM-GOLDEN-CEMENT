"use client";

import * as React from "react";

/**
 * The plant scene beside the landing card, on wide screens only (from 1100px, like the Keycloak sign-in
 * page). Below that the brand band shows instead and the scene is never loaded, so phones skip its images.
 */
export function AuthScene() {
  const [wide, setWide] = React.useState(false);
  React.useEffect(() => {
    const query = window.matchMedia("(min-width: 1100px)");
    const update = () => setWide(query.matches);
    update();
    query.addEventListener("change", update);
    return () => query.removeEventListener("change", update);
  }, []);
  return (
    <div className="auth-scene" aria-hidden={!wide}>
      {wide ? <iframe className="auth-simulation" src="/operations/index.html" title="Interactive cement operations illustration" sandbox="allow-scripts" /> : null}
    </div>
  );
}
