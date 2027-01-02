package com.pms.finance.weighbridge.internal;

import com.pms.finance.weighbridge.WeighbridgeDocuments;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class WeighbridgeDocumentsAdapter implements WeighbridgeDocuments {

    private final TicketDocuments tickets;

    WeighbridgeDocumentsAdapter(TicketDocuments tickets) {
        this.tickets = tickets;
    }

    @Override
    public byte[] ticketPdf(UUID ticketId) {
        return tickets.pdf(ticketId);
    }
}
