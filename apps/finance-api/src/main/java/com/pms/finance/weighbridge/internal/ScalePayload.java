package com.pms.finance.weighbridge.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.platform.error.BusinessRuleException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * A scale PC's ticket as it arrives: the plant's own field names, or the snake_case and PascalCase names WeighTech's
 * Databridge sends (SmartPort accepts the same). Unknown fields are refused, so a misspelt field never goes missing quietly.
 */
final class ScalePayload {
    private ScalePayload() { }

    static final ZoneId PLANT_TIME = ZoneId.of("Africa/Accra");

    private static final Map<String, String> ALIASES = Map.ofEntries(
            Map.entry("ticket_no", "ticketNo"), Map.entry("TicketNo", "ticketNo"),
            Map.entry("vehicle_reg", "vehicleReg"), Map.entry("gh_truck_no", "vehicleReg"), Map.entry("GhTruckNo", "vehicleReg"),
            Map.entry("VehicleReg", "vehicleReg"), Map.entry("TruckNo", "vehicleReg"),
            Map.entry("Date", "date"), Map.entry("Gross", "gross"), Map.entry("Tare", "tare"), Map.entry("Net", "net"),
            Map.entry("Weight", "weight"), Map.entry("Operation", "operation"), Map.entry("movement_type", "operation"),
            Map.entry("Status", "status"), Map.entry("loading_slip_ref", "loadingSlipRef"), Map.entry("LoadingSlipRef", "loadingSlipRef"),
            Map.entry("supplier_code", "supplierCode"), Map.entry("SupplierCode", "supplierCode"),
            Map.entry("item_code", "itemCode"), Map.entry("ItemCode", "itemCode"), Map.entry("Material", "material"),
            Map.entry("waybill_no", "waybillNo"), Map.entry("WaybillNo", "waybillNo"),
            Map.entry("waybill_kg", "waybillKg"), Map.entry("WaybillKg", "waybillKg"),
            Map.entry("appointment_no", "appointmentNo"), Map.entry("AppointmentNo", "appointmentNo"),
            Map.entry("Driver", "driver"), Map.entry("driver_phone", "driverPhone"), Map.entry("DriverPhone", "driverPhone"),
            Map.entry("trailer_no", "trailerNo"), Map.entry("TrailerNo", "trailerNo"), Map.entry("Operator", "operator"),
            Map.entry("scale_name", "scaleName"), Map.entry("ScaleName", "scaleName"), Map.entry("Bridge", "bridge"),
            Map.entry("Manual", "manual"), Map.entry("is_manual", "manual"), Map.entry("capture_method", "captureMethod"),
            Map.entry("CaptureMethod", "captureMethod"));
    private static final Set<String> FIELDS = Set.of("ticketNo", "vehicleReg", "date", "gross", "tare", "net", "weight", "operation",
            "status", "loadingSlipRef", "supplierCode", "itemCode", "material", "waybillNo", "waybillKg", "appointmentNo",
            "driver", "driverPhone", "trailerNo", "operator", "scaleName", "bridge", "manual", "captureMethod");
    private static final DateTimeFormatter SPACED = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm[:ss][.SSS]");

    /** One vocabulary inside the plant: every alias becomes its plant name; two names for one field must agree. */
    static Map<String, Object> normalize(Map<String, Object> raw) {
        if (raw == null || raw.isEmpty() || raw.size() > 50) {
            throw bad("Send one ticket object with its ticket number and weighing.");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        raw.forEach((key, value) -> {
            String name = ALIASES.getOrDefault(key, key);
            if (!FIELDS.contains(name)) {
                throw bad("Unknown field " + key + ". Send only the documented weighing fields.");
            }
            if (result.containsKey(name) && !equivalent(result.get(name), value)) {
                throw bad("Two names for " + name + " with different values. Send that field once.");
            }
            result.put(name, value);
        });
        return result;
    }

    private static boolean equivalent(Object a, Object b) {
        return Objects.equals(a, b) || (a != null && b != null && a.toString().equals(b.toString()));
    }

    /** Text, or a whole number sent as a number (some scale software sends its ticket number that way). */
    static String text(Map<String, Object> p, String key, int max) {
        Object value = p.get(key);
        if (value instanceof Number n) {
            BigDecimal d = new BigDecimal(n.toString());
            if (d.stripTrailingZeros().scale() > 0) {
                throw bad(key + " must be text.");
            }
            value = d.toBigInteger().toString();
        } else if (value != null && !(value instanceof String)) {
            throw bad(key + " must be text.");
        }
        return OperationsAccess.text((String) value, max, key);
    }

    static String required(Map<String, Object> p, String key, int max) {
        String value = text(p, key, max);
        if (value == null) {
            throw bad("Send " + key + ".");
        }
        return value;
    }

    /** A weight in kg. Zero or empty means not taken yet, as scale software sends it. */
    static BigDecimal number(Map<String, Object> p, String key) {
        Object value = p.get(key);
        if (value == null || "".equals(value)) {
            return null;
        }
        if (!(value instanceof Number) && !(value instanceof String)) {
            throw bad(key + " must be a number in kg.");
        }
        try {
            BigDecimal n = new BigDecimal(value.toString().strip());
            if (n.signum() < 0) {
                throw bad(key + " can't be negative.");
            }
            return n.signum() == 0 ? null : n;
        } catch (NumberFormatException e) {
            throw bad(key + " must be a number in kg.");
        }
    }

    /** What the truck is doing. A direction (IN, OUT) is the bridge's business, not the job's, so it isn't accepted here. */
    static String operation(Map<String, Object> p) {
        return switch (required(p, "operation", 40).toUpperCase(Locale.ROOT)) {
            case "DISPATCH", "CEMENT_DISPATCH" -> "DISPATCH";
            case "RECEIPT", "SUPPLIER_RECEIPT", "COMPANY_COLLECTION" -> "RECEIPT";
            default -> throw bad("operation is DISPATCH (cement out) or RECEIPT (material in).");
        };
    }

    /** The PC's weighing time. Without a time zone it is plant time (Ghana, GMT); without a date, the time it arrives. */
    static OffsetDateTime date(Map<String, Object> p) {
        String value = text(p, "date", 50);
        if (value == null) {
            return null;
        }
        try {
            return OffsetDateTime.parse(value);
        } catch (DateTimeParseException ignored) {
            // no offset given: plant time
        }
        try {
            return LocalDateTime.parse(value).atZone(PLANT_TIME).toOffsetDateTime();
        } catch (DateTimeParseException ignored) {
            // try the spaced form
        }
        try {
            return LocalDateTime.parse(value, SPACED).atZone(PLANT_TIME).toOffsetDateTime();
        } catch (DateTimeParseException ignored) {
            // a date alone is too vague for a weighing
        }
        try {
            LocalDate.parse(value);
            throw bad("date needs the time of the weighing, for example 2026-12-11T09:12:00Z.");
        } catch (DateTimeParseException e) {
            throw bad("date is the weighing time, for example 2026-12-11T09:12:00Z or 2026-12-11 09:12:00.");
        }
    }

    /**
     * The weights. A single {@code weight} is the reading this scale took (its bridge says whether loaded or empty); a
     * {@code net} sent with both weights must be their difference.
     */
    static Weights weights(Map<String, Object> p) {
        BigDecimal gross = number(p, "gross");
        BigDecimal tare = number(p, "tare");
        BigDecimal weight = number(p, "weight");
        BigDecimal net = number(p, "net");
        if (weight != null) {
            if (gross == null && tare == null) {
                gross = weight;
            } else if (!(same(weight, gross) || same(weight, tare))) {
                throw bad("weight doesn't match gross or tare. Send the reading once.");
            }
        }
        if (net != null && gross != null && tare != null && gross.subtract(tare).subtract(net).abs().compareTo(new BigDecimal("0.1")) > 0) {
            throw bad("net isn't gross less tare. Send the weights as the scale took them.");
        }
        if (gross == null && tare == null) {
            throw bad("Send the weight the scale took (gross, tare or weight) in kg.");
        }
        return new Weights(gross, tare);
    }

    private static boolean same(BigDecimal a, BigDecimal b) {
        return a != null && b != null && a.compareTo(b) == 0;
    }

    /** A typed or stored weight is a manual entry, logged and reviewed in the plant, never a scale reading. */
    static void scaleOnly(Map<String, Object> p) {
        String manual = String.valueOf(p.getOrDefault("manual", "false"));
        if (!Set.of("false", "no", "0", "null", "").contains(manual.toLowerCase(Locale.ROOT))
                || (p.get("captureMethod") != null && !"SCALE".equalsIgnoreCase(String.valueOf(p.get("captureMethod"))))) {
            throw new BusinessRuleException("MANUAL_SCALE_READING", "A typed or stored weight belongs in Manual entry, not the scale API.");
        }
    }

    static BusinessRuleException bad(String message) {
        return new BusinessRuleException("SCALE_PAYLOAD", message);
    }

    record Weights(BigDecimal gross, BigDecimal tare) {
    }
}
