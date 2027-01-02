"use client";

import * as React from "react";
import { Dialog, Popover } from "radix-ui";
import {
  AlertCircle,
  ArrowUpRight,
  CheckCheck,
  ChevronDown,
  CircleDot,
  CloudCheck,
  Eye,
  FileText,
  LayoutTemplate,
  Link2,
  List,
  ListOrdered,
  LoaderCircle,
  Maximize2,
  Minimize2,
  Paperclip,
  PenLine,
  Plus,
  RotateCcw,
  Save,
  Send,
  ShieldCheck,
  Signature,
  Trash2,
  UploadCloud,
  Users,
  X,
} from "lucide-react";
import { Button, cn, LAYERS } from "@pms/ui";
import { api } from "@/lib/api";
import {
  attachmentMentioned,
  attachmentProblem,
  ATTACHMENT_LIMIT,
  formatFileSize,
  MAIL_TEMPLATES,
  RECIPIENT_FIELDS,
  recipientCount,
  recipientErrors,
  splitRecipients,
  validRecipient,
  type MailAttachment,
  type MailDraft,
  type MailPerson,
  type RecipientFieldName,
} from "@/lib/mail-compose";
import styles from "./mail-composer.module.css";

const ROOT = "/api/v1/mail";
/** The same path, for the mailbox being written from (one's own, or a shared one such as Accounts). */
const inBox = (path: string, box?: string) =>
  !box || box === "me" ? path : `${path}${path.includes("?") ? "&" : "?"}mailbox=${encodeURIComponent(box)}`;
const seg = (id: string) => encodeURIComponent(id);
type Initial = { id?: string; draft: MailDraft; files: MailAttachment[] };
type Props = {
  initial: Initial;
  mailbox?: MailPerson;
  /** Which mailbox this is written from: "me", or a shared one's key. */
  mailboxKey?: string;
  people: MailPerson[];
  domainConfigured: boolean;
  deliveryEnabled: boolean;
  onClose: () => void;
  onSent: (id: string) => void;
  onSaved: () => void;
};
type Upload = {
  key: string;
  file: File;
  state: "waiting" | "uploading" | "failed";
  error?: string;
};
type RecipientHandle = { flush: () => string; focus: () => void };
const errorText = (error: unknown) =>
  error instanceof Error ? error.message : "Please try again.";

export function MailComposer({
  initial,
  mailbox,
  mailboxKey,
  people,
  domainConfigured,
  deliveryEnabled,
  onClose,
  onSent,
  onSaved,
}: Props) {
  const [draft, setDraft] = React.useState(initial.draft);
  const latest = React.useRef(initial.draft);
  const id = React.useRef(initial.id);
  const savedValue = React.useRef(
    initial.id ? JSON.stringify(initial.draft) : "",
  );
  const saveQueue = React.useRef<Promise<unknown>>(Promise.resolve());
  const alive = React.useRef(true);
  const notified = React.useRef(onSaved);
  notified.current = onSaved;
  const [saveState, setSaveState] = React.useState<
    "idle" | "changed" | "saving" | "saved" | "error"
  >(initial.id ? "saved" : "idle");
  const [files, setFiles] = React.useState(initial.files);
  const fileRef = React.useRef(initial.files);
  const [uploads, setUploads] = React.useState<Upload[]>([]);
  const uploadsRef = React.useRef<Upload[]>([]);
  const uploadRunning = React.useRef(false);
  const [error, setError] = React.useState("");
  const [expanded, setExpanded] = React.useState(false);
  const [preview, setPreview] = React.useState(false);
  const [showCc, setShowCc] = React.useState(!!initial.draft.cc);
  const [showBcc, setShowBcc] = React.useState(!!initial.draft.bcc);
  const [committing, setCommitting] = React.useState(false);
  const committingRef = React.useRef(false);
  const [review, setReview] = React.useState(false);
  const [discard, setDiscard] = React.useState(false);
  const [dragging, setDragging] = React.useState(false);
  const dragDepth = React.useRef(0);
  const [pending, setPending] = React.useState<
    Record<RecipientFieldName, string>
  >({ recipients: "", cc: "", bcc: "" });
  const fields = React.useRef<
    Partial<Record<RecipientFieldName, RecipientHandle | null>>
  >({});
  const editor = React.useRef<HTMLTextAreaElement>(null);
  const form = React.useRef<HTMLFormElement>(null);
  const [link, setLink] = React.useState("");
  const [linkOpen, setLinkOpen] = React.useState(false);
  const [templateOpen, setTemplateOpen] = React.useState(false);
  const signature = mailbox?.signature.trim() ?? "";
  const words = draft.body.trim() ? draft.body.trim().split(/\s+/).length : 0;
  const count = recipientCount(draft);
  const invalid = recipientErrors(draft);
  const uploadBusy = uploads.some((item) => item.state !== "failed");
  const hasFailedUpload = uploads.some((item) => item.state === "failed");
  const edited =
    JSON.stringify(draft) !== savedValue.current ||
    Object.values(pending).some(Boolean);
  const meaningful = !!(
    draft.recipients ||
    draft.cc ||
    draft.bcc ||
    draft.subject ||
    (draft.body.trim() && draft.body.trim() !== signature) ||
    files.length
  );
  const savedLabel =
    saveState === "saving"
      ? "Saving draft…"
      : saveState === "error"
        ? "Draft not saved"
        : edited && meaningful
          ? "Unsaved changes"
          : id.current
            ? "Draft saved"
            : "Drafts save automatically";

  React.useEffect(() => {
    alive.current = true;
    return () => {
      alive.current = false;
    };
  }, []);
  React.useLayoutEffect(() => {
    const resize = () => {
      const element = editor.current;
      if (!element) return;
      element.style.height = "auto";
      if (!expanded)
        element.style.height = `${Math.min(420, element.scrollHeight + 2)}px`;
    };
    resize();
    window.addEventListener("resize", resize);
    return () => window.removeEventListener("resize", resize);
  }, [draft.body, expanded, preview]);
  const update = React.useCallback((change: Partial<MailDraft>) => {
    const next = { ...latest.current, ...change };
    latest.current = next;
    setDraft(next);
    setSaveState("changed");
    setReview(false);
    setError("");
  }, []);
  const save = React.useCallback((snapshot = { ...latest.current }) => {
    const payload = JSON.stringify(snapshot);
    const work = saveQueue.current.then(async () => {
      if (recipientErrors(snapshot).length)
        throw new Error(
          "Correct the highlighted email addresses before saving.",
        );
      if (recipientCount(snapshot) > 50)
        throw new Error("Send to no more than 50 people per message.");
      if (savedValue.current === payload && id.current) return id.current;
      if (alive.current) setSaveState("saving");
      const result = await api<{ id: string }>(
        inBox(id.current ? `${ROOT}/drafts/${seg(id.current)}` : `${ROOT}/drafts`, mailboxKey),
        { method: id.current ? "PUT" : "POST", body: snapshot },
      );
      id.current = result.id;
      savedValue.current = payload;
      if (alive.current) {
        setSaveState(
          JSON.stringify(latest.current) === payload ? "saved" : "changed",
        );
        notified.current();
      }
      return result.id;
    });
    saveQueue.current = work.catch(() => undefined);
    return work.catch((error) => {
      if (alive.current) setSaveState("error");
      throw error;
    });
  }, []);
  React.useEffect(() => {
    if (
      !meaningful ||
      !edited ||
      invalid.length ||
      Object.values(pending).some(Boolean) ||
      committingRef.current ||
      hasFailedUpload
    )
      return;
    const timer = setTimeout(() => {
      if (!committingRef.current) void save().catch(() => undefined);
    }, 1200);
    return () => clearTimeout(timer);
  }, [
    draft,
    pending,
    meaningful,
    edited,
    invalid.length,
    save,
    hasFailedUpload,
  ]);
  React.useEffect(() => {
    if (
      !(edited && (meaningful || Object.values(pending).some(Boolean))) &&
      !uploadBusy &&
      !hasFailedUpload
    )
      return;
    const leave = (event: BeforeUnloadEvent) => event.preventDefault();
    window.addEventListener("beforeunload", leave);
    return () => window.removeEventListener("beforeunload", leave);
  }, [edited, meaningful, pending, uploadBusy, hasFailedUpload]);

  function flushRecipients() {
    for (const field of RECIPIENT_FIELDS) fields.current[field]?.flush();
    return { ...latest.current };
  }
  async function persist() {
    try {
      const result = await save(flushRecipients());
      setError("");
      return result;
    } catch (error) {
      setError(errorText(error));
      throw error;
    }
  }
  async function close() {
    if (committingRef.current || uploadRunning.current) return;
    if (hasFailedUpload) {
      setError(
        "An attachment has not uploaded. Retry or remove it before closing.",
      );
      return;
    }
    if (!meaningful && !Object.values(pending).some(Boolean) && !id.current) {
      onClose();
      return;
    }
    committingRef.current = true;
    setCommitting(true);
    try {
      await persist();
      onClose();
    } catch {
      /* Keep the draft open and show the actual error. */
    } finally {
      committingRef.current = false;
      if (alive.current) setCommitting(false);
    }
  }
  async function send(skipReview = false) {
    if (committingRef.current || uploadRunning.current) return;
    const current = flushRecipients();
    if (!domainConfigured) {
      setError(
        "Your company email domain is not configured yet. Your draft can still be saved.",
      );
      return;
    }
    if (
      !recipientCount(current) ||
      recipientErrors(current).length ||
      recipientCount(current) > 50
    ) {
      setError(
        !recipientCount(current)
          ? "Add at least one recipient before sending."
          : "Check the highlighted addresses and the 50-recipient limit.",
      );
      fields.current.recipients?.focus();
      return;
    }
    if (hasFailedUpload) {
      setError(
        "Retry or remove the attachment that did not upload before sending.",
      );
      return;
    }
    if (
      !skipReview &&
      (!current.subject.trim() ||
        (attachmentMentioned(current.body) && !fileRef.current.length))
    ) {
      setReview(true);
      return;
    }
    committingRef.current = true;
    setCommitting(true);
    setError("");
    try {
      const draftId = await save(current);
      await api(inBox(`${ROOT}/messages/${seg(draftId)}/send`, mailboxKey), { method: "POST" });
      onSent(draftId);
    } catch (error) {
      setError(errorText(error));
    } finally {
      committingRef.current = false;
      if (alive.current) setCommitting(false);
    }
  }
  function setUploadItems(next: Upload[]) {
    uploadsRef.current = next;
    setUploads(next);
  }
  async function drainUploads() {
    if (uploadRunning.current) return;
    uploadRunning.current = true;
    try {
      for (;;) {
        const item = uploadsRef.current.find(
          (item) => item.state === "waiting",
        );
        if (!item) break;
        setUploadItems(
          uploadsRef.current.map((value) =>
            value.key === item.key
              ? { ...value, state: "uploading", error: undefined }
              : value,
          ),
        );
        try {
          const draftId = await save(flushRecipients());
          const body = new FormData();
          body.append("file", item.file);
          const added = await api<MailAttachment>(
            inBox(`${ROOT}/drafts/${seg(draftId)}/attachments`, mailboxKey),
            { body },
          );
          fileRef.current = [...fileRef.current, added];
          setFiles(fileRef.current);
          setUploadItems(
            uploadsRef.current.filter((value) => value.key !== item.key),
          );
          notified.current();
        } catch (error) {
          setUploadItems(
            uploadsRef.current.map((value) =>
              value.key === item.key
                ? { ...value, state: "failed", error: errorText(error) }
                : value,
            ),
          );
        }
      }
    } finally {
      uploadRunning.current = false;
    }
  }
  function attach(picked: File[]) {
    if (!picked.length || committingRef.current) return;
    const problem = attachmentProblem(picked, [
      ...fileRef.current,
      ...uploadsRef.current.map((item) => ({ size: item.file.size })),
    ]);
    if (problem) {
      setError(problem);
      return;
    }
    setError("");
    setReview(false);
    setUploadItems([
      ...uploadsRef.current,
      ...picked.map((file) => ({
        key: crypto.randomUUID(),
        file,
        state: "waiting" as const,
      })),
    ]);
    void drainUploads();
  }
  async function removeFile(file: MailAttachment) {
    if (!id.current || committingRef.current || uploadRunning.current) return;
    committingRef.current = true;
    setCommitting(true);
    try {
      await api(inBox(`${ROOT}/drafts/${seg(id.current)}/attachments/${seg(file.id)}`, mailboxKey), {
        method: "DELETE",
      });
      fileRef.current = fileRef.current.filter((item) => item.id !== file.id);
      setFiles(fileRef.current);
      notified.current();
    } catch (error) {
      setError(errorText(error));
    } finally {
      committingRef.current = false;
      if (alive.current) setCommitting(false);
    }
  }
  async function discardDraft() {
    if (committingRef.current || uploadRunning.current) return;
    committingRef.current = true;
    setCommitting(true);
    try {
      await saveQueue.current;
      if (id.current)
        await api(inBox(`${ROOT}/messages/${seg(id.current)}`, mailboxKey), {
          method: "PATCH",
          body: { folder: "TRASH" },
        });
      notified.current();
      onClose();
    } catch (error) {
      setError(errorText(error));
      setDiscard(false);
    } finally {
      committingRef.current = false;
      if (alive.current) setCommitting(false);
    }
  }
  function insertText(text: string, linePrefix = false) {
    const el = editor.current;
    const start = el?.selectionStart ?? latest.current.body.length;
    const end = el?.selectionEnd ?? start;
    const selected = latest.current.body.slice(start, end);
    const content =
      linePrefix && selected
        ? selected
            .split("\n")
            .map(
              (line, index) =>
                `${text === "1. " ? `${index + 1}. ` : text}${line}`,
            )
            .join("\n")
        : text + selected;
    update({
      body: (
        latest.current.body.slice(0, start) +
        content +
        latest.current.body.slice(end)
      ).slice(0, 200000),
    });
    requestAnimationFrame(() => {
      el?.focus();
      el?.setSelectionRange(start + content.length, start + content.length);
    });
  }
  const allFiles = files.length + uploads.length;
  const totalBytes =
    files.reduce((total, file) => total + file.size, 0) +
    uploads.reduce((total, item) => total + item.file.size, 0);
  const domain = mailbox?.email.split("@")[1];
  const external = RECIPIENT_FIELDS.flatMap((field) =>
    splitRecipients(draft[field]),
  ).filter(
    (address) =>
      validRecipient(address) && domain && !address.endsWith(`@${domain}`),
  );

  const firstRecipient = splitRecipients(draft.recipients)[0];
  const firstName = firstRecipient
    ? (people.find((person) => person.email.toLowerCase() === firstRecipient)
        ?.displayName ?? firstRecipient)
    : "";
  const shortSave =
    saveState === "saving"
      ? "Saving…"
      : saveState === "error"
        ? "Not saved"
        : edited && meaningful
          ? "Unsaved"
          : id.current
            ? "Saved"
            : "Auto-save on";
  const section = (index: number) =>
    ({ "--i": index }) as React.CSSProperties;
  const attachInput = (label: string) => (
    <input
      aria-label={label}
      type="file"
      multiple
      disabled={committing}
      onChange={(event) => {
        attach(Array.from(event.target.files ?? []));
        event.target.value = "";
      }}
    />
  );

  return (
    <Dialog.Root
      open
      onOpenChange={(open) => {
        if (!open) void close();
      }}
    >
      <Dialog.Portal>
        <Dialog.Overlay
          style={{ zIndex: LAYERS.modal }}
          className="fixed inset-0 z-50 bg-[rgba(9,13,19,.42)] backdrop-blur-[2px] data-[state=open]:animate-in data-[state=open]:fade-in-0 data-[state=closed]:animate-out data-[state=closed]:fade-out-0"
        />
        <Dialog.Content
          style={{ zIndex: LAYERS.modal }}
          className={cn(
            "fixed z-50 border outline-none data-[state=open]:animate-in data-[state=open]:fade-in-0 data-[state=open]:zoom-in-[0.97] data-[state=closed]:animate-out data-[state=closed]:fade-out-0",
            "order-modal",
            styles.composer,
            expanded && styles.expanded,
          )}
          onInteractOutside={(event) => event.preventDefault()}
          onEscapeKeyDown={(event) => {
            if (review || discard) {
              event.preventDefault();
              setReview(false);
              setDiscard(false);
            }
          }}
          onKeyDown={(event) => {
            if (!(event.metaKey || event.ctrlKey)) return;
            if (event.key === "Enter") {
              event.preventDefault();
              event.stopPropagation();
              void send();
            }
            if (event.key.toLowerCase() === "s") {
              event.preventDefault();
              event.stopPropagation();
              void persist().catch(() => undefined);
            }
          }}
          onDragEnter={(event) => {
            if (event.dataTransfer.types.includes("Files")) {
              event.preventDefault();
              dragDepth.current++;
              setDragging(true);
            }
          }}
          onDragOver={(event) => {
            if (event.dataTransfer.types.includes("Files")) {
              event.preventDefault();
              event.dataTransfer.dropEffect = "copy";
            }
          }}
          onDragLeave={(event) => {
            if (!event.dataTransfer.types.includes("Files")) return;
            event.preventDefault();
            if (--dragDepth.current <= 0) {
              dragDepth.current = 0;
              setDragging(false);
            }
          }}
          onDrop={(event) => {
            if (!event.dataTransfer.types.includes("Files")) return;
            event.preventDefault();
            dragDepth.current = 0;
            setDragging(false);
            attach(Array.from(event.dataTransfer.files));
          }}
        >
          <Dialog.Description className="sr-only">
            Write an email, choose recipients and attach files. Drafts save
            automatically. Control or Command plus Enter sends; Control or
            Command plus S saves.
          </Dialog.Description>
          <header className={cn("order-review-hero", styles.hero)}>
            <div className={styles.windowActions}>
              <button
                type="button"
                className={styles.windowButton}
                aria-label={expanded ? "Exit expanded view" : "Expand composer"}
                title={expanded ? "Exit expanded view" : "Expand"}
                aria-pressed={expanded}
                onClick={() => setExpanded(!expanded)}
              >
                {expanded ? <Minimize2 /> : <Maximize2 />}
              </button>
              <button
                type="button"
                className={styles.windowButton}
                aria-label="Close composer"
                title="Save draft and close"
                disabled={committing || uploadBusy}
                onClick={() => void close()}
              >
                <X />
              </button>
            </div>
            <p className="order-review-eyebrow">
              <PenLine />
              {id.current ? "Draft" : "New message"}
            </p>
            <Dialog.Title className={cn("order-review-title", styles.title)}>
              {draft.subject.trim() || "New message"}
            </Dialog.Title>
            <p className="order-review-sub">
              From{" "}
              <strong className="font-semibold text-fg">
                {mailbox?.displayName || "your company account"}
              </strong>
              {mailbox?.email ? ` · ${mailbox.email}` : ""}
            </p>
            <dl className={cn("order-review-figures", styles.figures)}>
              <div className="is-total">
                <dt>Sending to</dt>
                <dd title={draft.recipients || undefined}>
                  {count
                    ? `${firstName}${count > 1 ? ` +${count - 1}` : ""}`
                    : "No one yet"}
                </dd>
              </div>
              <div>
                <dt>Files</dt>
                <dd className="tabular">
                  {allFiles
                    ? `${allFiles} · ${formatFileSize(totalBytes)}`
                    : "None"}
                </dd>
              </div>
              <div>
                <dt>Words</dt>
                <dd className="tabular">{words.toLocaleString()}</dd>
              </div>
              <div data-state={saveState}>
                <dt>Draft</dt>
                <dd>{shortSave}</dd>
              </div>
            </dl>
          </header>
          <form
            ref={form}
            className={styles.form}
            onSubmit={(event) => {
              event.preventDefault();
              void send();
            }}
          >
            <div
              className={cn(
                "order-review-scroll scrollbar-thin",
                styles.scroll,
              )}
            >
              {preview ? (
                <section
                  className={cn("order-review-section", styles.section)}
                  style={section(0)}
                  aria-label="Message preview"
                >
                  <div className="order-review-section-head">
                    <span className="order-review-section-icon">
                      <Eye />
                    </span>
                    <h3>Preview</h3>
                    <span className={styles.sectionNote}>
                      As your recipients will see it
                    </span>
                  </div>
                  <div className={styles.preview}>
                    <h4>{draft.subject || "(No subject)"}</h4>
                    <dl>
                      <div>
                        <dt>From</dt>
                        <dd>
                          {mailbox
                            ? `${mailbox.displayName} <${mailbox.email}>`
                            : "Your company account"}
                        </dd>
                      </div>
                      <div>
                        <dt>To</dt>
                        <dd>{draft.recipients || "No recipients yet"}</dd>
                      </div>
                      {draft.cc && (
                        <div>
                          <dt>Cc</dt>
                          <dd>{draft.cc}</dd>
                        </div>
                      )}
                      {draft.bcc && (
                        <div>
                          <dt>Bcc</dt>
                          <dd>
                            {draft.bcc} <small>Visible only to you</small>
                          </dd>
                        </div>
                      )}
                    </dl>
                    <div className={styles.previewBody}>
                      {draft.body || "Your message will appear here."}
                    </div>
                  </div>
                </section>
              ) : (
                <>
                  <section
                    className={cn("order-review-section", styles.section)}
                    style={section(0)}
                    aria-label="Recipients"
                  >
                    <div className="order-review-section-head">
                      <span className="order-review-section-icon">
                        <Users />
                      </span>
                      <h3>Recipients</h3>
                      <div className={styles.copyToggles}>
                        <button
                          type="button"
                          aria-pressed={showCc || !!draft.cc}
                          onClick={() => setShowCc(draft.cc ? true : !showCc)}
                        >
                          Cc
                        </button>
                        <button
                          type="button"
                          aria-pressed={showBcc || !!draft.bcc}
                          onClick={() =>
                            setShowBcc(draft.bcc ? true : !showBcc)
                          }
                        >
                          Bcc
                        </button>
                      </div>
                    </div>
                    <div className={styles.fields}>
                      <Recipients
                        ref={(value) => {
                          fields.current.recipients = value;
                        }}
                        label="To"
                        value={draft.recipients}
                        people={people}
                        domain={domain}
                        disabled={committing}
                        onChange={(value) => update({ recipients: value })}
                        onPending={(value) =>
                          setPending((current) => ({
                            ...current,
                            recipients: value,
                          }))
                        }
                      />
                      {(showCc || !!draft.cc) && (
                        <Recipients
                          ref={(value) => {
                            fields.current.cc = value;
                          }}
                          label="Cc"
                          value={draft.cc}
                          people={people}
                          domain={domain}
                          disabled={committing}
                          onChange={(value) => update({ cc: value })}
                          onPending={(value) =>
                            setPending((current) => ({ ...current, cc: value }))
                          }
                        />
                      )}
                      {(showBcc || !!draft.bcc) && (
                        <Recipients
                          ref={(value) => {
                            fields.current.bcc = value;
                          }}
                          label="Bcc"
                          value={draft.bcc}
                          people={people}
                          domain={domain}
                          disabled={committing}
                          onChange={(value) => update({ bcc: value })}
                          onPending={(value) =>
                            setPending((current) => ({
                              ...current,
                              bcc: value,
                            }))
                          }
                        />
                      )}
                    </div>
                    <div className={styles.recipientMeta}>
                      {invalid.length ? (
                        <span className={styles.invalidHint}>
                          <AlertCircle />
                          Check{" "}
                          {invalid.length === 1
                            ? "the highlighted address"
                            : "the highlighted addresses"}
                          .
                        </span>
                      ) : (
                        <span>
                          {count
                            ? `${count} ${count === 1 ? "recipient" : "recipients"}${external.length ? ` · ${new Set(external).size} outside the company` : ""}`
                            : "Type a name from the company directory, or an email address."}
                        </span>
                      )}
                      <span className="tabular">{count}/50</span>
                    </div>
                  </section>
                  <section
                    className={cn("order-review-section", styles.section)}
                    style={section(1)}
                    aria-label="Message"
                  >
                    <div className="order-review-section-head">
                      <span className="order-review-section-icon">
                        <PenLine />
                      </span>
                      <h3>Message</h3>
                      <Popover.Root
                        open={templateOpen}
                        onOpenChange={setTemplateOpen}
                      >
                        <Popover.Trigger asChild>
                          <button
                            type="button"
                            className={styles.templateTrigger}
                            disabled={committing}
                          >
                            <LayoutTemplate />
                            Templates
                            <ChevronDown />
                          </button>
                        </Popover.Trigger>
                        <Popover.Portal>
                          <Popover.Content
                            className={styles.templateMenu}
                            style={{ zIndex: LAYERS.popover }}
                            sideOffset={8}
                            align="end"
                          >
                            <div className={styles.menuHeading}>
                              Start from a template
                              <span>Then add your details</span>
                            </div>
                            {MAIL_TEMPLATES.map((template) => (
                              <button
                                key={template.id}
                                type="button"
                                onClick={() => {
                                  const body =
                                    latest.current.body.trim() &&
                                    latest.current.body.trim() !== signature
                                      ? `${latest.current.body}\n\n${template.body}`
                                      : template.body +
                                        (signature ? `\n\n${signature}` : "");
                                  update({
                                    subject:
                                      latest.current.subject ||
                                      template.subject,
                                    body: body.slice(0, 200000),
                                  });
                                  setTemplateOpen(false);
                                  requestAnimationFrame(() =>
                                    editor.current?.focus(),
                                  );
                                }}
                              >
                                <span className={styles.templateIcon}>
                                  <FileText />
                                </span>
                                <span>
                                  <strong>{template.label}</strong>
                                  <small>{template.description}</small>
                                </span>
                                <ArrowUpRight />
                              </button>
                            ))}
                          </Popover.Content>
                        </Popover.Portal>
                      </Popover.Root>
                    </div>
                    <label className={styles.subject}>
                      <span>Subject</span>
                      <input
                        aria-label="Subject"
                        maxLength={998}
                        placeholder="What is this about?"
                        value={draft.subject}
                        disabled={committing}
                        onChange={(event) =>
                          update({ subject: event.target.value })
                        }
                      />
                      {draft.subject.length > 100 && (
                        <small className="tabular">
                          {draft.subject.length}/998
                        </small>
                      )}
                    </label>
                    <div className={styles.editorShell}>
                      <div
                        className={styles.editorTools}
                        aria-label="Writing tools"
                        role="toolbar"
                      >
                        <button
                          type="button"
                          className={styles.toolButton}
                          aria-label="Insert bullet list"
                          title="Bullet list"
                          disabled={committing}
                          onMouseDown={(event) => event.preventDefault()}
                          onClick={() => insertText("• ", true)}
                        >
                          <List />
                        </button>
                        <button
                          type="button"
                          className={styles.toolButton}
                          aria-label="Insert numbered list"
                          title="Numbered list"
                          disabled={committing}
                          onMouseDown={(event) => event.preventDefault()}
                          onClick={() => insertText("1. ", true)}
                        >
                          <ListOrdered />
                        </button>
                        <button
                          type="button"
                          className={styles.toolButton}
                          aria-label="Insert link"
                          title="Link"
                          aria-pressed={linkOpen}
                          disabled={committing}
                          onMouseDown={(event) => event.preventDefault()}
                          onClick={() => setLinkOpen(!linkOpen)}
                        >
                          <Link2 />
                        </button>
                        {signature && (
                          <button
                            type="button"
                            className={styles.toolButton}
                            aria-label="Insert signature"
                            title={
                              draft.body.includes(signature)
                                ? "Signature already included"
                                : "Signature"
                            }
                            disabled={
                              committing || draft.body.includes(signature)
                            }
                            onMouseDown={(event) => event.preventDefault()}
                            onClick={() => insertText(`\n\n${signature}`)}
                          >
                            <Signature />
                          </button>
                        )}
                        <span className={styles.toolDivider} />
                        <label
                          className={styles.toolButton}
                          title="Attach files"
                        >
                          <Paperclip />
                          {attachInput("Attach files from the toolbar")}
                        </label>
                        <span className={styles.plainText}>Plain text</span>
                      </div>
                      {linkOpen && (
                        <div className={styles.linkBar}>
                          <Link2 />
                          <input
                            autoFocus
                            aria-label="Link address"
                            placeholder="https://example.com"
                            value={link}
                            onChange={(event) => setLink(event.target.value)}
                            onKeyDown={(event) => {
                              if (event.key === "Enter") event.preventDefault();
                            }}
                          />
                          <button
                            type="button"
                            className={styles.linkInsert}
                            onClick={() => {
                              try {
                                const parsed = new URL(link);
                                if (
                                  !["https:", "http:", "mailto:"].includes(
                                    parsed.protocol,
                                  )
                                )
                                  throw new Error();
                                insertText(link);
                                setLink("");
                                setLinkOpen(false);
                              } catch {
                                setError(
                                  "Enter a complete http, https or mailto link.",
                                );
                              }
                            }}
                          >
                            Insert
                          </button>
                          <button
                            type="button"
                            className={styles.iconButton}
                            aria-label="Close link editor"
                            onClick={() => setLinkOpen(false)}
                          >
                            <X />
                          </button>
                        </div>
                      )}
                      <textarea
                        ref={editor}
                        className={styles.editor}
                        aria-label="Message body"
                        placeholder="Write your message…"
                        maxLength={200000}
                        value={draft.body}
                        disabled={committing}
                        onChange={(event) =>
                          update({ body: event.target.value })
                        }
                        onPaste={(event) => {
                          const images = Array.from(event.clipboardData.files);
                          if (images.length) {
                            event.preventDefault();
                            attach(images);
                          }
                        }}
                      />
                      <div className={styles.editorMeta}>
                        <span className="tabular">
                          {words} {words === 1 ? "word" : "words"}
                        </span>
                        <span className="tabular">
                          {draft.body.length.toLocaleString()} / 200,000
                        </span>
                      </div>
                    </div>
                  </section>
                </>
              )}
              <section
                className={cn("order-review-section", styles.section)}
                style={section(2)}
                aria-label="Message attachments"
              >
                <div className="order-review-section-head">
                  <span className="order-review-section-icon">
                    <Paperclip />
                  </span>
                  <h3>
                    Attachments
                    {allFiles > 0 && (
                      <b className={styles.countPill}>{allFiles}</b>
                    )}
                  </h3>
                  <span className={cn(styles.sectionNote, "tabular")}>
                    {formatFileSize(totalBytes)} of 10 MB
                  </span>
                </div>
                {allFiles ? (
                  <div className={styles.fileGrid}>
                    {files.map((file) => (
                      <div className={styles.fileCard} key={file.id}>
                        <span className={styles.fileIcon}>
                          <FileText />
                          <small>
                            {file.filename
                              .split(".")
                              .pop()
                              ?.slice(0, 4)
                              .toUpperCase()}
                          </small>
                        </span>
                        <div>
                          <strong title={file.filename}>{file.filename}</strong>
                          <span>
                            {formatFileSize(file.size)}
                            <CheckCheck />
                            Ready
                          </span>
                        </div>
                        <button
                          type="button"
                          className={styles.iconButton}
                          aria-label={`Remove ${file.filename}`}
                          disabled={committing || uploadBusy}
                          onClick={() => void removeFile(file)}
                        >
                          <X />
                        </button>
                      </div>
                    ))}
                    {uploads.map((item) => (
                      <div
                        key={item.key}
                        className={cn(
                          styles.fileCard,
                          item.state === "failed" && styles.fileFailed,
                        )}
                      >
                        <span className={styles.fileIcon}>
                          {item.state === "failed" ? (
                            <AlertCircle />
                          ) : (
                            <LoaderCircle className={styles.spin} />
                          )}
                        </span>
                        <div>
                          <strong>{item.file.name}</strong>
                          <span title={item.error}>
                            {item.state === "failed"
                              ? "Upload failed"
                              : item.state === "waiting"
                                ? "Waiting to upload…"
                                : "Uploading…"}{" "}
                            · {formatFileSize(item.file.size)}
                          </span>
                        </div>
                        {item.state === "failed" && (
                          <>
                            <button
                              type="button"
                              className={styles.iconButton}
                              aria-label={`Retry ${item.file.name}`}
                              onClick={() => {
                                setUploadItems(
                                  uploadsRef.current.map((file) =>
                                    file.key === item.key
                                      ? { ...file, state: "waiting" }
                                      : file,
                                  ),
                                );
                                void drainUploads();
                              }}
                            >
                              <RotateCcw />
                            </button>
                            <button
                              type="button"
                              className={styles.iconButton}
                              aria-label={`Remove ${item.file.name}`}
                              onClick={() =>
                                setUploadItems(
                                  uploadsRef.current.filter(
                                    (file) => file.key !== item.key,
                                  ),
                                )
                              }
                            >
                              <X />
                            </button>
                          </>
                        )}
                      </div>
                    ))}
                    <label className={styles.addMore}>
                      <Plus />
                      Add more
                      {attachInput("Add more attachments")}
                    </label>
                  </div>
                ) : (
                  <label className={styles.dropZone}>
                    <span className={styles.dropIcon}>
                      <UploadCloud />
                    </span>
                    <span>
                      <strong>Drop files here or browse</strong>
                      <small>Up to 10 files · 10 MB in total</small>
                    </span>
                    {attachInput("Browse attachments")}
                  </label>
                )}
                {totalBytes > 0 && (
                  <div
                    className={styles.storageTrack}
                    role="meter"
                    aria-label="Attachment storage used"
                    aria-valuenow={totalBytes}
                    aria-valuemin={0}
                    aria-valuemax={ATTACHMENT_LIMIT}
                  >
                    <span
                      style={{
                        width: `${Math.min(100, (totalBytes / ATTACHMENT_LIMIT) * 100)}%`,
                      }}
                    />
                  </div>
                )}
              </section>
              {error && (
                <div className={styles.alert} data-tone="bad" role="alert">
                  <AlertCircle />
                  <span>{error}</span>
                  <button
                    type="button"
                    className={styles.iconButton}
                    aria-label="Dismiss error"
                    onClick={() => setError("")}
                  >
                    <X />
                  </button>
                </div>
              )}
              {saveState === "error" && !error && (
                <div className={styles.alert} data-tone="bad" role="alert">
                  <AlertCircle />
                  <span>
                    Your latest changes weren’t saved. Keep this window open.
                  </span>
                  <Button
                    type="button"
                    size="sm"
                    onClick={() => void persist().catch(() => undefined)}
                  >
                    Retry save
                  </Button>
                </div>
              )}
              {!domainConfigured && (
                <div className={styles.alert} data-tone="warn">
                  <CircleDot />
                  <span>
                    <strong>You can keep writing.</strong> Sending starts once
                    the company email domain is connected.
                  </span>
                </div>
              )}
              {domainConfigured && !deliveryEnabled && (
                <div className={styles.alert} data-tone="warn">
                  <CircleDot />
                  <span>
                    <strong>Colleagues only for now.</strong> Mail to other
                    addresses waits in the Outbox until outside email is on.
                  </span>
                </div>
              )}
              {review && (
                <div className={styles.confirm} role="alert">
                  <span className={styles.confirmIcon}>
                    <AlertCircle />
                  </span>
                  <div>
                    <strong>A quick check before sending</strong>
                    {!draft.subject.trim() && (
                      <p>Your message has no subject.</p>
                    )}
                    {attachmentMentioned(draft.body) && !files.length && (
                      <p>You mention an attachment, but nothing is attached.</p>
                    )}
                    <div>
                      <Button
                        type="button"
                        size="sm"
                        onClick={() => setReview(false)}
                      >
                        Keep editing
                      </Button>
                      <Button
                        type="button"
                        size="sm"
                        variant="primary"
                        disabled={committing}
                        onClick={() => void send(true)}
                      >
                        Send anyway
                        <Send />
                      </Button>
                    </div>
                  </div>
                </div>
              )}
              {discard && (
                <div
                  className={styles.confirm}
                  data-tone="bad"
                  role="alert"
                >
                  <span className={styles.confirmIcon}>
                    <Trash2 />
                  </span>
                  <div>
                    <strong>Move this draft to Trash?</strong>
                    <p>
                      You can restore it from Trash. Files still uploading are
                      dropped.
                    </p>
                    <div>
                      <Button
                        type="button"
                        size="sm"
                        onClick={() => setDiscard(false)}
                      >
                        Keep draft
                      </Button>
                      <Button
                        type="button"
                        size="sm"
                        variant="danger"
                        disabled={committing || uploadBusy}
                        onClick={() => void discardDraft()}
                      >
                        Discard draft
                      </Button>
                    </div>
                  </div>
                </div>
              )}
            </div>
            <footer className={cn("order-modal-actions", styles.footer)}>
              <span
                className={cn(
                  styles.saveStatus,
                  saveState === "error" && styles.saveError,
                )}
                role="status"
                aria-live="polite"
              >
                {saveState === "saving" ? (
                  <LoaderCircle className={styles.spin} />
                ) : saveState === "error" ? (
                  <AlertCircle />
                ) : id.current && !edited ? (
                  <CloudCheck />
                ) : (
                  <ShieldCheck />
                )}
                <span className={styles.saveLabel}>{savedLabel}</span>
              </span>
              <Button
                type="button"
                variant="ghost"
                size="icon"
                className={styles.discardButton}
                aria-label="Discard draft"
                title="Discard draft"
                disabled={committing || uploadBusy}
                onClick={() => setDiscard(!discard)}
              >
                <Trash2 />
              </Button>
              <Button
                type="button"
                variant="ghost"
                size="icon"
                aria-label={preview ? "Back to writing" : "Preview message"}
                title={preview ? "Back to writing" : "Preview"}
                aria-pressed={preview}
                className={styles.previewButton}
                onClick={() => {
                  flushRecipients();
                  setPreview(!preview);
                }}
              >
                {preview ? <PenLine /> : <Eye />}
              </Button>
              <label className={styles.attachButton} title="Attach files">
                <Paperclip />
                <span>Attach</span>
                {attachInput("Attach files")}
              </label>
              <Button
                type="button"
                aria-label="Save draft"
                title="Save draft (⌘S)"
                disabled={committing || uploadBusy}
                onClick={() => void persist().catch(() => undefined)}
              >
                <Save />
                <span className={styles.wideOnly}>Save draft</span>
              </Button>
              <Button
                type="submit"
                variant="primary"
                className={styles.sendButton}
                disabled={
                  committing ||
                  uploadBusy ||
                  !mailbox ||
                  !domainConfigured ||
                  hasFailedUpload
                }
              >
                <Send />
                {committing ? "Working…" : "Send"}
                <kbd aria-hidden>⌘↵</kbd>
              </Button>
            </footer>
          </form>
          {dragging && (
            <div className={styles.dropOverlay}>
              <span>
                <UploadCloud />
                <strong>Drop to attach</strong>
                <small>Up to 10 files · 10 MB in total</small>
              </span>
            </div>
          )}
        </Dialog.Content>
      </Dialog.Portal>
    </Dialog.Root>
  );
}

const Recipients = React.forwardRef<
  RecipientHandle,
  {
    label: string;
    value: string;
    people: MailPerson[];
    domain?: string;
    disabled: boolean;
    onChange: (value: string) => void;
    onPending: (value: string) => void;
  }
>(function Recipients(
  { label, value, people, domain, disabled, onChange, onPending },
  ref,
) {
  const [query, setQuery] = React.useState("");
  const queryRef = React.useRef("");
  const [focused, setFocused] = React.useState(false);
  const [active, setActive] = React.useState(0);
  const input = React.useRef<HTMLInputElement>(null);
  const uid = React.useId();
  const tokens = splitRecipients(value);
  const suggestions = people
    .filter(
      (person) =>
        !tokens.includes(person.email.toLowerCase()) &&
        `${person.displayName} ${person.email}`
          .toLowerCase()
          .includes(query.toLowerCase()),
    )
    .slice(0, 5);
  const shown = focused && suggestions.length > 0;
  function changeQuery(value: string) {
    queryRef.current = value;
    setQuery(value);
    onPending(value);
    setActive(0);
  }
  function commit(raw = queryRef.current) {
    if (!raw.trim()) return value;
    const next = [...new Set([...tokens, ...splitRecipients(raw)])].join(", ");
    onChange(next);
    changeQuery("");
    setFocused(false);
    return next;
  }
  React.useImperativeHandle(ref, () => ({
    flush: () => commit(),
    focus: () => input.current?.focus(),
  }));
  return (
    <div className={styles.recipientField}>
      <label htmlFor={uid}>{label}</label>
      <div className={styles.recipientInputArea}>
        <div className={styles.recipientTokens}>
          {tokens.map((address) => {
            const person = people.find(
              (person) => person.email.toLowerCase() === address,
            );
            const valid = validRecipient(address);
            const outside = domain && !address.endsWith(`@${domain}`);
            return (
              <span
                className={`${styles.recipientChip} ${!valid ? styles.invalidChip : ""}`}
                key={address}
                title={
                  !valid
                    ? `Invalid email: ${address}`
                    : outside
                      ? `${address} · Outside your company domain`
                      : address
                }
              >
                <button
                  type="button"
                  disabled={disabled}
                  className={styles.chipLabel}
                  aria-label={`Edit recipient ${address}`}
                  onClick={() => {
                    onChange(
                      tokens.filter((token) => token !== address).join(", "),
                    );
                    changeQuery(address);
                    input.current?.focus();
                  }}
                >
                  {!valid ? (
                    <AlertCircle size={12} />
                  ) : (
                    <span className={styles.chipAvatar}>
                      {(person?.displayName || address)[0].toUpperCase()}
                    </span>
                  )}
                  <span>{person?.displayName || address}</span>
                  {valid && outside && <ArrowUpRight size={10} />}
                </button>
                <button
                  type="button"
                  disabled={disabled}
                  className={styles.chipRemove}
                  aria-label={`Remove recipient ${address}`}
                  onClick={() =>
                    onChange(
                      tokens.filter((token) => token !== address).join(", "),
                    )
                  }
                >
                  <X size={11} />
                </button>
              </span>
            );
          })}
          <input
            ref={input}
            id={uid}
            role="combobox"
            aria-autocomplete="list"
            aria-expanded={shown}
            aria-controls={shown ? `${uid}-suggestions` : undefined}
            aria-activedescendant={
              shown
                ? `${uid}-${Math.min(active, suggestions.length - 1)}`
                : undefined
            }
            aria-invalid={tokens.some((token) => !validRecipient(token))}
            autoFocus={label === "To"}
            autoComplete="off"
            spellCheck={false}
            placeholder={
              tokens.length ? "Add another…" : "Name or email address"
            }
            value={query}
            disabled={disabled}
            maxLength={4000}
            onChange={(event) => {
              changeQuery(event.target.value);
              setFocused(true);
            }}
            onFocus={() => setFocused(true)}
            onBlur={() => {
              commit();
              setFocused(false);
            }}
            onPaste={(event) => {
              const pasted = event.clipboardData.getData("text");
              if (/[,;\n<>]/.test(pasted)) {
                event.preventDefault();
                commit(queryRef.current + pasted);
              }
            }}
            onKeyDown={(event) => {
              if (event.key === "ArrowDown" && shown) {
                event.preventDefault();
                setActive((active + 1) % suggestions.length);
              } else if (event.key === "ArrowUp" && shown) {
                event.preventDefault();
                setActive(
                  (active - 1 + suggestions.length) % suggestions.length,
                );
              } else if (
                event.key === "Enter" ||
                event.key === "," ||
                event.key === ";"
              ) {
                if (event.metaKey || event.ctrlKey) return;
                event.preventDefault();
                if (event.key === "Enter" && shown && queryRef.current)
                  commit(
                    suggestions[Math.min(active, suggestions.length - 1)].email,
                  );
                else commit();
              } else if (
                event.key === "Backspace" &&
                !queryRef.current &&
                tokens.length
              ) {
                event.preventDefault();
                onChange(tokens.slice(0, -1).join(", "));
                changeQuery(tokens[tokens.length - 1]);
              } else if (event.key === "Escape" && shown) {
                event.preventDefault();
                event.stopPropagation();
                setFocused(false);
              }
            }}
          />
        </div>
        {shown && (
          <div
            className={styles.suggestions}
            id={`${uid}-suggestions`}
            role="listbox"
            aria-label={`${label} company directory suggestions`}
          >
            <p>COMPANY DIRECTORY</p>
            {suggestions.map((person, index) => (
              <button
                type="button"
                role="option"
                aria-selected={active === index}
                id={`${uid}-${index}`}
                key={person.userId}
                tabIndex={-1}
                onMouseDown={(event) => event.preventDefault()}
                onMouseEnter={() => setActive(index)}
                onClick={() => {
                  commit(person.email);
                  setFocused(false);
                  input.current?.focus();
                }}
              >
                <span className={styles.suggestionAvatar}>
                  {person.displayName
                    .split(" ")
                    .map((word) => word[0])
                    .slice(0, 2)
                    .join("")}
                </span>
                <span>
                  <strong>{person.displayName}</strong>
                  <small>{person.email}</small>
                </span>
                {active === index && (
                  <span className={styles.enterHint}>↵</span>
                )}
              </button>
            ))}
          </div>
        )}
      </div>
    </div>
  );
});
