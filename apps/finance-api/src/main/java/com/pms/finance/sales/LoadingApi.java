package com.pms.finance.sales;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Loading slips for the plant: what the gate, the weighbridge, the loading bay and the fleet need from
 * sales. Sales stays in charge of the slip, the order and billing; the plant reports what happened to
 * the truck. Every call runs in the caller's transaction.
 */
public interface LoadingApi {

    /** Scanners read the full QR URL printed on the slip, while typists use its number or token. No URL is fetched. */
    static String reference(String input) {
        if (input == null) return "";
        String value = input.strip();
        try {
            String path = java.net.URI.create(value).getPath();
            java.util.regex.Matcher match = java.util.regex.Pattern.compile("/verify/([A-Za-z0-9_-]{16,128})/?").matcher(path == null ? "" : path);
            if (match.matches()) value = match.group(1);
        } catch (IllegalArgumentException ignored) { /* An ordinary typed number is checked below. */ }
        // Original loading slips use case-sensitive, URL-safe tokens. Document tokens use lowercase hex.
        if (value.matches("[a-fA-F0-9]{32}")) return value.toLowerCase(java.util.Locale.ROOT);
        return value.regionMatches(true,0,"LS-",0,3) ? value.toUpperCase(java.util.Locale.ROOT) : value;
    }

    /** A slip by its number (LS-2026-000123) or the token in its QR code. */
    Optional<Slip> find(String ref);

    Optional<Slip> slip(UUID slipId);

    /** The loading slip's stored PDF document, printed now if it hasn't been yet. For read-only views (the report windows). */
    UUID slipDocument(UUID slipId);

    /**
     * The slip, for the distributor's portal: only a truck on one of the signed-in user's own orders (a retailer, only the
     * orders they placed). Anyone else's is "not found", as if it weren't there.
     */
    Slip portalSlip(UUID slipId);

    /** The slip a truck is here for: the first of {@link #openSlipsForVehicle}. */
    default Optional<Slip> openSlipForVehicle(String vehicleReg) {
        return openSlipsForVehicle(vehicleReg).stream().findFirst();
    }

    /**
     * Every slip still open for a truck, matched on its registration, the one it is here for first: a slip it is part-way
     * through (weighed in during the last two days), then today's booking, then the latest earlier one, then any booked for a
     * later day. Two trips on one booking go in turn. Used and cancelled slips are never among them.
     */
    List<Slip> openSlipsForVehicle(String vehicleReg);

    /**
     * Slips matching what someone types: part of the slip or order number, the truck, the customer or the driver. Slips
     * still to leave come first, then those already dispatched (newest first), then cancelled ones. Nothing typed: the
     * trucks released for loading.
     */
    List<Slip> search(String text, int limit);

    /** May this truck come in? The same checks the gate and the weigh-in make. */
    GateCheck gate(String ref);

    /** Trucks expected on a day: slips of confirmed and loading orders not yet gone, and those that left that day. */
    List<Slip> expected(LocalDate day);

    /** The truck was weighed empty: the slip is on the weighbridge. Refused if the order isn't released or the truck doesn't match. */
    Slip weighedIn(String ref, String vehicleReg, BigDecimal tareKg, String ticketNo, OffsetDateTime at);

    /**
     * The weighbridge closed the truck's unfinished weigh-in on this slip, because it came back on a later one: the slip is
     * open again, without its empty weight or bag count. Nothing happens to a slip that isn't weighed in or loaded.
     */
    Slip weighInWithdrawn(String ref, String reason);

    /**
     * The loading bay put the bags on the truck (bulk: filled it). Said again with another count, the count is corrected,
     * until the truck is weighed out or leaves. With the weighbridge dispatching, only after the empty weigh-in; without it,
     * once the gate has let the truck in.
     */
    Slip loaded(String ref, BigDecimal bagsLoaded);

    /**
     * The distributor's truck broke down inside the plant before it was loaded: the slip goes back to them without a truck or
     * its empty weight, with a new code for the replacement's driver, and the order has 24 more hours to collect.
     */
    Slip truckBrokeDown(String ref, String vehicleReg, String reason);

    /** The bay marked the truck loaded by mistake: it is back to waiting for loading, without its count. */
    Slip loadUndone(String ref, String reason);

    /**
     * Without the weighbridge dispatching, the gate let a truck the bay loaded out: it is dispatched and billed for what the
     * bay put on it, then it has left. Refused, in plain words, if sales no longer clears the load.
     */
    Slip dispatchedAtExit(String ref, OffsetDateTime at);

    /** The truck was weighed loaded: within tolerance it is dispatched and billed, otherwise held for the sales manager. */
    default WeighOut weighedOut(String ref, BigDecimal grossKg, BigDecimal tareKg, String ticketNo, OffsetDateTime at) {
        return weighedOut(ref, grossKg, tareKg, ticketNo, at, false);
    }

    /**
     * As above; a loaded weight typed by hand that the weighbridge supervisor reviews afterwards ({@code reviewedLater}) is
     * dispatched whatever its difference: the truck leaves, and the invoice bills the bags.
     */
    WeighOut weighedOut(String ref, BigDecimal grossKg, BigDecimal tareKg, String ticketNo, OffsetDateTime at, boolean reviewedLater);

    /** The gate let the truck in on this slip: the first time is kept, for the distributor's truck board. The first truck in starts its order's loading. */
    default void entered(UUID slipId, OffsetDateTime at) {
    }

    /** The gate let the dispatched truck on this slip out: it has left the plant. Nothing happens to a slip not dispatched. */
    void left(String ref, OffsetDateTime at);

    /** A company truck booked to deliver a confirmed delivery order: named on the order's next slip without a truck. */
    Slip assignCompanyTruck(UUID orderId, String vehicleReg, String driverName, String driverPhone);

    /** Set the collection time for one unused company-delivery slip. */
    void schedulePickup(UUID slipId, OffsetDateTime pickupAt);

    /** The booking was cancelled: the truck comes off its slip if the slip hasn't been used. */
    void releaseCompanyTruck(UUID slipId, String vehicleReg);

    /**
     * A company truck carrying (or booked to carry) this slip's load can't go on, usually a breakdown: another truck takes
     * the load. Noted on the order's timeline; the slip, its weights and waybill stay as they were.
     */
    void loadTransferred(String slipNo, String fromReg, String toReg, String reason);

    /**
     * A company truck delivered this slip's load: the driver confirmed who received it at the site. Noted on the order's
     * timeline; once every truck of a dispatched order is received, the order is delivered.
     */
    void deliveredToSite(String slipNo, String receivedBy, OffsetDateTime at, String note);

    record Slip(UUID id, String slipNo, String token, UUID orderId, String orderNo, String orderStatus, String collection, UUID customerId,
                String customerName, String customerCode, int truckSeq, String sku, String product, BigDecimal quantity, String uom,
                BigDecimal tonnes, String status, String vehicleReg, String driverName, String driverPhone, Integer loadingPoint,
                LocalDate scheduledDate, BigDecimal tareKg, BigDecimal grossKg, BigDecimal netKg, BigDecimal bagsLoaded,
                String weighbridgeTicket, String holdReason, OffsetDateTime weighedInAt, OffsetDateTime loadedAt,
                OffsetDateTime dispatchedAt, String invoiceNo, String loadedBy,
                /* A Golden Cement truck: it leaves with its waybill; the invoice follows the distributor's confirmation. */
                boolean companyTruck) {

        /** What the truck should weigh loaded, net: bags × their weight, or the bulk tonnes. */
        public BigDecimal expectedKg() {
            return tonnes == null ? null : tonnes.multiply(new BigDecimal("1000"));
        }

        public boolean bagged() {
            return "BAG".equals(uom);
        }

        /** What is on the truck, net: the bags the bay put on it (else the slip's) × their weight, or the bulk tonnes. */
        public BigDecimal loadedKg() {
            if (tonnes == null) {
                return null;
            }
            BigDecimal kg = tonnes.multiply(new BigDecimal("1000"));
            if (!bagged() || bagsLoaded == null || quantity == null || quantity.signum() == 0) {
                return kg;
            }
            return kg.multiply(bagsLoaded).divide(quantity, 1, java.math.RoundingMode.HALF_UP);
        }

        /** The loaded weight, once the empty weight is known: the empty weight plus what is on the truck. */
        public BigDecimal loadedGrossKg(BigDecimal emptyKg) {
            BigDecimal load = loadedKg();
            return emptyKg == null || load == null ? null : emptyKg.add(load).setScale(1, java.math.RoundingMode.HALF_UP);
        }
    }

    /**
     * May the truck on a slip come in and load. The plant sees no money: {@code cleared} says only whether sales has cleared the
     * load (paid, or on credit), and {@code problems} say in plain words what stands in the way.
     */
    record GateCheck(Slip slip, boolean mayEnter, List<String> problems, boolean cleared) {
    }

    /**
     * Where the money for a slip's order stands, for sales and finance (the integration look-up). Never sent to the plant.
     *
     * @param status     PAID, ON_CREDIT, NOT_PAID or ON_HOLD
     * @param truckValue what this slip's load is worth
     * @param needed     what the trucks still to leave are worth
     * @param available  cleared money the order can use (deposits less other orders' holds); null on credit
     * @param shortfall  how much more must be verified before loading; zero when cleared
     * @param verified   payments for this order the cashier found and receipted
     * @param awaiting   payments the distributor reported that the cashier hasn't checked yet
     */
    record Payment(String method, String status, boolean cleared, BigDecimal orderTotal, BigDecimal truckValue, BigDecimal needed,
                   BigDecimal available, BigDecimal shortfall, BigDecimal verified, BigDecimal awaiting, int awaitingCount,
                   BigDecimal creditLimit, BigDecimal creditAvailable, List<Receipt> receipts, String message) {
    }

    record Receipt(String receiptNo, BigDecimal amount, String method, LocalDate paidOn) {
    }

    record WeighOut(Slip slip, boolean held, String holdReason, String invoiceNo) {
    }
}
