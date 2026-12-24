import Image from 'next/image';
import type { CSSProperties } from 'react';

/** Keep the live registration attached to the cab, rather than baking it into shared artwork. */
export function TruckPhoto({ bulk, company = false, registration }: { bulk: boolean; company?: boolean; registration?: string | null }) {
  const src = company
    ? bulk ? '/products/bulk-cement-v-tanker.webp' : '/products/bagged-cement-truck.webp'
    : bulk ? '/products/distributor-bulk-tanker.webp' : '/products/distributor-bagged-truck.webp';
  return <span className="truck-photo" data-bulk={bulk} style={{ '--truck-ratio': bulk ? 2 : 3 } as CSSProperties}>
    <Image src={src} width={1774} height={bulk ? 887 : 591}
      alt={`${company ? 'Golden Cement company' : 'Distributor'} ${bulk ? 'bulk cement tanker' : 'bagged cement truck'}${registration ? `, ${registration}` : ''}`}
      sizes="(max-width: 640px) 90vw, 480px" />
    {registration ? <span className="truck-front-plate" aria-label={`Front registration plate ${registration}`}><span>{registration}</span></span> : null}
  </span>;
}
