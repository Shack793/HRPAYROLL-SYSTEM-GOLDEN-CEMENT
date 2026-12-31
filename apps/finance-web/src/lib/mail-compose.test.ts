import { describe, expect, it } from "vitest";
import {
  attachmentMentioned,
  attachmentProblem,
  ATTACHMENT_LIMIT,
  formatFileSize,
  recipientCount,
  recipientErrors,
  splitRecipients,
  validRecipient,
  type MailDraft,
} from "./mail-compose";
const draft = (values: Partial<MailDraft> = {}): MailDraft => ({
  recipients: "",
  cc: "",
  bcc: "",
  subject: "",
  body: "",
  ...values,
});

describe("mail composer recipient handling", () => {
  it("accepts pasted names, commas, semicolons and newlines without duplicate addresses", () => {
    expect(
      splitRecipients(
        '"Adjei, Ama" <AMA@example.com>; Kojo <kojo@example.com>\nama@example.com',
      ),
    ).toEqual(["ama@example.com", "kojo@example.com"]);
  });
  it("keeps incomplete addresses visible for correction and counts recipients across To, Cc and Bcc", () => {
    const value = draft({
      recipients: "ama@example.com, unfinished",
      cc: "ama@example.com",
      bcc: "kojo@example.com",
    });
    expect(recipientCount(value)).toBe(3);
    expect(recipientErrors(value)).toEqual(["unfinished"]);
    expect(validRecipient("broken\r\nBcc: other@example.com")).toBe(false);
    expect(validRecipient("ama@example.com")).toBe(true);
  });
});

describe("mail composer attachment checks", () => {
  it("validates the combined size and count of new files and existing attachments", () => {
    expect(
      attachmentProblem(
        [{ name: "large.pdf", size: ATTACHMENT_LIMIT }],
        [{ size: 1 }],
      ),
    ).toMatch(/10 MB/);
    expect(
      attachmentProblem(
        [{ name: "eleventh.pdf", size: 1 }],
        Array.from({ length: 10 }, () => ({ size: 1 })),
      ),
    ).toMatch(/10 files/);
    expect(attachmentProblem([{ name: "empty.pdf", size: 0 }], [])).toMatch(
      /Empty files/,
    );
    expect(
      attachmentProblem([{ name: "allowed.pdf", size: ATTACHMENT_LIMIT }], []),
    ).toBeNull();
  });
  it("shows understandable sizes and detects an attachment mentioned in message text", () => {
    expect(formatFileSize(400)).toBe("400 B");
    expect(formatFileSize(1025)).toBe("2 KB");
    expect(formatFileSize(1024 * 1024)).toBe("1.0 MB");
    expect(attachmentMentioned("Please see the attached delivery slip.")).toBe(
      true,
    );
    expect(attachmentMentioned("Confirm the delivery time.")).toBe(false);
  });
});
