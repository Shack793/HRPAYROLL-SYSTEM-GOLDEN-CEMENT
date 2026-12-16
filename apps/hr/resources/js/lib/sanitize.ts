// Cleans HTML that people typed (job postings, announcements, pages) before it is shown.
import DOMPurify from 'dompurify';

export function sanitizeHtml(value?: string | null): string {
    return DOMPurify.sanitize(value ?? '');
}
