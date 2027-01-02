package com.pms.finance.weighbridge;

import java.util.UUID;

/** Read access to the weighbridge's printed documents, for views outside the plant (the report windows). */
public interface WeighbridgeDocuments {

    /** The weighbridge ticket as a PDF: the issued document once the weighing is complete, drawn as it stands before then. */
    byte[] ticketPdf(UUID ticketId);
}
