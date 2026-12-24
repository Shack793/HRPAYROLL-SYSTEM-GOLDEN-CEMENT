package com.pms.finance.sales.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** The shapes of the sales module: orders, lines, loading slips, and what the screens show. */
public final class Sales {

    private Sales() {
    }

    /** Where an order can go from each status. */
    static final Map<String, Set<String>> NEXT = Map.ofEntries(
            Map.entry("DRAFT", Set.of("SUBMITTED", "CANCELLED")),
            Map.entry("SUBMITTED", Set.of("SUBMITTED", "APPROVED", "RETURNED", "REJECTED", "CANCELLED")),
            Map.entry("RETURNED", Set.of("SUBMITTED", "CANCELLED")),
            Map.entry("APPROVED", Set.of("CONFIRMED", "CREDIT_HOLD", "CANCELLED")),
            Map.entry("CREDIT_HOLD", Set.of("CONFIRMED", "CREDIT_HOLD", "SUBMITTED", "CANCELLED")),
            Map.entry("CONFIRMED", Set.of("CREDIT_HOLD", "LOADING", "SUBMITTED", "CANCELLED", "DISPATCHED")),
            Map.entry("LOADING", Set.of("DISPATCHED", "CREDIT_HOLD", "CANCELLED")),
            Map.entry("DISPATCHED", Set.of("DELIVERED")),
            Map.entry("DELIVERED", Set.of("CLOSED")),
            Map.entry("CLOSED", Set.of()),
            Map.entry("REJECTED", Set.of()),
            Map.entry("CANCELLED", Set.of()));

    /** Statuses in which the order is still going somewhere (for "active orders"). */
    static final List<String> ACTIVE = List.of("SUBMITTED", "RETURNED", "APPROVED", "CREDIT_HOLD", "CONFIRMED", "LOADING", "DISPATCHED");
    /** Statuses that count as sold (approved and not cancelled). */
    static final List<String> SOLD = List.of("CONFIRMED", "LOADING", "DISPATCHED", "DELIVERED", "CLOSED");

    /**
     * Sales staff see a distributor's order only once it has been sent to Golden Cement. Until then (a draft, or a
     * retailer's order waiting for, or declined by, the distributor) it is the distributor's business alone. SQL over
     * {@code sales.orders o}.
     */
    static final String SENT = "(o.channel <> 'PORTAL' OR o.submitted_at IS NOT NULL)";
    /** The distributor's own steps with a retailer's order, never shown to Golden Cement. */
    static final List<String> DISTRIBUTOR_ONLY_EVENTS = List.of("SENT_FOR_REVIEW", "REVIEW_DECLINED");

    static boolean sent(OrderView o) {
        return !"PORTAL".equals(o.channel()) || o.submittedAt() != null;
    }

    public record OrderView(UUID id, String orderNo, UUID customerId, String customerName, String customerCode, String accountType,
                     String channel, String status, String collection, UUID siteId, String siteName, String siteAddress,
                     LocalDate requestedDate, LocalDate scheduledDate, Integer loadingPoint, String paymentMethod,
                     OffsetDateTime priceFixedAt, LocalDate priceValidUntil, BigDecimal net, BigDecimal tax, BigDecimal total,
                     BigDecimal tonnes, int trucks, String notes, String decisionNote, String createdBy, String createdName,
                     OffsetDateTime submittedAt, String decidedBy, String decidedName, OffsetDateTime decidedAt,
                     UUID reservationId, String creditReasons, String creditMessage, UUID proformaDocId,
                     OffsetDateTime deliveredAt, String officerId, String officerName, int version,
                     OffsetDateTime createdAt, OffsetDateTime updatedAt, OffsetDateTime fullyPaidAt, OffsetDateTime pickupDeadline, OffsetDateTime pickupExpiredAt,
                     String reviewStatus, OffsetDateTime reviewRequestedAt, String reviewedName, OffsetDateTime reviewedAt, String reviewNote) {
    }

    public record LineView(UUID id, int lineNo, String sku, String description, BigDecimal quantity, String uom,
                    BigDecimal unitPrice, BigDecimal listPrice, BigDecimal net, String taxCode, BigDecimal tax,
                    BigDecimal tonnes, BigDecimal perTruck, String kind, List<BigDecimal> loads) {
    }

    public record EventView(long id, OffsetDateTime at, String actorName, String kind, String fromStatus, String toStatus, String note) {
    }

    public record SlipView(UUID id, String slipNo, String token, UUID orderId, String orderNo, int truckSeq, String sku, BigDecimal quantity,
                    String uom, BigDecimal tonnes, String status, UUID truckId, String vehicleReg, String driverName,
                    String driverPhone, Integer loadingPoint, BigDecimal tareKg, BigDecimal grossKg, BigDecimal netKg,
                    BigDecimal bagsLoaded, String weighbridgeTicket, String holdReason, OffsetDateTime weighedInAt,
                    OffsetDateTime loadedAt, OffsetDateTime dispatchedAt, OffsetDateTime receivedAt, UUID invoiceId,
                    String invoiceNo, LocalDate scheduledDate, String customerName, OffsetDateTime pickupAt,
                    OffsetDateTime leftAt, String loadedBy, OffsetDateTime enteredAt, String brokeDownReg, OffsetDateTime brokeDownAt,
                    String breakdownReason, OffsetDateTime roadBreakdownAt, String roadBreakdownNote, String roadBreakdownReg,
                    Integer loadIndex, LocalDate collectOn, OffsetDateTime collectBy, OffsetDateTime expiredAt) {
    }

    /** One check the sales manager sees before deciding: ok, warn or stop. */
    public record Check(String key, String level, String text) {
    }

    public record ClaimView(UUID id, String claimNo, UUID orderId, String orderNo, UUID slipId, String slipNo, String kind,
                     BigDecimal quantity, String description, String status, String resolution, String raisedName,
                     String decidedName, OffsetDateTime decidedAt, OffsetDateTime createdAt, String customerName, int photos) {
    }

    public record NoticeView(UUID id, BigDecimal amount, String method, String reference, LocalDate paidOn, String status,
                      String raisedName, boolean hasSlip, OffsetDateTime createdAt, UUID receiptId, String receiptNo, BigDecimal verifiedAmount, String checkNote) {
    }

    public record OrderDetail(OrderView order, List<LineView> lines, List<SlipView> slips, List<EventView> events,
                       List<Check> checks, List<Map<String, Object>> invoices, List<ClaimView> claims, List<NoticeView> notices,
                       Actions can, List<OrderTruckPlans.PlannedTruck> plannedTrucks, boolean weighbridgeDispatch, BigDecimal paymentAmount,
                       OrderChanges.Amendment amendment, List<OrderLoadDays.LoadDay> loadDays, int truckDaySpread) {
    }

    /** What the person looking at an order may do with it now. */
    public record Actions(boolean edit, boolean submit, boolean approve, boolean cancel, boolean recheck, boolean confirmReceipt,
                   boolean claim, boolean assignTrucks, boolean reschedule, boolean payNotice, boolean askOverride,
                   boolean payFromWallet) {
    }

    /* ------------------------------------------------------------ inputs */

    /** {@code loads}: bulk only, the tankers chosen (tonnes each); bags are shared over trucks by the system. */
    public record LineInput(String sku, BigDecimal quantity, List<BigDecimal> loads) {
        public LineInput(String sku, BigDecimal quantity) {
            this(sku, quantity, null);
        }
    }

    /**
     * {@code loadDays}: a collection day for each truck (all the same day, or different days); {@code requestedDate} is the
     * first truck's day, and trucks given no day of their own take it.
     */
    public record OrderInput(UUID customerId, List<LineInput> lines, String collection, UUID siteId, LocalDate requestedDate,
                      String paymentMethod, String notes, Boolean submit, List<OrderTruckPlans.Selection> plannedTrucks,
                      List<OrderLoadDays.LoadDay> loadDays) {
        public OrderInput(UUID customerId,List<LineInput> lines,String collection,UUID siteId,LocalDate requestedDate,String paymentMethod,String notes,Boolean submit){this(customerId,lines,collection,siteId,requestedDate,paymentMethod,notes,submit,null,null);}
        public OrderInput(UUID customerId,List<LineInput> lines,String collection,UUID siteId,LocalDate requestedDate,String paymentMethod,String notes,Boolean submit,List<OrderTruckPlans.Selection> plannedTrucks){this(customerId,lines,collection,siteId,requestedDate,paymentMethod,notes,submit,plannedTrucks,null);}

        /** The first truck's day as the order's day. */
        OrderInput withFirstDay() {
            LocalDate first = loadDays == null ? null : OrderLoadDays.first(loadDays.stream().filter(java.util.Objects::nonNull).filter(d -> d.day() != null).toList());
            return first == null ? this : new OrderInput(customerId, lines, collection, siteId, first, paymentMethod, notes, submit, plannedTrucks, loadDays);
        }
    }

    /** {@code loadDays}: each truck's day as the sales manager sets it; without them, {@code scheduledDate} moves every truck together. */
    public record DecisionInput(String note, LocalDate scheduledDate, Integer loadingPoint, List<OrderLoadDays.LoadDay> loadDays) {
        public DecisionInput(String note, LocalDate scheduledDate, Integer loadingPoint) {
            this(note, scheduledDate, loadingPoint, null);
        }
    }

    /** A truck named on a slip, and/or the day it comes ({@code collectOn}); a day alone keeps the truck already named. */
    public record TruckAssignment(UUID slipId, UUID truckId, String vehicleReg, String driverName, String driverPhone, OffsetDateTime pickupAt,
                                  LocalDate collectOn) {
        public TruckAssignment(UUID slipId, UUID truckId, String vehicleReg, String driverName, String driverPhone) {
            this(slipId, truckId, vehicleReg, driverName, driverPhone, null, null);
        }
        public TruckAssignment(UUID slipId, UUID truckId, String vehicleReg, String driverName, String driverPhone, OffsetDateTime pickupAt) {
            this(slipId, truckId, vehicleReg, driverName, driverPhone, pickupAt, null);
        }
    }

    /** A priced order before it is saved. */
    public record Priced(List<PricedLine> lines, BigDecimal net, BigDecimal tax, BigDecimal total, BigDecimal tonnes, int trucks) {
    }

    public record PricedLine(String sku, String description, BigDecimal quantity, String uom, BigDecimal unitPrice, BigDecimal net,
                      String taxCode, BigDecimal tax, BigDecimal tonnes, BigDecimal perTruck, String kind, List<BigDecimal> loads) {
    }

    /** A product a distributor can order, with their price. */
    /** {@code stock}: AVAILABLE, LIMITED or MADE_TO_ORDER (never quantities), or null when the store doesn't keep the product. */
    public record CatalogItem(String sku, String name, String category, String uom, BigDecimal kgPerUnit, BigDecimal unitPrice,
                       String taxCode, BigDecimal taxRate, BigDecimal perTruck, String priceList, String stock,
                       BigDecimal leastPerTruck, List<BigDecimal> loadSizes) {
    }
}
