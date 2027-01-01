package com.pms.finance.notifications.internal;

import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.Year;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.springframework.stereotype.Component;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

/**
 * Builds the HTML of every e-mail in the Golden Cement design ({@code templates/email}), with the styles written
 * onto each element so it looks the same in Gmail, Outlook and phone mail apps, and a plain-text copy for the
 * clients that show only text. An ordinary message keeps its exact wording: its paragraphs, lists, "label: value"
 * lines and links become the designed blocks.
 */
@Component
public class EmailRenderer {

    private static final Pattern URL = Pattern.compile("https?://[^\\s)]+");
    private static final Pattern FACT = Pattern.compile("^([A-Z][^:\\n]{1,38}):\\s+(.+)$");
    private static final Pattern WARN = Pattern.compile(
            "not accepted|rejected|cancel|reversed|overdue|held|broke|couldn.t|could not|failed|expired|missed|reset|deadline|needs checking"
                    + "|suspended|locked|declined|short|refused|removed|urgent|escalat|late|blocked|reminder", Pattern.CASE_INSENSITIVE);
    private static final Pattern GOOD = Pattern.compile(
            "confirmed|verified|approved|accepted|topped up|is open|delivered|received|welcome|ready|cleared|on its way|paid", Pattern.CASE_INSENSITIVE);

    private final TemplateEngine templates;
    private final SettingsService settings;
    private final FinanceProperties properties;

    public EmailRenderer(TemplateEngine templates, SettingsService settings, FinanceProperties properties) {
        this.templates = templates;
        this.settings = settings;
        this.properties = properties;
    }

    public record Rendered(String html, String text) {
    }

    /** A designed template with its model; the plain text is the model's {@code text}, or the card's words. */
    public Rendered render(String template, String subject, Map<String, Object> model) {
        Map<String, Object> vars = new HashMap<>(model);
        vars.putIfAbsent("tone", "gold");
        vars.putIfAbsent("audience", "customer");
        vars.putIfAbsent("pill", "Golden Cement");
        vars.putIfAbsent("preheader", subject);
        vars.putIfAbsent("account", null);
        vars.put("subject", subject);
        vars.put("co", company());
        vars.put("site", site());
        vars.put("year", Year.now(zone()).getValue());
        Object cur = vars.get("currency");
        vars.put("fmt", new Formats(zone(), cur == null || "GHS".equals(cur) ? "GH₵ " : cur + " "));
        String html = templates.process("email/" + template, new Context(Locale.UK, vars));
        Document doc = Jsoup.parse(html);
        CssInliner.inline(doc);
        doc.outputSettings().prettyPrint(false).charset("UTF-8");
        Object text = model.get("text");
        return new Rendered(doc.outerHtml(), text instanceof String t && !t.isBlank() ? t : plainText(doc, subject));
    }

    /** An ordinary message in the design, its wording unchanged. */
    public Rendered notice(String subject, String body, String relatedType) {
        String title = subject == null || subject.isBlank() ? settings.text(SettingKey.COMPANY_NAME) : subject;
        Map<String, Object> model = new HashMap<>();
        String kind = kind(relatedType);
        model.put("tone", tone(title));
        model.put("pill", kind);
        model.put("kicker", kind);
        model.put("audience", audience(relatedType));
        model.put("blocks", blocks(body == null ? "" : body));
        model.put("preheader", preheader(body));
        model.put("text", body);
        return render("notice", title, model);
    }

    /* ---------------------------------------------------------------- an ordinary message, in blocks */

    /** One block of a message: a greeting, a paragraph, a list, "label: value" facts, a button or the sign-off. */
    public record Block(String type, String text, List<String> items, List<String[]> facts, String label, String href) {
    }

    static List<Block> blocks(String body) {
        String[] parts = body.replace("\r", "").trim().split("\\n\\s*\\n");
        List<Block> out = new ArrayList<>();
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i].stripTrailing();
            if (p.isBlank()) {
                continue;
            }
            String flat = p.trim();
            boolean last = i == parts.length - 1;
            if (i == 0 && flat.matches("(?s)^(Hello|Dear|Hi) [^\\n]{1,80},$")) {
                out.add(new Block("greeting", flat, null, null, null, null));
            } else if (last && !flat.contains("\n") && flat.length() <= 60 && !URL.matcher(flat).find() && !flat.endsWith(":")) {
                out.add(new Block("sign", flat, null, null, null, null));
            } else if (p.lines().allMatch(l -> l.startsWith("  ") || l.isBlank())) {
                out.add(new Block("list", null, p.lines().map(String::trim).filter(l -> !l.isEmpty()).toList(), null, null, null));
            } else if (isFacts(p)) {
                List<String[]> facts = new ArrayList<>();
                p.lines().map(String::trim).forEach(l -> {
                    Matcher m = FACT.matcher(l);
                    if (m.matches()) {
                        facts.add(new String[] {m.group(1), m.group(2)});
                    }
                });
                out.add(new Block("facts", null, null, facts, null, null));
            } else {
                paragraph(p, out);
            }
        }
        return out;
    }

    private static boolean isFacts(String p) {
        List<String> lines = p.lines().map(String::trim).filter(l -> !l.isEmpty()).toList();
        return lines.size() >= 2 && lines.stream().allMatch(l -> FACT.matcher(l).matches() && !URL.matcher(l).find());
    }

    /** A paragraph; a link at its end becomes a button named by the words before it. Lines in between (lists) stay lines. */
    private static void paragraph(String p, List<Block> out) {
        List<String> lines = new ArrayList<>(p.lines().toList());
        String lastLine = lines.getLast().trim();
        Matcher m = URL.matcher(lastLine);
        String href = null;
        String label = null;
        if (m.find() && m.end() == lastLine.length()) {
            href = m.group();
            String before = lastLine.substring(0, m.start()).trim();
            String lead = before.replaceAll("[:\\s]+$", "");
            int cut = Math.max(lead.lastIndexOf(". "), lead.lastIndexOf("? "));
            String sentence = cut >= 0 ? lead.substring(cut + 2) : lead;
            String name = sentence.replaceAll("(?i)\\s+here$", "").replaceAll("(?i)^and\\s+", "").trim();
            if (!name.isEmpty() && name.length() <= 30 && !name.contains(",")) {
                label = Character.toUpperCase(name.charAt(0)) + name.substring(1);
                if (!label.contains(" ")) {
                    label = "Open " + label.toLowerCase(Locale.ROOT);
                }
                before = cut >= 0 ? lead.substring(0, cut + 1) : "";
            } else {
                label = buttonFor(href);
            }
            if (before.isBlank()) {
                lines.removeLast();
            } else {
                lines.set(lines.size() - 1, before);
            }
        }
        List<String> run = new ArrayList<>();
        for (String l : lines) {
            if (l.startsWith("  ")) {
                flush(run, out);
                addListItem(out, l.trim());
            } else {
                run.add(l.trim());
            }
        }
        flush(run, out);
        if (href != null) {
            out.add(new Block("button", null, null, null, label, href));
        }
    }

    private static void addListItem(List<Block> out, String item) {
        if (!out.isEmpty() && "list".equals(out.getLast().type())) {
            List<String> items = new ArrayList<>(out.getLast().items());
            items.add(item);
            out.set(out.size() - 1, new Block("list", null, items, null, null, null));
        } else {
            out.add(new Block("list", null, List.of(item), null, null, null));
        }
    }

    private static void flush(List<String> run, List<Block> out) {
        if (!run.isEmpty()) {
            out.add(new Block("para", run.stream().map(EmailRenderer::lineHtml).reduce((x, y) -> x + "<br>" + y).orElse(""), null, null, null, null));
            run.clear();
        }
    }

    /** One line, escaped, with any link in it made clickable. */
    private static String lineHtml(String line) {
        StringBuilder out = new StringBuilder();
        Matcher m = URL.matcher(line);
        int at = 0;
        while (m.find()) {
            out.append(org.unbescape.html.HtmlEscape.escapeHtml5(line.substring(at, m.start())));
            String url = org.unbescape.html.HtmlEscape.escapeHtml5(m.group());
            out.append("<a href=\"").append(url).append("\">").append(url).append("</a>");
            at = m.end();
        }
        return out.append(org.unbescape.html.HtmlEscape.escapeHtml5(line.substring(at))).toString();
    }

    private static String buttonFor(String href) {
        if (href.contains("/portal")) {
            return "Open the portal";
        }
        if (href.contains("/verify/")) {
            return "Check the document";
        }
        if (href.contains("/sales")) {
            return "Open in Sales";
        }
        if (href.contains("/finance")) {
            return "Open in Finance";
        }
        if (href.contains("/operations")) {
            return "Open in Operations";
        }
        return "Open";
    }

    static String tone(String subject) {
        if (WARN.matcher(subject).find()) {
            return "warn";
        }
        return GOOD.matcher(subject).find() ? "green" : "gold";
    }

    static String kind(String relatedType) {
        return switch (relatedType == null ? "" : relatedType) {
            case "order", "loading-slip", "claim" -> "Order update";
            case "payment_notice" -> "Payments";
            case "invoice" -> "Invoices";
            case "customer" -> "Your account";
            case "registration", "application" -> "Distributor account";
            case "retailer_order", "retailer_billing" -> "Trade account";
            case "user", "staff" -> "Your sign-in";
            case "conversation", "chat" -> "Messages";
            case "allocation", "remittance_batch", "batch" -> "Remittance";
            case "purchase_order", "requisition", "purchase_request" -> "Procurement";
            case "incident", "permit", "hse", "vehicle", "driver" -> "Health & safety";
            case "ticket", "weighbridge" -> "Weighbridge";
            case "wht_exemption" -> "Tax";
            default -> "Golden Cement";
        };
    }

    static String audience(String relatedType) {
        return switch (relatedType == null ? "" : relatedType) {
            case "order", "customer", "invoice", "payment_notice", "registration", "retailer_order", "retailer_billing", "claim" -> "customer";
            default -> "general";
        };
    }

    private static String preheader(String body) {
        if (body == null) {
            return "";
        }
        String flat = URL.matcher(body).replaceAll("").replaceAll("\\s+", " ").trim();
        flat = flat.replaceFirst("^(Hello|Dear|Hi) [^,]{1,80}, ", "");
        return flat.length() > 110 ? flat.substring(0, 107).trim() + "…" : flat;
    }

    /* ---------------------------------------------------------------- plain text */

    /** The card's words, block by block, with each link written out. */
    static String plainText(Document doc, String subject) {
        Element card = doc.selectFirst("#card");
        StringBuilder b = new StringBuilder();
        if (card != null) {
            text(card, b);
        } else {
            b.append(subject);
        }
        return b.toString().replaceAll("[ \\t]+\\n", "\n").replaceAll("\\n{3,}", "\n\n").trim();
    }

    private static void text(Node node, StringBuilder b) {
        for (Node child : node.childNodes()) {
            if (child instanceof TextNode t) {
                String s = t.text().replaceAll("\\s+", " ");
                if (!s.isBlank() || (b.length() > 0 && b.charAt(b.length() - 1) != ' ' && b.charAt(b.length() - 1) != '\n')) {
                    b.append(s);
                }
            } else if (child instanceof Element e) {
                if (e.hasClass("pre") || "style".equals(e.tagName()) || e.hasClass("icon") || e.hasClass("pdf") || e.hasClass("att")) {
                    continue;
                }
                if ("small".equals(e.tagName()) || ("span".equals(e.tagName()) && e.parent() != null && e.parent().hasClass("at"))) {
                    b.append(" · ");
                }
                if (e.hasClass("btn") && b.length() > 0 && b.charAt(b.length() - 1) != '\n') {
                    b.append('\n');
                }
                boolean block = switch (e.tagName()) {
                    case "p", "div", "h1", "h2", "h3", "tr", "table", "li", "ul", "ol" -> true;
                    default -> false;
                };
                if ("br".equals(e.tagName())) {
                    b.append('\n');
                    continue;
                }
                if (block && b.length() > 0 && b.charAt(b.length() - 1) != '\n') {
                    b.append('\n');
                }
                if ("td".equals(e.tagName()) && b.length() > 0 && b.charAt(b.length() - 1) != '\n') {
                    b.append("  ");
                }
                text(e, b);
                if ("a".equals(e.tagName()) && e.hasAttr("href") && !e.attr("href").startsWith("mailto:") && !e.attr("href").startsWith("tel:")) {
                    b.append(": ").append(e.attr("href"));
                }
                // A note's bold heading reads as its own line: "Already paid?" then the sentence.
                if ("b".equals(e.tagName()) && e.parent() != null && e.parent().hasClass("note") && e.parent().child(0) == e) {
                    b.append('\n');
                }
                if (block && b.length() > 0 && b.charAt(b.length() - 1) != '\n') {
                    b.append('\n');
                }
                if (("p".equals(e.tagName()) || "h1".equals(e.tagName()) || "table".equals(e.tagName())) ) {
                    b.append('\n');
                }
            }
        }
    }

    /* ---------------------------------------------------------------- shared */

    private Map<String, Object> company() {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("name", settings.text(SettingKey.COMPANY_NAME));
        c.put("address", settings.text(SettingKey.COMPANY_ADDRESS));
        c.put("phone", blankToNull(settings.text(SettingKey.COMPANY_PHONE)));
        c.put("email", blankToNull(settings.text(SettingKey.COMPANY_EMAIL)));
        c.put("tin", blankToNull(settings.text(SettingKey.COMPANY_TIN)));
        c.put("vat", blankToNull(settings.text(SettingKey.COMPANY_VAT_NUMBER)));
        c.put("bank", blankToNull(settings.text(SettingKey.COMPANY_BANK_DETAILS)));
        c.put("momo", blankToNull(settings.text(SettingKey.COMPANY_MOMO_DETAILS)));
        return c;
    }

    private String site() {
        String s = properties.publicBaseUrl();
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }

    private ZoneId zone() {
        return ZoneId.of(properties.timeZone());
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /** Formatting for templates: {@code ${fmt.money(total)}}, {@code ${fmt.day(date)}}. */
    public static final class Formats {

        private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.UK);
        private static final DateTimeFormatter SHORT = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK);
        private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.UK);
        private final ZoneId zone;

        private final String symbol;

        Formats(ZoneId zone) {
            this(zone, "GH₵ ");
        }

        Formats(ZoneId zone, String symbol) {
            this.symbol = symbol;
            this.zone = zone;
        }

        public String money(Object v) {
            BigDecimal d = v instanceof BigDecimal b ? b : v instanceof Number n ? new BigDecimal(n.toString()) : v == null ? BigDecimal.ZERO : new BigDecimal(v.toString());
            return (d.signum() < 0 ? "−" : "") + symbol + Amounts.moneyText(d.abs());
        }

        public String amount(Object v) {
            BigDecimal d = v instanceof BigDecimal b ? b : v == null ? BigDecimal.ZERO : new BigDecimal(v.toString());
            return Amounts.moneyText(d);
        }

        public String qty(Object quantity, String uom) {
            BigDecimal q = quantity instanceof BigDecimal b ? b : quantity == null ? BigDecimal.ZERO : new BigDecimal(quantity.toString());
            String n = q.stripTrailingZeros().scale() <= 0 ? String.format(Locale.UK, "%,d", q.longValue()) : Amounts.quantityText(q);
            return switch (uom == null ? "" : uom) {
                case "BAG" -> n + (q.compareTo(BigDecimal.ONE) == 0 ? " bag" : " bags");
                case "TONNE", "T", "MT" -> n + " t";
                default -> n + (uom == null ? "" : " " + uom.toLowerCase(Locale.ROOT));
            };
        }

        /** Database values as java.time: DATE columns arrive as java.sql.Date, TIMESTAMPTZ as java.sql.Timestamp. */
        private static Object normal(Object v) {
            if (v instanceof java.sql.Date d) {
                return d.toLocalDate();
            }
            if (v instanceof java.sql.Timestamp t) {
                return t.toInstant().atOffset(java.time.ZoneOffset.UTC);
            }
            if (v instanceof java.time.Instant i) {
                return i.atOffset(java.time.ZoneOffset.UTC);
            }
            if (v instanceof java.time.ZonedDateTime z) {
                return z.toOffsetDateTime();
            }
            return v;
        }

        public String day(Object v) {
            v = normal(v);
            return v instanceof LocalDate d ? DAY.format(d) : v instanceof OffsetDateTime t ? DAY.format(t.atZoneSameInstant(zone)) : v == null ? "" : v.toString();
        }

        public String date(Object v) {
            v = normal(v);
            return v instanceof LocalDate d ? SHORT.format(d) : v instanceof OffsetDateTime t ? SHORT.format(t.atZoneSameInstant(zone)) : v == null ? "" : v.toString();
        }

        public String time(Object v) {
            v = normal(v);
            return v instanceof OffsetDateTime t ? TIME.format(t.atZoneSameInstant(zone)) : v == null ? "" : v.toString();
        }

        public String lines(String s) {
            return s == null ? "" : s.replace(", ", ",\n");
        }
    }
}
