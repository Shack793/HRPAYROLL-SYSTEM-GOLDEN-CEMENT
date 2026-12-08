"use client";

import { cn } from "@pms/ui";
import { FileText, ImagePlus, LoaderCircle, Plus, UploadCloud, X } from "lucide-react";
import * as React from "react";
import { addFiles, type FileRules, fileKind, fileSize, PROOF_RULES } from "@/lib/files";
import { shrinkImage } from "@/lib/shrink-image";

const PREVIEWABLE = ["image/jpeg", "image/png", "image/webp"];

/**
 * Choosing several photos or PDFs: a drop zone to tap or drop files into, then a tile for each with a preview, its
 * size and a remove button, and a tile to add more until the limit. Big photos are made smaller first, so several fit
 * in one upload; anything that can't be sent is named with the reason before the person presses Send.
 */
export function FileDrop({
  label, files, onChange, rules = PROOF_RULES, title = "Add photos or PDFs", hint, busy = false, progress, compact = false, disabled = false, id,
}: {
  label: React.ReactNode;
  files: File[];
  onChange: (files: File[]) => void;
  rules?: FileRules;
  /** The empty zone's headline: "Add photos or PDFs of the bank slip". */
  title?: React.ReactNode;
  /** Under the label, such as "Both sides of the card". */
  hint?: React.ReactNode;
  /** Sending: files can't be changed, and the progress shows. */
  busy?: boolean;
  progress?: number | null;
  /** A one-line zone, for forms with several of these. */
  compact?: boolean;
  disabled?: boolean;
  id?: string;
}) {
  const input = React.useRef<HTMLInputElement>(null);
  const reactId = React.useId();
  const base = id ?? `drop${reactId.replace(/:/g, "")}`;
  const [over, setOver] = React.useState(false);
  const [preparing, setPreparing] = React.useState(false);
  const [errors, setErrors] = React.useState<string[]>([]);
  const thumbs = useThumbs(files);
  const locked = busy || disabled;
  const room = files.length < rules.max;
  const total = files.reduce((sum, f) => sum + f.size, 0);

  React.useEffect(() => { if (!files.length) setErrors([]); }, [files.length]);

  const take = async (picked: File[]) => {
    if (!picked.length || locked) return;
    setPreparing(true);
    try {
      const ready = await Promise.all(picked.map((f) => shrinkImage(f)));
      const out = addFiles(files, ready, rules);
      setErrors(out.errors);
      if (out.files.length !== files.length) onChange(out.files);
    } finally {
      setPreparing(false);
    }
  };
  const choose = () => { if (!locked) input.current?.click(); };
  const remove = (f: File) => { setErrors([]); onChange(files.filter((x) => x !== f)); };
  const dropProps = {
    onDragOver: (e: React.DragEvent) => { if (locked) return; e.preventDefault(); setOver(true); },
    onDragLeave: (e: React.DragEvent) => { if (!e.currentTarget.contains(e.relatedTarget as Node | null)) setOver(false); },
    onDrop: (e: React.DragEvent) => { e.preventDefault(); setOver(false); void take(Array.from(e.dataTransfer.files ?? [])); },
  };
  const types = rules.accept.filter((t) => t !== "image/webp").map(fileKind).map((k) => k === "JPEG" ? "JPG" : k);

  return (
    <div className={cn("filedrop", compact && "is-compact")} {...dropProps}>
      <div className="filedrop-head">
        <span className="filedrop-label" id={`${base}-label`}>{label}</span>
        {files.length ? <span className="filedrop-count tabular" aria-live="polite">{files.length} of {rules.max} · {fileSize(total)}</span> : null}
      </div>
      {hint ? <p className="filedrop-hint" id={`${base}-hint`}>{hint}</p> : null}
      <input ref={input} type="file" multiple className="sr-only" tabIndex={-1} aria-hidden accept={rules.accept.join(",")} disabled={locked}
        onChange={(e) => { void take(Array.from(e.target.files ?? [])); e.target.value = ""; }} />

      {files.length ? (
        <ul className={cn("filedrop-grid", over && "is-over", busy && "is-busy")} aria-labelledby={`${base}-label`}>
          {files.map((f, i) => (
            <li key={`${f.name}-${f.size}-${f.lastModified}-${i}`} className="filedrop-tile">
              <span className="filedrop-thumb" aria-hidden>
                {thumbs.get(f) ? <img src={thumbs.get(f)} alt="" /> : <span className="filedrop-doc"><FileText /><b>{fileKind(f.type)}</b></span>}
              </span>
              <span className="filedrop-name" title={f.name}>{f.name}</span>
              <span className="filedrop-meta">{fileKind(f.type)} · {fileSize(f.size)}</span>
              {locked ? null : (
                <button type="button" className="filedrop-remove" aria-label={`Remove ${f.name}`} onClick={() => remove(f)}><X /></button>
              )}
            </li>
          ))}
          {room && !locked ? (
            <li className="filedrop-tile is-add">
              <button type="button" onClick={choose} aria-describedby={`${base}-label`} disabled={preparing}>
                {preparing ? <LoaderCircle className="animate-spin motion-reduce:animate-none" aria-hidden /> : <Plus aria-hidden />}
                <span>{preparing ? "Preparing…" : over ? "Drop to add" : "Add more"}</span>
                <small className="tabular">{rules.max - files.length} more allowed</small>
              </button>
            </li>
          ) : null}
        </ul>
      ) : (
        <button type="button" className={cn("filedrop-zone", over && "is-over", errors.length > 0 && "is-bad")} onClick={choose} disabled={locked || preparing}
          aria-labelledby={`${base}-label ${base}-title`} aria-describedby={errors.length ? `${base}-errors` : hint ? `${base}-hint` : undefined}>
          <span className="filedrop-zone-icon" aria-hidden>{preparing ? <LoaderCircle className="animate-spin motion-reduce:animate-none" /> : compact ? <ImagePlus /> : <UploadCloud />}</span>
          <span className="filedrop-zone-text">
            <span className="filedrop-zone-title" id={`${base}-title`}>{preparing ? "Preparing your files…" : over ? "Drop them here" : title}</span>
            <span className="filedrop-zone-sub">{compact ? `Up to ${rules.max} · ${fileSize(rules.maxBytes)} each` : "Tap to choose files, or drag them here"}</span>
          </span>
          {compact ? <span className="filedrop-zone-cta">Choose files</span> : (
            <span className="filedrop-types" aria-hidden>{types.map((t) => <i key={t}>{t}</i>)}<em>up to {rules.max} files · {fileSize(rules.maxBytes)} each</em></span>
          )}
        </button>
      )}

      {busy && progress != null ? (
        <div className="filedrop-progress" role="progressbar" aria-label="Sending your files" aria-valuenow={progress} aria-valuemin={0} aria-valuemax={100}>
          <span style={{ width: `${progress}%` }} />
          <b className="tabular">Sending · {progress}%</b>
        </div>
      ) : null}
      {errors.length ? (
        <ul className="filedrop-errors" id={`${base}-errors`} role="alert">{errors.map((e) => <li key={e}>{e}</li>)}</ul>
      ) : null}
    </div>
  );
}

/** A preview address for each photo, released when the photos change or the picker goes away. */
function useThumbs(files: File[]) {
  const [urls, setUrls] = React.useState<Map<File, string>>(() => new Map());
  React.useEffect(() => {
    const next = new Map<File, string>();
    for (const f of files) if (PREVIEWABLE.includes(f.type)) next.set(f, URL.createObjectURL(f));
    setUrls(next);
    return () => next.forEach((u) => URL.revokeObjectURL(u));
  }, [files]);
  return urls;
}
