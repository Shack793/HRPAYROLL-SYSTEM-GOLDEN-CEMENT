export type MailDraft = {
  recipients: string;
  cc: string;
  bcc: string;
  subject: string;
  body: string;
};
export type MailAttachment = {
  id: string;
  filename: string;
  contentType: string;
  size: number;
};
export type MailPerson = {
  userId: string;
  email: string;
  displayName: string;
  signature: string;
};
export const ATTACHMENT_LIMIT = 10 * 1024 * 1024;
export const RECIPIENT_FIELDS = ["recipients", "cc", "bcc"] as const;
export type RecipientFieldName = (typeof RECIPIENT_FIELDS)[number];

/** Address parsing for the composer. The API remains the authority for mailbox/address validation. */
export function splitRecipients(value: string): string[] {
  const found = value.match(/(?:"[^"]*"|[^,;\n])+\s*(?:[,;\n]|$)/g) ?? [];
  return [
    ...new Set(
      found
        .map((part) => {
          const clean = part.replace(/[,;\n]+$/, "").trim();
          const angle = clean.match(/<([^>]+)>/);
          return (angle?.[1] ?? clean).trim().toLowerCase();
        })
        .filter(Boolean),
    ),
  ];
}
export function validRecipient(value: string): boolean {
  return (
    value.length <= 254 && /^[^\s<>@,;]+@[^\s<>@,;]+\.[^\s<>@,;.]+$/.test(value)
  );
}
export function recipientErrors(draft: MailDraft): string[] {
  return RECIPIENT_FIELDS.flatMap((field) =>
    splitRecipients(draft[field]).filter((value) => !validRecipient(value)),
  );
}
export function recipientCount(draft: MailDraft): number {
  return new Set(
    RECIPIENT_FIELDS.flatMap((field) => splitRecipients(draft[field])),
  ).size;
}
export function attachmentProblem(
  files: Pick<File, "name" | "size">[],
  existing: Pick<MailAttachment, "size">[],
): string | null {
  if (files.some((file) => file.size === 0))
    return "Empty files cannot be attached. Choose a file with content.";
  if (existing.length + files.length > 10)
    return "You can attach up to 10 files per message.";
  if (
    files.reduce(
      (total, file) => total + file.size,
      existing.reduce((total, file) => total + file.size, 0),
    ) > ATTACHMENT_LIMIT
  )
    return "Attachments must total 10 MB or less. Remove a file or choose a smaller one.";
  return null;
}
export function formatFileSize(size: number): string {
  if (size < 1024) return `${size} B`;
  if (size < 1024 * 1024) return `${Math.ceil(size / 1024)} KB`;
  return `${(size / (1024 * 1024)).toFixed(1)} MB`;
}
export function attachmentMentioned(body: string): boolean {
  return /\b(attach(?:ed|ment|ments)?|enclosed)\b/i.test(body);
}
export const MAIL_TEMPLATES = [
  {
    id: "dispatch",
    label: "Dispatch update",
    description: "Keep a delivery moving",
    subject: "Dispatch update",
    body: "Hello,\n\nPlease find the latest dispatch update below.\n\n• Order reference: \n• Product and quantity: \n• Truck registration: \n• Expected arrival: \n\nPlease confirm receipt and let us know if anything needs attention.\n\nThank you,",
  },
  {
    id: "payment",
    label: "Payment follow-up",
    description: "A clear, courteous reminder",
    subject: "Payment follow-up",
    body: "Hello,\n\nI am following up on the payment below.\n\n• Invoice reference: \n• Amount due: \n• Due date: \n\nPlease share the payment status or remittance advice when available. If payment has already been made, thank you.\n\nKind regards,",
  },
  {
    id: "meeting",
    label: "Meeting request",
    description: "Bring the right people together",
    subject: "Meeting request",
    body: "Hello,\n\nCould we arrange a meeting to discuss the following?\n\n• Topic: \n• Proposed date and time (Accra): \n• Location or meeting link: \n\nPlease let me know your availability and any items you would like to add.\n\nThank you,",
  },
] as const;
