/**
 * Documents: invoices, receipts, credit notes, pro-formas and statements rendered once to PDF
 * (Thymeleaf templates, OpenHTMLtoPDF), stored with a SHA-256 hash, and verifiable by anyone through
 * the QR code printed on them. Modules supply the data; this module knows nothing of billing.
 */
@ApplicationModule(displayName = "Documents")
package com.pms.finance.documents;

import org.springframework.modulith.ApplicationModule;
