"use client";

import { cn } from "@pms/ui";
import { FileText } from "lucide-react";
import { fileKind } from "@/lib/files";

export type SentFile = { id: string; filename: string; contentType: string };

const SHOWN = ["image/jpeg", "image/png", "image/webp"];

/**
 * Files someone already sent (a payment's proof, say): a thumbnail for each photo and a tile for each PDF, each opening
 * full size in a new tab. `href` gives the address of a file.
 */
export function SentFiles({ files, href, size = "md", label = "Attachments" }: { files: SentFile[]; href: (id: string) => string; size?: "sm" | "md"; label?: string }) {
  if (!files.length) return null;
  return (
    <ul className={cn("sent-files", size === "sm" && "is-small")} aria-label={label}>
      {files.map((f, i) => (
        <li key={f.id}>
          <a href={href(f.id)} target="_blank" rel="noopener" title={f.filename} aria-label={`Open ${f.filename} (${i + 1} of ${files.length})`}>
            <span className="sent-files-thumb" aria-hidden>
              {SHOWN.includes(f.contentType) ? <img src={href(f.id)} alt="" loading="lazy" /> : <span className="sent-files-doc"><FileText /><b>{fileKind(f.contentType)}</b></span>}
            </span>
            {size === "md" ? <span className="sent-files-name">{f.filename}</span> : null}
          </a>
        </li>
      ))}
    </ul>
  );
}
