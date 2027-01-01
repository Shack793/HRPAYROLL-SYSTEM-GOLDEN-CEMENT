package com.pms.finance.notifications.internal;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Selector;

/**
 * Copies a page's stylesheet onto each element's {@code style}, because Gmail (for non-Google accounts), Outlook and
 * many phone apps drop or ignore a {@code <style>} block. What can't be written inline stays in the block: media
 * queries (phone widths, dark mode: their rules are made {@code !important} so they still win over the inline styles),
 * keyframes and hover effects.
 */
final class CssInliner {

    private static final Pattern COMMENT = Pattern.compile("/\\*.*?\\*/", Pattern.DOTALL);
    private static final Pattern PSEUDO = Pattern.compile(":(?!last-child|first-child)[a-z-]+");
    private static final Pattern ID = Pattern.compile("#[\\w-]+");
    private static final Pattern CLASS_ATTR_PSEUDO = Pattern.compile("\\.[\\w-]+|\\[[^]]+]|:[\\w-]+");
    private static final Pattern TAG = Pattern.compile("(?:^|[\\s>+~])([a-zA-Z][\\w-]*)");

    private CssInliner() {
    }

    record Rule(String selector, String declarations, int specificity, int order) {
    }

    static void inline(Document doc) {
        Element style = doc.selectFirst("style");
        if (style == null) {
            return;
        }
        String css = COMMENT.matcher(style.data()).replaceAll("");
        List<Rule> rules = new ArrayList<>();
        StringBuilder kept = new StringBuilder();
        int order = 0;
        int i = 0;
        while (i < css.length()) {
            int open = css.indexOf('{', i);
            if (open < 0) {
                break;
            }
            String head = css.substring(i, open).trim();
            if (head.startsWith("@")) {
                int close = matching(css, open);
                String inner = css.substring(open + 1, close);
                kept.append(head).append('{').append(head.startsWith("@media") ? important(inner) : inner).append("}\n");
                i = close + 1;
                continue;
            }
            int close = css.indexOf('}', open);
            String body = css.substring(open + 1, close).trim();
            for (String selector : head.split(",")) {
                String s = selector.trim();
                if (s.isEmpty()) {
                    continue;
                }
                if (PSEUDO.matcher(s).find()) {
                    kept.append(s).append('{').append(body).append("}\n");
                } else {
                    rules.add(new Rule(s, body, specificity(s), order++));
                }
            }
            i = close + 1;
        }
        rules.sort(Comparator.comparingInt(Rule::specificity).thenComparingInt(Rule::order));
        Map<Element, Map<String, String>> styles = new IdentityHashMap<>();
        for (Rule r : rules) {
            List<Element> matched;
            try {
                matched = doc.select(r.selector());
            } catch (Selector.SelectorParseException e) {
                continue;
            }
            for (Element el : matched) {
                Map<String, String> m = styles.computeIfAbsent(el, k -> new LinkedHashMap<>());
                declarations(r.declarations()).forEach((k, v) -> {
                    m.remove(k);
                    m.put(k, v);
                });
            }
        }
        styles.forEach((el, m) -> {
            declarations(el.attr("style")).forEach((k, v) -> {
                m.remove(k);
                m.put(k, v);
            });
            StringBuilder b = new StringBuilder();
            m.forEach((k, v) -> b.append(k).append(':').append(v).append(';'));
            el.attr("style", b.toString());
        });
        style.empty().appendChild(new org.jsoup.nodes.DataNode(kept.toString()));
    }

    private static int matching(String css, int open) {
        int depth = 0;
        for (int j = open; j < css.length(); j++) {
            char c = css.charAt(j);
            if (c == '{') {
                depth++;
            } else if (c == '}' && --depth == 0) {
                return j;
            }
        }
        return css.length() - 1;
    }

    /** Inside a media query: each declaration made important, so it still wins over the inline styles. */
    private static String important(String inner) {
        StringBuilder out = new StringBuilder();
        Matcher m = Pattern.compile("([^{}]+)\\{([^{}]*)}").matcher(inner);
        while (m.find()) {
            StringBuilder decls = new StringBuilder();
            declarations(m.group(2)).forEach((k, v) -> decls.append(k).append(':').append(v.endsWith("!important") ? v : v + " !important").append(';'));
            out.append(m.group(1).trim()).append('{').append(decls).append('}');
        }
        return out.toString();
    }

    static Map<String, String> declarations(String text) {
        Map<String, String> out = new LinkedHashMap<>();
        if (text == null || text.isBlank()) {
            return out;
        }
        int depth = 0;
        int start = 0;
        for (int j = 0; j <= text.length(); j++) {
            char c = j < text.length() ? text.charAt(j) : ';';
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            } else if (c == ';' && depth == 0) {
                String d = text.substring(start, j).trim();
                int colon = d.indexOf(':');
                if (colon > 0) {
                    out.remove(d.substring(0, colon).trim());
                    out.put(d.substring(0, colon).trim(), d.substring(colon + 1).trim());
                }
                start = j + 1;
            }
        }
        return out;
    }

    static int specificity(String selector) {
        int ids = count(ID, selector);
        int classes = count(CLASS_ATTR_PSEUDO, selector);
        int tags = count(TAG, selector.replaceAll("[.#][\\w-]+", ""));
        return ids * 10_000 + classes * 100 + tags;
    }

    private static int count(Pattern p, String s) {
        Matcher m = p.matcher(s);
        int n = 0;
        while (m.find()) {
            n++;
        }
        return n;
    }
}
