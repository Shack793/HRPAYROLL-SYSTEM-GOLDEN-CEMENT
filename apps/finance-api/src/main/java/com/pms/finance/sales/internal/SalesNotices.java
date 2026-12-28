package com.pms.finance.sales.internal;

import com.pms.finance.platform.Amounts;
import com.pms.finance.customers.CustomersApi;
import com.pms.finance.customers.CustomersApi.CustomerView;
import com.pms.finance.notifications.NotificationsApi;
import com.pms.finance.notifications.NotificationsApi.Message;
import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.SeedFlag;
import com.pms.finance.platform.live.LiveHub;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.sales.SalesEvents;
import com.pms.finance.sales.internal.Sales.OrderView;
import com.pms.finance.staff.StaffApi;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Who hears about each step of an order. Messages are queued in the order's own transaction, so a
 * rolled-back change sends nothing. Plain words, the order number first, and a link back.
 */
@Component
class SalesNotices {

    private static final Logger log = LoggerFactory.getLogger(SalesNotices.class);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.UK);

    private final JdbcClient jdbc;
    private final NotificationsApi notifications;
    private final StaffApi staff;
    private final CustomersApi customers;
    private final SettingsService settings;
    private final FinanceProperties properties;
    private final LiveHub live;

    SalesNotices(JdbcClient jdbc, NotificationsApi notifications, StaffApi staff, CustomersApi customers,
                 SettingsService settings, FinanceProperties properties, LiveHub live) {
        this.jdbc = jdbc;
        this.notifications = notifications;
        this.staff = staff;
        this.customers = customers;
        this.settings = settings;
        this.properties = properties;
        this.live = live;
    }

    /* ------------------------------------------------------------ order steps */

    void submitted(OrderView o) {
        String body = o.customerName() + " has sent order " + o.orderNo() + " for approval.\n\n"
                + summary(o)
                + "\nApprove it here: " + link("/sales/approvals?order=" + o.id());
        for (String to : managers()) {
            email(to, "Order " + o.orderNo() + " is waiting for approval", body, o, "submitted");
        }
        String officer = officerEmail(o);
        if (officer != null && "PORTAL".equals(o.channel())) {
            email(officer, o.customerName() + " placed order " + o.orderNo(), o.customerName()+" submitted an order. It is with the sales manager.\n\n"+summary(o)+"\nView order: "+link("/sales/orders/"+o.id()), o, "submitted-officer");
        }
        if ("OFFICER".equals(o.channel())) {
            toDistributor(o, "We have placed order " + o.orderNo() + " for you",
                    o.createdName() + " placed this order for you. It is with our sales manager for approval.\n\n" + summary(o)
                            + "\nFollow it here: " + portal(o), "submitted");
        }
    }

    void returned(OrderView o) {
        toDistributor(o, "Please check order " + o.orderNo(),
                "Our sales manager sent order " + o.orderNo() + " back to you with this note:\n\n  " + o.decisionNote()
                        + "\n\nChange the order and send it again here: " + portal(o), "returned");
        officer(o, "Order " + o.orderNo() + " was sent back", "Note from " + o.decidedName() + ": " + o.decisionNote(), "returned");
    }

    void rejected(OrderView o) {
        toDistributor(o, "Order " + o.orderNo() + " was not accepted",
                "We are sorry: order " + o.orderNo() + " was not accepted.\n\nReason: " + o.decisionNote()
                        + "\n\nYour sales officer will be in touch. Questions? Reply to this email.", "rejected");
        officer(o, "Order " + o.orderNo() + " was rejected", "Reason from " + o.decidedName() + ": " + o.decisionNote(), "rejected");
    }

    void confirmed(OrderView o) {
        String when = o.scheduledDate() == null ? "" : DAY.format(o.scheduledDate());
        String where = o.loadingPoint() == null ? "" : " at loading point " + o.loadingPoint();
        if ("COMPANY".equals(o.transportSource())) {
            companyDeliveryConfirmed(o, when);
        } else {
            String body = "Order " + o.orderNo() + " is confirmed for " + when + where + ".\n\n" + summary(o)
                    + "\n" + o.trucks() + (o.trucks() == 1 ? " loading slip has" : " loading slips have") + " been issued, one per truck."
                    + "\nAdd your trucks and drivers here, and each driver gets their slip by text: " + portal(o)
                    + "\n\nBring the loading slip (printed or on a phone) to the gate at Tsopoli.";
            toDistributor(o, "Order " + o.orderNo() + " confirmed for " + when, body, "confirmed");
            officer(o, "Order " + o.orderNo() + " confirmed", o.customerName() + ": " + summaryLine(o) + " for " + when + where, "confirmed");
            sms(o, "Golden Cement: order " + o.orderNo() + " confirmed for " + when + where + ". " + o.trucks()
                    + " truck(s). Add your trucks in the portal, then each comes to the Tsopoli gate with its loading slip.", "confirmed");
        }
        // Paid and approved, the order is cleared for loading by itself: the plant hears it now, not when sales presses anything.
        for (String to : emailsOf(Roles.WEIGHBRIDGE_OPERATOR)) {
            email(to, "Ready for loading: " + o.orderNo(), "Paid and approved: its trucks may come to the gate from " + when
                    + ". The gate checks each truck against its slip.\n" + trucks(o), o, "loading-plant");
        }
    }

    /**
     * Delivered by Golden Cement's own trucks: the distributor has no trucks to add and nothing runs out while a load waits.
     * Fleet is asked to book a truck and driver for each load, with its day and site.
     */
    private void companyDeliveryConfirmed(OrderView o, String when) {
        toDistributor(o, "Order " + o.orderNo() + " confirmed for delivery from " + when,
                "Order " + o.orderNo() + " is confirmed. Golden Cement trucks deliver it to your site from " + when + ".\n\n" + summary(o)
                        + "\nWe book a truck for each load, and you get a text as each one leaves the plant. Nothing is cancelled while a load"
                        + " waits for its truck.\nWhen the cement arrives, confirm it here: " + portal(o), "confirmed");
        officer(o, "Order " + o.orderNo() + " confirmed", o.customerName() + ": " + summaryLine(o) + ", delivered by company trucks from " + when,
                "confirmed");
        sms(o, "Golden Cement: order " + o.orderNo() + " confirmed. Our trucks deliver it to your site from " + when
                + ". You get a text as each truck leaves the plant.", "confirmed");
        List<String> fleet = emailsOf(Roles.APPOINTMENT_OFFICER);
        if (fleet.isEmpty()) {
            fleet = emailsOf(Roles.OPERATIONS_SUPERVISOR); // nobody books trucks yet: their supervisor sees to it
        }
        String body = o.customerName() + "'s order " + o.orderNo() + " is paid and approved, to be delivered by Golden Cement trucks."
                + "\nBook a truck and driver for each load in Fleet, Appointments (deliver finished product).\n\n" + companyLoads(o)
                + "\nBook them here: " + link("/operations/appointments");
        for (String to : fleet) {
            email(to, "Book company trucks: " + o.orderNo(), body, o, "fleet-booking");
        }
    }

    /** The loads still waiting for a company truck: number, slip, quantity, day and site. */
    private String companyLoads(OrderView o) {
        StringBuilder b = new StringBuilder();
        int[] n = {0};
        jdbc.sql("""
                SELECT l.slip_no, l.quantity, l.uom, l.collect_on, s.name AS site, s.address
                FROM sales.loading_slips l LEFT JOIN sales.delivery_sites s ON s.id = l.site_id
                WHERE l.order_id = :o AND l.status = 'ISSUED' AND l.vehicle_reg IS NULL ORDER BY l.truck_seq
                """).param("o", o.id()).query().listOfRows().forEach(r -> {
                    LocalDate day = r.get("collect_on") instanceof java.sql.Date d ? d.toLocalDate() : r.get("collect_on") instanceof LocalDate l ? l : null;
                    String site = r.get("site") == null ? null : r.get("site") + (r.get("address") == null ? "" : ", " + r.get("address"));
                    b.append("  Truck ").append(++n[0]).append("  ").append(r.get("slip_no")).append(" · ")
                            .append(qty((BigDecimal) r.get("quantity"), (String) r.get("uom")))
                            .append(day == null ? "" : " · " + DAY.format(day)).append(site == null ? "" : " · to " + site).append('\n');
                });
        return b.isEmpty() ? "  (every load has a truck)\n" : b.toString();
    }

    void creditHold(OrderView o) {
        String msg = o.creditMessage() == null ? "Payment or credit is needed before we load." : o.creditMessage();
        String how = switch (String.valueOf(o.accountType())) {
            case "PREPAID" -> "Top up your prepaid balance, or pay by bank or mobile money and tell us in the portal.";
            case "CASH" -> "Pay by bank or mobile money and tell us in the portal, or pay at the cashier.";
            default -> "Pay what is overdue, or ask your sales officer about your credit limit.";
        };
        if (!"CREDIT".equals(o.paymentMethod())) {
            // Approved first, paid second: the distributor pays against the pro-forma; the invoice follows each truck out.
            toDistributor(o, "Order " + o.orderNo() + " is approved: pay against your pro-forma",
                    "The sales manager approved order " + o.orderNo() + ". Your pro-forma totals GHS " + money(o.total())
                            + ". Pay any outstanding balance against it by bank transfer, bank deposit or mobile money, quoting " + o.orderNo() + " as the reference.\n\n" + msg
                            + "\n\nThen tell us in the portal with the payment reference (\"I've paid\"). As soon as the cashier verifies it,"
                            + " the order is confirmed and you get your loading slips. Your invoice is issued "
                            + ("DELIVERY".equals(o.collection()) ? "once you confirm each Golden Cement delivery." : "as each truck leaves the plant.")
                            + "\n\nPro-forma and order: " + portal(o), "credit-hold");
        } else {
            toDistributor(o, "Order " + o.orderNo() + " is approved: payment needed",
                    "Order " + o.orderNo() + " is approved, but we can't load it yet.\n\n" + msg + "\n\n" + how
                            + "\nAs soon as the money arrives the order is confirmed and you get your loading slips.\n\n"
                            + "Order: " + portal(o), "credit-hold");
        }
        officer(o, "Order " + o.orderNo() + " is waiting for payment or credit", o.customerName() + ": " + msg, "credit-hold");
    }

    void pickupDeadline(OrderView o) {
        String last = o.pickupDeadline() == null ? "" : DAY.format(o.pickupDeadline().atZoneSameInstant(java.time.ZoneId.of("Africa/Accra")).toLocalDate());
        toDistributor(o, "Collect " + o.orderNo() + " on time",
                "Full payment has been verified. Each truck must come within 48 hours of its own collection day" + (last.isEmpty() ? "" : "; the last by " + last) + "."
                + " A truck that misses its time is cancelled, and its share of the money goes back to your wallet in the portal, ready for another order."
                + " You can move a truck that hasn't come to another day on the portal.\n" + portal(o), "pickup-deadline");
    }

    void truckExpired(OrderView o, String truck, java.math.BigDecimal value) {
        String body = "Truck " + truck + " on order " + o.orderNo() + " wasn't collected within 48 hours of its day, so it is cancelled."
                + " GHS " + com.pms.finance.platform.Amounts.moneyText(value) + " is back in your wallet in the portal. The order's other trucks keep their days.\n" + portal(o);
        toDistributor(o, "Truck cancelled on " + o.orderNo(), body, "truck-expired:" + truck);
        officer(o, "Uncollected truck cancelled: " + o.orderNo(), body, "truck-expired:" + truck);
    }

    void truckDaysChanged(OrderView o, java.util.List<String> changes) {
        officer(o, "Collection days changed: " + o.orderNo(), o.customerName() + " moved trucks on " + o.orderNo() + ": " + String.join("; ", changes) + ".",
                "truck-days:" + String.join(",", changes).hashCode());
    }

    void pickupExpired(OrderView o) {
        String body="The 48-hour collection deadline for " + o.orderNo() + " has passed. Uncollected truck quantities are cancelled."
                + " Loads already collected remain on record. The unused money is back in your wallet in the portal, ready for another order.\n" + portal(o);
        toDistributor(o,"Collection deadline expired: " + o.orderNo(),body,"pickup-expired");
        officer(o,"Uncollected quantities cancelled: " + o.orderNo(),body,"pickup-expired");
    }

    void cancelled(OrderView o) {
        toDistributor(o, "Order " + o.orderNo() + " cancelled", "Order " + o.orderNo() + " has been cancelled.\n\n" + summary(o)
                + "\nAny money you paid for it is back in your wallet in the portal, ready for another order.", "cancelled");
        officer(o, "Order " + o.orderNo() + " cancelled", o.customerName() + ": " + summaryLine(o), "cancelled");
    }

    void rescheduled(OrderView o) {
        String when = o.scheduledDate() == null ? "" : DAY.format(o.scheduledDate());
        String where = o.loadingPoint() == null ? "" : " at loading point " + o.loadingPoint();
        toDistributor(o, "Order " + o.orderNo() + " moved to " + when, "We have moved order " + o.orderNo() + " to " + when + where
                + ".\n\nYour loading slips are still valid. Questions? Reply to this email.\n\nOrder: " + portal(o), "rescheduled:" + when);
        sms(o, "Golden Cement: order " + o.orderNo() + " moved to " + when + where + ".", "rescheduled:" + when);
    }

    void dispatched(OrderView o) {
        toDistributor(o, "Order " + o.orderNo() + " is on its way", "Every truck for order " + o.orderNo()
                + " has left the plant.\n\nWhen the cement arrives, confirm receipt in the portal (or report short or broken bags): "
                + portal(o), "dispatched");
    }

    /* ------------------------------------------------------------ loading */

    /** One line per truck waiting to load. */
    private String trucks(OrderView o) {
        StringBuilder b = new StringBuilder();
        jdbc.sql("""
                SELECT slip_no, vehicle_reg, driver_name, driver_phone, quantity, uom FROM sales.loading_slips
                WHERE order_id = :o AND status = 'ISSUED' ORDER BY truck_seq
                """).param("o", o.id()).query().listOfRows().forEach(r -> b.append("  ").append(r.get("slip_no")).append("  ")
                .append(r.get("vehicle_reg") == null ? "truck to be named" : r.get("vehicle_reg"))
                .append(r.get("driver_name") == null ? "" : " · " + r.get("driver_name"))
                .append(" · ").append(qty((BigDecimal) r.get("quantity"), (String) r.get("uom"))).append('\n'));
        return b.isEmpty() ? "  (none waiting)\n" : b.toString();
    }

    /** The driver's own copy: slip number, where and when, and the check link the gate scans. */
    void driverSlip(OrderView o, UUID slipId) {
        Map<String, Object> s = jdbc.sql("""
                SELECT slip_no, token, driver_phone, vehicle_reg, quantity, uom, loading_point FROM sales.loading_slips WHERE id = :id
                """).param("id", slipId).query().singleRow();
        String phone = (String) s.get("driver_phone");
        if (phone == null || phone.isBlank()) {
            return;
        }
        String when = o.scheduledDate() == null ? "" : DAY.format(o.scheduledDate());
        Object point = s.get("loading_point");
        send(Message.sms(phone, "Golden Cement loading slip " + s.get("slip_no") + " for " + s.get("vehicle_reg") + ": "
                + qty((BigDecimal) s.get("quantity"), (String) s.get("uom")) + ", " + when
                + (point == null ? "" : ", loading point " + point) + ". Show this at the Tsopoli gate: "
                + link("/verify/" + s.get("token")), "loading-slip", slipId, "slip:" + slipId + ":" + phone + ":" + s.get("token")));
    }

    /** One truck left the plant through the gate, weighed and billed: the distributor hears it by text as it happens. */
    void truckLeft(OrderView o, Sales.SlipView s) {
        String net = s.netKg() == null ? "" : " (" + new DecimalFormat("#,##0.00").format(s.netKg().divide(new BigDecimal("1000"), 2, java.math.RoundingMode.HALF_UP)) + " t net)";
        sms(o, "Golden Cement: truck " + (s.vehicleReg() != null ? s.vehicleReg() : s.slipNo()) + " left the plant with "
                + qty(s.bagsLoaded() != null && "BAG".equals(s.uom()) ? s.bagsLoaded() : s.quantity(), s.uom()) + net + " for order " + o.orderNo()
                + (s.invoiceNo() != null ? ". Invoice " + s.invoiceNo() : s.companyTruck() ? ". It's invoiced once you confirm the delivery" : "")
                + ". Track it: " + portal(o), "truck-left:" + s.slipNo());
    }

    /** A Golden Cement truck's driver recorded the delivery at the distributor's site: they confirm it, and it is invoiced then. */
    void deliveryToConfirm(OrderView o, Sales.SlipView s, String receivedBy, String invoiceBy) {
        String truck = s.vehicleReg() != null ? s.vehicleReg() : s.slipNo();
        sms(o, "Golden Cement: truck " + truck + " delivered " + qty(s.bagsLoaded() != null && "BAG".equals(s.uom()) ? s.bagsLoaded() : s.quantity(), s.uom())
                + " for order " + o.orderNo() + (receivedBy == null ? "" : ", received by " + receivedBy) + ". Confirm the delivery: " + portal(o)
                + ". It's invoiced then, or automatically on " + invoiceBy + ".", "delivery-to-confirm:" + s.slipNo());
    }

    /** No confirmation came in time: the delivery was invoiced without it. */
    void deliveryInvoicedUnconfirmed(OrderView o, Sales.SlipView s, String invoiceNo) {
        String truck = s.vehicleReg() != null ? s.vehicleReg() : s.slipNo();
        String body = "Truck " + truck + "'s delivery for order " + o.orderNo() + " wasn't confirmed in time, so it is invoiced without your confirmation"
                + (invoiceNo == null ? "" : ": invoice " + invoiceNo) + ". If something was short or broken, raise a claim on the order.\n" + portal(o);
        toDistributor(o, "Delivery invoiced: " + o.orderNo(), body, "delivery-auto:" + s.slipNo());
        officer(o, "Delivery invoiced without confirmation: " + o.orderNo(), o.customerName() + " didn't confirm " + truck + "'s delivery in time, so it is invoiced"
                + (invoiceNo == null ? "" : " (" + invoiceNo + ")") + ".", "delivery-auto:" + s.slipNo());
    }

    /** The distributor's truck broke down at the plant before it was loaded: they name another truck for the slip. */
    void truckBrokeDown(OrderView o, String slipNo, String truck, String reason, String collectBy) {
        String until = collectBy == null ? "" : " Collect by " + collectBy + ".";
        sms(o, "Golden Cement: truck " + truck + " broke down at the plant before loading (slip " + slipNo + "). Name a replacement truck: "
                + portal(o) + until, "breakdown:" + slipNo + ":" + truck);
        officer(o, "Truck broke down: " + slipNo, o.customerName() + "'s truck " + truck + " broke down at the plant before it was loaded: " + reason
                + ".\n\nThe slip is back with the distributor to name a replacement truck." + until, "breakdown:" + slipNo + ":" + truck);
    }

    /** The distributor reported their truck broke down on the road after it left with the cement. */
    void roadBreakdown(OrderView o, String slipNo, String truck, String note, String replacementReg) {
        officer(o, "Truck broke down on the road: " + slipNo, o.customerName() + "'s truck " + truck + " broke down after it left the plant"
                + (replacementReg == null ? "" : ". The load moved to " + replacementReg) + ".\n\n" + note
                + "\n\nThe cement is billed and theirs, so nothing changes in the books.", "road-breakdown:" + slipNo + ":" + note.hashCode());
    }

    void held(OrderView o, String slipNo, String reason) {
        String body = "Truck on slip " + slipNo + " (order " + o.orderNo() + ", " + o.customerName() + ") is held at the weighbridge.\n\n"
                + reason + "\n\nRelease or cancel it here: " + link("/sales/plan");
        for (String to : managers()) {
            email(to, "Truck held at the weighbridge: " + slipNo, body, o, "held:" + slipNo);
        }
        officer(o, "Truck held: " + slipNo, body, "held:" + slipNo);
    }

    /* ------------------------------------------------------------ distributor requests */

    void claimRaised(OrderView o, String claimNo, String kind, String text) {
        String body = o.customerName() + " reported a problem with order " + o.orderNo() + " (" + kind.toLowerCase() + "):\n\n  " + text
                + "\n\nLook at it here: " + link("/sales/claims");
        for (String to : managers()) {
            email(to, "Claim " + claimNo + " on order " + o.orderNo(), body, o, "claim:" + claimNo);
        }
        officer(o, "Claim " + claimNo + " on order " + o.orderNo(), body, "claim:" + claimNo);
    }

    void claimDecided(OrderView o, String claimNo, String status, String resolution) {
        boolean accepted = "ACCEPTED".equals(status);
        toDistributor(o, "Claim " + claimNo + (accepted ? " accepted" : " not accepted"),
                "Your claim " + claimNo + " on order " + o.orderNo() + (accepted ? " has been accepted." : " was not accepted.")
                        + (resolution == null ? "" : "\n\n" + resolution)
                        + (accepted ? "\n\nFinance will send a credit note for the agreed amount." : ""), "claim:" + claimNo + ":" + status);
        if (accepted) {
            for (String to : emailsOf(Roles.FINANCE_SUPERVISOR)) {
                email(to, "Credit note needed: claim " + claimNo, "Sales accepted claim " + claimNo + " from " + o.customerName()
                        + " on order " + o.orderNo() + ".\n\n" + (resolution == null ? "" : resolution + "\n\n")
                        + "Raise the credit note against the invoice for this order: " + link("/finance/billing/invoices?q=" + o.orderNo()),
                        o, "claim-cn:" + claimNo);
            }
        }
    }

    /* ------------------------------------------------------------ retailers' orders (never Golden Cement's business) */

    /** A retailer ordered from the distributor's stock: the owners hear about it. */
    void retailerOrderPlaced(UUID customerId, UUID orderId, String orderNo, String retailer, String summary) {
        String body = retailer + " ordered from your stock: " + summary + ".\n\nNothing is set aside until they pay you. Approve or decline it: "
                + link("/portal/retailer-orders/" + orderId);
        for (String to : distributorEmails(customerId)) {
            send(Message.email(to, retailer + " ordered " + summary + " (" + orderNo + ")", body + sign(customerId), "retailer_order", orderId,
                    "retailer-order:" + orderId + ":placed:" + to));
        }
    }

    /** The distributor approved, declined, handed over or cancelled a retailer's order: the retailer hears about it. */
    void retailerOrderChanged(UUID customerId, UUID orderId, String orderNo, String retailerId, String step, String text) {
        String to = jdbc.sql("SELECT email FROM sales.distributor_users WHERE customer_id = :c AND user_id = :u AND active")
                .param("c", customerId).param("u", retailerId).query(String.class).optional().orElse(null);
        if (to == null) {
            return;
        }
        send(Message.email(to, "Your order " + orderNo + ": " + step, text + "\n\nSee it here: " + link("/portal/retailer-orders/" + orderId)
                + sign(customerId), "retailer_order", orderId, "retailer-order:" + orderId + ":" + step));
    }

    void retailerBilling(UUID customer, String retailer, UUID subject, String step, String title, String text, boolean toOwners) {
        String destination = link("/portal/retailer-billing");
        List<String> recipients = toOwners ? List.copyOf(distributorEmails(customer)) : jdbc.sql(
                "SELECT email FROM sales.distributor_users WHERE customer_id=:c AND user_id=:u AND active AND deleted_at IS NULL")
                .param("c",customer).param("u",retailer).query(String.class).list();
        for (String to : recipients) send(Message.email(to,title,text+"\n\nOpen your trade account: "+destination+sign(customer),
                "retailer_billing",subject,"retailer-billing:"+subject+":"+step+":"+to));
    }

    /** Signed by the distributor: retailers deal with them, not with Golden Cement. */
    private String sign(UUID customerId) {
        return "\n\n" + customers.get(customerId).name();
    }

    void paymentReversed(OrderView o,String receiptNo,String reason){
        String body="Receipt "+receiptNo+" was reversed: "+reason+". Check your order before sending a truck.\n\nOrder: "+portal(o);
        toDistributor(o,"Payment reversed for "+o.orderNo(),body,"payment-reversed:"+receiptNo);
        officer(o,"Payment reversed for "+o.orderNo(),body,"payment-reversed:"+receiptNo);
    }

    void paymentChecked(OrderView o,UUID noticeId,boolean found,BigDecimal amount,String receiptNo,String note){
        String subject=found?"Payment verified for "+o.orderNo():"Payment needs checking for "+o.orderNo();
        String body=found?"Accounts verified GHS "+money(amount)+". Receipt "+receiptNo+".\n\n"+("CONFIRMED".equals(o.status())?"Your order is confirmed and loading slips are ready.":"SUBMITTED".equals(o.status())?"Payment is recorded. Your order is awaiting the sales manager's approval.":"Your payment is recorded. "+(o.creditMessage()==null?"Check your order for the next step.":o.creditMessage())):"Accounts could not find the payment.\n\n"+note;
        toDistributor(o,subject,body+"\n\nView order: "+portal(o),"payment-check:"+noticeId+":"+found);
        officer(o,subject,body,"payment-check:"+noticeId+":"+found);
        if (found && Set.of("CONFIRMED", "LOADING").contains(o.status())) {
            String instruction = "Payment confirmed for " + o.orderNo() + ". Receipt " + receiptNo
                    + ". Trucks may come to the gate with their loading slips.";
            for (String to : emailsOf(Roles.WEIGHBRIDGE_OPERATOR)) {
                email(to, subject, instruction + "\n" + trucks(o), o, "payment-plant:" + noticeId);
            }
            jdbc.sql("SELECT id, driver_phone FROM sales.loading_slips WHERE order_id = :o AND status = 'ISSUED'")
                    .param("o", o.id()).query().listOfRows().forEach(s -> {
                        String phone = (String) s.get("driver_phone");
                        if (phone != null && !phone.isBlank()) send(Message.sms(phone, instruction,
                                "loading-slip", (UUID) s.get("id"), "payment-driver:" + noticeId + ":" + s.get("id")));
                    });
        }
    }

    /* ------------------------------------------------------------ wallet top-ups */

    /** A distributor says they paid in to top up their wallet: the cashiers check it. */
    void topUpReported(UUID customerId, UUID noticeId, BigDecimal amount, String method, String reference) {
        CustomerView c = customers.get(customerId);
        String body = c.name() + " says they paid GHS " + money(amount) + " by " + method.toLowerCase(Locale.ROOT).replace('_', ' ')
                + " to top up their wallet (reference " + reference + ").\n\nCheck it and verify it here: " + link("/finance/receivables/notices") + sign();
        for (String to : emailsOf(Roles.CASHIER)) {
            send(Message.email(to, "Wallet top-up to check: " + c.name() + ", GHS " + money(amount), body, "payment_notice", noticeId,
                    "topup:" + noticeId + ":" + to.toLowerCase(Locale.ROOT)));
        }
    }

    /** The cashier found (or couldn't find) a top-up: the distributor hears either way. */
    void topUpChecked(UUID customerId, UUID noticeId, boolean found, BigDecimal amount, String receiptNo, String note) {
        String subject = found ? "Your wallet is topped up: GHS " + money(amount) : "We couldn't find your wallet top-up";
        String body = (found
                ? "Accounts found your payment of GHS " + money(amount) + " (receipt " + receiptNo + "). It's in your wallet now and pays for your next order."
                : "Accounts couldn't find your top-up payment." + (note == null || note.isBlank() ? "" : "\n\n" + note))
                + "\n\nOpen your wallet: " + link("/portal/wallet") + sign();
        for (String to : distributorEmails(customerId)) {
            send(Message.email(to, subject, body, "payment_notice", noticeId, "topup-check:" + noticeId + ":" + found + ":" + to.toLowerCase(Locale.ROOT)));
        }
    }

    void paymentNotice(OrderView o, BigDecimal amount, String method, String reference) {
        String body = o.customerName() + " says they paid GHS " + money(amount) + " by " + method.toLowerCase().replace('_', ' ')
                + " for order " + o.orderNo() + " (reference " + reference + ").\n\nFind the money and post the receipt: "
                + link("/finance/receivables/receipts");
        for (String to : emailsOf(Roles.CASHIER)) {
            email(to, "Payment to check: " + o.customerName() + ", GHS " + money(amount), body, o, "notice:" + reference);
        }
        officer(o, "Payment notice for " + o.orderNo(), body, "notice:" + reference);
    }

    void applicationSubmitted(String appNo, String business, String officerName, UUID applicationId) {
        for (String to : managers()) {
            send(Message.email(to, "New distributor to approve: " + business,
                    officerName + " has sent the application for " + business + " (" + appNo + ").\n\nLook at it here: "
                            + link("/sales/applications") + sign(), "application", applicationId, "app:" + applicationId + ":submitted"));
        }
    }

    void applicationDecided(String officerEmail, String appNo, String business, String status, String note, UUID applicationId) {
        if (officerEmail == null) {
            return;
        }
        send(Message.email(officerEmail, "Application " + appNo + ": " + status.toLowerCase(),
                business + "'s application was " + status.toLowerCase() + "." + (note == null ? "" : "\n\n" + note) + sign(),
                "application", applicationId, "app:" + applicationId + ":" + status));
    }

    /* ------------------------------------------------------------ two-step sign-in (2FA) */

    /** Golden Cement removed someone's authenticator and passkeys (a lost or new phone): tell them, in case they didn't ask. */
    void secondFactorReset(UUID customerId, String email, String name, String byName, String userId) {
        send(Message.email(email, "Your two-step sign-in was reset",
                "Hello " + name + ",\n\n" + byName + " at " + settings.text(SettingKey.COMPANY_NAME)
                        + " removed the authenticator app and passkeys from your portal sign-in.\n\n"
                        + "The next time you pay from your wallet or send an order, you'll set up your authenticator app again: "
                        + "keep your phone with you.\n\nIf you didn't ask for this, call your sales officer at once." + sign(),
                "customer", customerId, "2fa-reset:" + userId + ":" + UUID.randomUUID()));
    }

    /* ------------------------------------------------------------ distributors registering themselves */

    void registrationLink(String email, String name, String link, UUID registrationId) {
        send(Message.email(email, "Confirm your distributor registration",
                "Hello " + name + ",\n\nTo send your registration to " + settings.text(SettingKey.COMPANY_NAME)
                        + "'s sales team, open this link within 24 hours and press Confirm:\n\n" + link
                        + "\n\nIf you did not register, ignore this email: nothing is sent without the confirmation." + sign(),
                "registration", registrationId, "reg:" + registrationId + ":link"));
    }

    /** The same sign-up page answer for an address already known, so the page never says which addresses are. */
    void registrationKnown(String email, UUID registrationId) {
        send(Message.email(email, "Your distributor registration",
                "We received a registration for this email address, but it already has a distributor account or an application "
                        + "with our sales team.\n\nSign in at " + link("/") + " (use \"Forgot password\" there if you need to), "
                        + "or contact your sales officer." + sign(),
                "registration", registrationId, "reg:" + registrationId + ":known"));
    }

    void selfRegistered(String appNo, String business, UUID applicationId) {
        for (String to : managers()) {
            send(Message.email(to, "New distributor to approve: " + business,
                    business + " registered online and confirmed their email (" + appNo + "). Name their sales officer when you approve."
                            + "\n\nLook at it here: " + link("/sales/applications") + sign(),
                    "application", applicationId, "app:" + applicationId + ":submitted"));
        }
    }

    void applicantDecided(String email, String name, String business, boolean approved, String text, UUID applicationId) {
        send(Message.email(email, approved ? "Your distributor account is open" : "Your distributor registration: " + business,
                "Hello " + name + ",\n\n" + text + sign(), "application", applicationId,
                "app:" + applicationId + ":applicant:" + (approved ? "APPROVED" : "REJECTED")));
    }

    /* ------------------------------------------------------------ live screens */

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void live(SalesEvents.OrderStatusChanged e) {
        if (live.subscribers() == 0 || SeedFlag.active()) {
            return;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("orderId", e.orderId().toString());
        m.put("orderNo", e.orderNo());
        m.put("customer", e.customerName());
        m.put("from", e.fromStatus());
        m.put("to", e.toStatus());
        m.put("total", e.total());
        m.put("tonnes", e.tonnes());
        m.put("at", e.occurredAt());
        try {
            live.publish("order", m);
            live.publish("activity", Map.of("type", "ORDER_" + e.toStatus(), "ref", e.orderNo(), "party", e.customerName(),
                    "amount", e.total(), "id", e.orderId().toString(), "at", e.occurredAt()));
        } catch (RuntimeException ex) {
            log.debug("Live update not sent: {}", ex.getMessage());
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    void liveSlip(SalesEvents.LoadingSlipChanged e) {
        if (live.subscribers() == 0 || SeedFlag.active()) {
            return;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("slipId", e.slipId().toString());
        m.put("slipNo", e.slipNo());
        m.put("orderNo", e.orderNo());
        m.put("status", e.status());
        m.put("vehicle", e.vehicleReg());
        m.put("loadingPoint", e.loadingPoint());
        live.publish("slip", m);
    }

    /* ------------------------------------------------------------ helpers */

    /** Every message goes out through here. Demo seeding sends nothing. */
    private void send(Message m) {
        if (SeedFlag.active() || m.recipient() == null || m.recipient().isBlank()) {
            return;
        }
        notifications.queue(m);
    }

    private void toDistributor(OrderView o, String subject, String body, String step) {
        for (String to : distributorEmails(o.customerId())) {
            email(to, subject, body, o, step);
        }
    }

    private void officer(OrderView o, String subject, String body, String step) {
        String to = officerEmail(o);
        if (to != null) {
            email(to, subject, body + "\n\n" + link("/sales/orders/" + o.id()), o, step + ":officer");
        }
    }

    private void sms(OrderView o, String text, String step) {
        CustomerView c = customers.get(o.customerId());
        if (c.phone() != null && !c.phone().isBlank()) {
            send(Message.sms(c.phone(), text, "order", o.id(), "order:" + o.id() + ":sms:" + step));
        }
    }

    private void email(String to, String subject, String body, OrderView o, String step) {
        send(Message.email(to, subject, body + sign(), "order", o.id(),
                "order:" + o.id() + ":" + step + ":" + o.version() + ":" + to.toLowerCase(Locale.ROOT)));
    }

    /** The account's email plus every active owner. */
    Set<String> distributorEmails(UUID customerId) {
        Set<String> out = new LinkedHashSet<>();
        CustomerView c = customers.get(customerId);
        if (c.email() != null && !c.email().isBlank()) {
            out.add(c.email().trim().toLowerCase(Locale.ROOT));
        }
        // Retailers buy from the distributor's stock: Golden Cement's orders are the owners' business only.
        jdbc.sql("SELECT email FROM sales.distributor_users WHERE customer_id = :c AND active AND access = 'OWNER'")
                .param("c", customerId).query(String.class).list()
                .forEach(e -> out.add(e.trim().toLowerCase(Locale.ROOT)));
        return out;
    }

    /** The sales manager, plus today's stand-in. */
    Set<String> managers() {
        Set<String> out = new LinkedHashSet<>(emailsOf(Roles.SALES_MANAGER));
        for (String id : jdbc.sql("SELECT deputy_id FROM sales.stand_ins WHERE current_date BETWEEN from_date AND until_date")
                .query(String.class).list()) {
            try {
                staff.member(id).filter(StaffApi.Member::enabled).map(StaffApi.Member::email).ifPresent(out::add);
            } catch (RuntimeException e) {
                log.warn("Could not look up the sales manager's stand-in: {}", e.getMessage());
            }
        }
        return out;
    }

    private List<String> emailsOf(String role) {
        try {
            return staff.withRole(role).stream().filter(StaffApi.Member::enabled).map(StaffApi.Member::email)
                    .filter(e -> e != null && !e.isBlank()).toList();
        } catch (RuntimeException e) {
            log.warn("Could not look up {} for a sales notice: {}", role, e.getMessage());
            return List.of();
        }
    }

    private String officerEmail(OrderView o) {
        if (o.officerId() == null) {
            return null;
        }
        try {
            return staff.member(o.officerId()).filter(StaffApi.Member::enabled).map(StaffApi.Member::email).orElse(null);
        } catch (RuntimeException e) {
            log.warn("Could not look up the sales officer for {}: {}", o.orderNo(), e.getMessage());
            return null;
        }
    }

    private String summary(OrderView o) {
        StringBuilder b = new StringBuilder();
        jdbc.sql("SELECT description, quantity, uom, kind FROM sales.order_lines WHERE order_id = :o ORDER BY line_no")
                .param("o", o.id()).query().listOfRows().forEach(l -> {
                    if ("PRODUCT".equals(l.get("kind"))) {
                        b.append("  ").append(qty((BigDecimal) l.get("quantity"), (String) l.get("uom"))).append("  ")
                                .append(l.get("description")).append('\n');
                    } else {
                        b.append("  ").append(l.get("description")).append('\n');
                    }
                });
        b.append("  Total GHS ").append(money(o.total())).append(" (").append(Amounts.quantityText(o.tonnes()))
                .append(" t, ").append(o.trucks()).append(o.trucks() == 1 ? " truck" : " trucks").append(")\n");
        LocalDate d = o.scheduledDate() != null ? o.scheduledDate() : o.requestedDate();
        b.append("  ").append("DELIVERY".equals(o.collection()) ? "Delivery " : "Pickup ").append(DAY.format(d)).append('\n');
        return b.toString();
    }

    private static String summaryLine(OrderView o) {
        return Amounts.quantityText(o.tonnes()) + " t, GHS " + money(o.total());
    }

    private static String qty(BigDecimal q, String uom) {
        String n = Amounts.quantityText(q);
        return switch (uom) {
            case "BAG" -> n + " bags";
            case "TONNE" -> n + " t";
            default -> n + " " + uom.toLowerCase(Locale.ROOT);
        };
    }

    static String money(BigDecimal v) {
        return new DecimalFormat("#,##0.00").format(v == null ? BigDecimal.ZERO : v);
    }

    private String portal(OrderView o) {
        return link("/portal/orders/" + o.id());
    }

    private String link(String path) {
        return properties.publicBaseUrl() + path;
    }

    private String sign() {
        return "\n\n" + settings.text(SettingKey.COMPANY_NAME) + " · Sales";
    }
}
