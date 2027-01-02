package com.pms.finance.reporting.internal;

/** The window a ledger entry opens: the document that posted it when there is one, otherwise the entry itself. */
final class WindowRefs {

    private WindowRefs() {
    }

    static String source(String sourceType, Object sourceId, Object entryId) {
        String journal = entryId == null ? null : "journal:" + entryId;
        if (sourceType == null || sourceId == null) {
            return journal;
        }
        return switch (sourceType) {
            case "invoice", "debit_note", "cogs" -> "invoice:" + sourceId;
            case "receipt" -> "receipt:" + sourceId;
            case "credit_note" -> "credit-note:" + sourceId;
            case "write_off" -> "write-off:" + sourceId;
            case "bill" -> "bill:" + sourceId;
            case "supplier_payment" -> "payment:" + sourceId;
            case "supplier_advance" -> "advance:" + sourceId;
            case "goods_received" -> "grn:" + sourceId;
            default -> journal;
        };
    }
}
