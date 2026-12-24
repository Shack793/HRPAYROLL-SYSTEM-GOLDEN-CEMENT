"use client";

import Image from "next/image";
import * as React from "react";
import styles from "./bulk-tanker.module.css";

/** Photographic tanker on a studio plinth, with restrained pointer parallax. */
export function BulkTanker({ loaded = false }: { loaded?: boolean }) {
  const stage = React.useRef<HTMLDivElement>(null);
  const reset = () => {
    stage.current?.style.setProperty("--tanker-x", "0");
    stage.current?.style.setProperty("--tanker-y", "0");
  };

  return (
    <div ref={stage} className={styles.stage} data-loaded={loaded}
      onPointerMove={(event) => {
        if (event.pointerType !== "mouse") return;
        const bounds = event.currentTarget.getBoundingClientRect();
        event.currentTarget.style.setProperty("--tanker-x", String((event.clientX - bounds.left) / bounds.width * 2 - 1));
        event.currentTarget.style.setProperty("--tanker-y", String((event.clientY - bounds.top) / bounds.height * 2 - 1));
      }} onPointerLeave={reset} onPointerCancel={reset}>
      <div className={styles.halo} aria-hidden="true" />
      <Image src="/products/bulk-cement-v-tanker.webp" width={1774} height={887}
        alt="Golden Cement bulk cement tanker with a white cab, ivory V-shaped silo trailer and gold detailing"
        sizes="(max-width: 640px) 90vw, (max-width: 1024px) 45vw, 420px"
        className={styles.truck} />
    </div>
  );
}
