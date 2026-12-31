package com.windowsgames.firefight;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * TOML v1.0 reader for the mod metadata file: tables, arrays of tables, dotted keys, basic
 * and literal strings (single-line and multi-line), integers (decimal, hex, octal, binary),
 * floats, booleans, offset/local date-times, arrays and inline tables.
 *
 * Values are String, Long, Double, Boolean, Toml.Date, List or LinkedHashMap.
 * The parser is lenient about reopening tables but rejects duplicate keys, a value that
 * collides with a table, trailing text and unterminated strings. Returns null when the text is
 * not valid TOML.
 */
final class Toml {

    /** Opaque date or time value, so type checks treat it as neither a string nor a number. */
    static final class Date {
        final String text;

        Date(String text) {
            this.text = text;
        }

        public String toString() {
            return text;
        }
    }

    private Toml() {
    }

    /** Maximum nesting of arrays / inline tables; deeper input is rejected without recursing. */
    private static final int MAX_DEPTH = 64;

    static Map<String, Object> parse(String text) {
        if (text == null) {
            return null;
        }
        try {
            return new Parser(text).document();
        } catch (RuntimeException e) {
            return null;
        } catch (StackOverflowError e) {
            return null;
        }
    }

    private static final class Parser {
        private final String s;
        private final int n;
        private int i;

        Parser(String text) {
            this.s = text;
            this.n = text.length();
        }

        Map<String, Object> document() {
            Map<String, Object> root = new LinkedHashMap<String, Object>();
            Map<String, Object> cur = root;
            while (true) {
                skipBlank();
                if (i >= n) {
                    break;
                }
                if (s.charAt(i) == '[') {
                    boolean array = i + 1 < n && s.charAt(i + 1) == '[';
                    i += array ? 2 : 1;
                    List<String> path = keyPath();
                    skipInlineSpace();
                    expect(']');
                    if (array) {
                        expect(']');
                    }
                    endOfLine();
                    cur = array ? arrayTable(root, path) : table(root, path);
                } else {
                    List<String> path = keyPath();
                    skipInlineSpace();
                    expect('=');
                    skipInlineSpace();
                    Object v = value(0);
                    endOfLine();
                    put(cur, path, v);
                }
            }
            return root;
        }

        private void skipInlineSpace() {
            while (i < n && (s.charAt(i) == ' ' || s.charAt(i) == '\t')) {
                i++;
            }
        }

        private void skipBlank() {
            while (i < n) {
                char c = s.charAt(i);
                if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                    i++;
                } else if (c == '#') {
                    while (i < n && s.charAt(i) != '\n') {
                        i++;
                    }
                } else {
                    break;
                }
            }
        }

        private void endOfLine() {
            skipInlineSpace();
            if (i < n && s.charAt(i) == '#') {
                while (i < n && s.charAt(i) != '\n') {
                    i++;
                }
            }
            if (i < n && s.charAt(i) == '\r') {
                i++;
                if (i < n && s.charAt(i) == '\n') {
                    i++;
                }
                return;
            }
            if (i < n && s.charAt(i) == '\n') {
                i++;
            } else if (i < n) {
                throw new IllegalArgumentException("trailing text at " + i);
            }
        }

        private void expect(char c) {
            if (i >= n || s.charAt(i) != c) {
                throw new IllegalArgumentException("expected " + c + " at " + i);
            }
            i++;
        }

        private List<String> keyPath() {
            List<String> out = new ArrayList<String>();
            while (true) {
                skipInlineSpace();
                out.add(key());
                skipInlineSpace();
                if (i < n && s.charAt(i) == '.') {
                    i++;
                    continue;
                }
                return out;
            }
        }

        private String key() {
            if (i >= n) {
                throw new IllegalArgumentException("key expected");
            }
            char c = s.charAt(i);
            if (c == '"') {
                if (s.startsWith("\"\"\"", i)) {
                    throw new IllegalArgumentException("multi-line key at " + i);
                }
                return basicString();
            }
            if (c == '\'') {
                if (s.startsWith("'''", i)) {
                    throw new IllegalArgumentException("multi-line key at " + i);
                }
                return literalString();
            }
            int from = i;
            while (i < n) {
                char d = s.charAt(i);
                boolean ok = (d >= 'a' && d <= 'z') || (d >= 'A' && d <= 'Z') || (d >= '0' && d <= '9')
                        || d == '_' || d == '-';
                if (!ok) {
                    break;
                }
                i++;
            }
            if (i == from) {
                throw new IllegalArgumentException("bad key at " + i);
            }
            return s.substring(from, i);
        }

        private Object value(int depth) {
            if (i >= n) {
                throw new IllegalArgumentException("value expected");
            }
            char c = s.charAt(i);
            if (c == '"') {
                if (s.startsWith("\"\"\"", i)) {
                    return multiBasicString();
                }
                return basicString();
            }
            if (c == '\'') {
                if (s.startsWith("'''", i)) {
                    return multiLiteralString();
                }
                return literalString();
            }
            if (c == '[') {
                return array(depth + 1);
            }
            if (c == '{') {
                return inlineTable(depth + 1);
            }
            return scalar();
        }

        private Object scalar() {
            int from = i;
            while (i < n) {
                char d = s.charAt(i);
                if (d == ' ' || d == '\t' || d == '\r' || d == '\n' || d == ',' || d == ']' || d == '}' || d == '#') {
                    break;
                }
                i++;
            }
            String tok = s.substring(from, i);
            if (tok.length() == 0) {
                throw new IllegalArgumentException("bad value at " + i);
            }
            // Offset / local date-time: date followed by 'T'/'t' or by a single space and a time.
            if (isDate(tok)) {
                if (i + 1 < n && s.charAt(i) == ' ' && isTimeStart(i + 1)) {
                    int save = i;
                    i++;
                    String tm = timeToken();
                    if (isTime(tm)) {
                        tok = tok + " " + tm;
                    } else {
                        i = save;
                        throw new IllegalArgumentException("bad date-time at " + i);
                    }
                }
                return new Date(tok);
            }
            if (tok.length() > 11 && isDate(tok.substring(0, 10))
                    && (tok.charAt(10) == 'T' || tok.charAt(10) == 't') && isTime(tok.substring(11))) {
                return new Date(tok);
            }
            if (isTime(tok)) {
                return new Date(tok);
            }
            return literalValue(tok);
        }

        private boolean isTimeStart(int at) {
            return at + 2 < n && isDigit(s.charAt(at)) && isDigit(s.charAt(at + 1)) && s.charAt(at + 2) == ':';
        }

        private String timeToken() {
            int from = i;
            if (!isTimeStart(i)) {
                return "";
            }
            while (i < n) {
                char d = s.charAt(i);
                if (isDigit(d) || d == ':' || d == '.' || d == 'Z' || d == 'z' || d == '+' || d == '-') {
                    i++;
                } else {
                    break;
                }
            }
            return s.substring(from, i);
        }

        private static boolean isDigit(char c) {
            return c >= '0' && c <= '9';
        }

        private static boolean isDate(String t) {
            if (t.length() != 10) {
                return false;
            }
            for (int k = 0; k < 10; k++) {
                char c = t.charAt(k);
                if (k == 4 || k == 7) {
                    if (c != '-') {
                        return false;
                    }
                } else if (!isDigit(c)) {
                    return false;
                }
            }
            int y = Integer.parseInt(t.substring(0, 4));
            int m = Integer.parseInt(t.substring(5, 7));
            int d = Integer.parseInt(t.substring(8, 10));
            if (m < 1 || m > 12 || d < 1) {
                return false;
            }
            int[] days = {31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};
            int max = days[m - 1];
            if (m == 2 && ((y % 4 == 0 && y % 100 != 0) || y % 400 == 0)) {
                max = 29;
            }
            return d <= max;
        }

        /** Time with optional fraction, optional offset (Z or +HH:MM). */
        private static boolean isTime(String t) {
            if (t == null || t.length() < 8) {
                return false;
            }
            if (!(isDigit(t.charAt(0)) && isDigit(t.charAt(1)) && t.charAt(2) == ':'
                    && isDigit(t.charAt(3)) && isDigit(t.charAt(4)) && t.charAt(5) == ':'
                    && isDigit(t.charAt(6)) && isDigit(t.charAt(7)))) {
                return false;
            }
            int hh = Integer.parseInt(t.substring(0, 2));
            int mi = Integer.parseInt(t.substring(3, 5));
            int ss = Integer.parseInt(t.substring(6, 8));
            if (hh > 23 || mi > 59 || ss > 60) {
                return false;
            }
            int k = 8;
            if (k < t.length() && t.charAt(k) == '.') {
                k++;
                int from = k;
                while (k < t.length() && isDigit(t.charAt(k))) {
                    k++;
                }
                if (k == from) {
                    return false;
                }
            }
            if (k == t.length()) {
                return true;
            }
            char c = t.charAt(k);
            if (c == 'Z' || c == 'z') {
                return k + 1 == t.length();
            }
            if (c == '+' || c == '-') {
                if (k + 6 == t.length() && isDigit(t.charAt(k + 1)) && isDigit(t.charAt(k + 2))
                        && t.charAt(k + 3) == ':' && isDigit(t.charAt(k + 4)) && isDigit(t.charAt(k + 5))) {
                    return Integer.parseInt(t.substring(k + 1, k + 3)) <= 23
                            && Integer.parseInt(t.substring(k + 4, k + 6)) <= 59;
                }
                return false;
            }
            return false;
        }

        private Object literalValue(String tok) {
            if ("true".equals(tok)) {
                return Boolean.TRUE;
            }
            if ("false".equals(tok)) {
                return Boolean.FALSE;
            }
            String t = tok.replace("_", "");
            try {
                if (t.equals("inf") || t.equals("+inf")) {
                    return Double.valueOf(Double.POSITIVE_INFINITY);
                }
                if (t.equals("-inf")) {
                    return Double.valueOf(Double.NEGATIVE_INFINITY);
                }
                if (t.equals("nan") || t.equals("+nan") || t.equals("-nan")) {
                    return Double.valueOf(Double.NaN);
                }
                if (t.matches("[+-]?0x[0-9a-fA-F]+")) {
                    boolean neg = t.startsWith("-");
                    int x = t.indexOf('x');
                    long v = Long.parseLong(t.substring(x + 1), 16);
                    return Long.valueOf(neg ? -v : v);
                }
                if (t.matches("[+-]?0o[0-7]+")) {
                    boolean neg = t.startsWith("-");
                    int x = t.indexOf('o');
                    long v = Long.parseLong(t.substring(x + 1), 8);
                    return Long.valueOf(neg ? -v : v);
                }
                if (t.matches("[+-]?0b[01]+")) {
                    boolean neg = t.startsWith("-");
                    int x = t.indexOf('b');
                    long v = Long.parseLong(t.substring(x + 1), 2);
                    return Long.valueOf(neg ? -v : v);
                }
                if (t.matches("[+-]?[0-9]+")) {
                    return Long.valueOf(t);
                }
                if (t.matches("[+-]?[0-9]+(\\.[0-9]+)?([eE][+-]?[0-9]+)")) {
                    return Double.valueOf(t);
                }
                if (t.matches("[+-]?[0-9]+\\.[0-9]+")) {
                    return Double.valueOf(t);
                }
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("bad number " + tok);
            }
            throw new IllegalArgumentException("bad value " + tok);
        }

        private String basicString() {
            expect('"');
            StringBuilder sb = new StringBuilder();
            while (true) {
                if (i >= n) {
                    throw new IllegalArgumentException("unterminated string");
                }
                char c = s.charAt(i++);
                if (c == '"') {
                    return sb.toString();
                }
                if (c == '\n' || c == '\r') {
                    throw new IllegalArgumentException("newline in string");
                }
                if (c != '\\') {
                    sb.append(c);
                    continue;
                }
                escape(sb);
            }
        }

        private void escape(StringBuilder sb) {
            if (i >= n) {
                throw new IllegalArgumentException("dangling escape");
            }
            char e = s.charAt(i++);
            if (e == 'b') {
                sb.append('\b');
            } else if (e == 't') {
                sb.append('\t');
            } else if (e == 'n') {
                sb.append('\n');
            } else if (e == 'f') {
                sb.append('\f');
            } else if (e == 'r') {
                sb.append('\r');
            } else if (e == '"') {
                sb.append('"');
            } else if (e == '\\') {
                sb.append('\\');
            } else if (e == 'u' || e == 'U') {
                int len = e == 'u' ? 4 : 8;
                if (i + len > n) {
                    throw new IllegalArgumentException("short unicode escape");
                }
                int cp;
                try {
                    cp = Integer.parseInt(s.substring(i, i + len), 16);
                } catch (NumberFormatException x) {
                    throw new IllegalArgumentException("bad unicode escape");
                }
                if (cp < 0 || cp > 0x10FFFF || (cp >= 0xD800 && cp <= 0xDFFF)) {
                    throw new IllegalArgumentException("bad code point");
                }
                sb.appendCodePoint(cp);
                i += len;
            } else {
                throw new IllegalArgumentException("bad escape \\" + e);
            }
        }

        private String literalString() {
            expect('\'');
            int from = i;
            while (i < n && s.charAt(i) != '\'' && s.charAt(i) != '\n' && s.charAt(i) != '\r') {
                i++;
            }
            if (i >= n || s.charAt(i) != '\'') {
                throw new IllegalArgumentException("unterminated literal string");
            }
            String out = s.substring(from, i);
            i++;
            return out;
        }

        private void skipFirstNewline() {
            if (i < n && s.charAt(i) == '\r' && i + 1 < n && s.charAt(i + 1) == '\n') {
                i += 2;
            } else if (i < n && s.charAt(i) == '\n') {
                i++;
            } else if (i < n && s.charAt(i) == '\r') {
                i++;
            }
        }

        private String multiBasicString() {
            i += 3;
            skipFirstNewline();
            StringBuilder sb = new StringBuilder();
            while (true) {
                if (i >= n) {
                    throw new IllegalArgumentException("unterminated multi-line string");
                }
                char c = s.charAt(i);
                if (c == '"') {
                    int run = quoteRun('"');
                    if (run >= 3) {
                        for (int k = 0; k < run - 3 && k < 2; k++) {
                            sb.append('"');
                        }
                        if (run > 5) {
                            throw new IllegalArgumentException("too many quotes at " + i);
                        }
                        return sb.toString();
                    }
                    for (int k = 0; k < run; k++) {
                        sb.append('"');
                    }
                    continue;
                }
                if (c == '\\') {
                    i++;
                    // Line-ending backslash: trim the newline and every whitespace / newline after it.
                    int j = i;
                    while (j < n && (s.charAt(j) == ' ' || s.charAt(j) == '\t')) {
                        j++;
                    }
                    if (j < n && (s.charAt(j) == '\n' || s.charAt(j) == '\r')) {
                        i = j;
                        while (i < n && (s.charAt(i) == ' ' || s.charAt(i) == '\t' || s.charAt(i) == '\r' || s.charAt(i) == '\n')) {
                            i++;
                        }
                        continue;
                    }
                    escape(sb);
                    continue;
                }
                if (c == '\r') {
                    i++;
                    if (i < n && s.charAt(i) == '\n') {
                        i++;
                    }
                    sb.append('\n');
                    continue;
                }
                sb.append(c);
                i++;
            }
        }

        private String multiLiteralString() {
            i += 3;
            skipFirstNewline();
            StringBuilder sb = new StringBuilder();
            while (true) {
                if (i >= n) {
                    throw new IllegalArgumentException("unterminated multi-line literal string");
                }
                char c = s.charAt(i);
                if (c == '\'') {
                    int run = quoteRun('\'');
                    if (run >= 3) {
                        for (int k = 0; k < run - 3 && k < 2; k++) {
                            sb.append('\'');
                        }
                        if (run > 5) {
                            throw new IllegalArgumentException("too many quotes at " + i);
                        }
                        return sb.toString();
                    }
                    for (int k = 0; k < run; k++) {
                        sb.append('\'');
                    }
                    continue;
                }
                if (c == '\r') {
                    i++;
                    if (i < n && s.charAt(i) == '\n') {
                        i++;
                    }
                    sb.append('\n');
                    continue;
                }
                sb.append(c);
                i++;
            }
        }

        /** Consumes a run of the given quote character and returns its length. */
        private int quoteRun(char q) {
            int from = i;
            while (i < n && s.charAt(i) == q) {
                i++;
            }
            int run = i - from;
            if (run > 5) {
                i = from + 3;
                return run;
            }
            return run;
        }

        private List<Object> array(int depth) {
            if (depth > MAX_DEPTH) {
                throw new IllegalArgumentException("nesting too deep");
            }
            expect('[');
            List<Object> out = new ArrayList<Object>();
            while (true) {
                skipBlank();
                if (i < n && s.charAt(i) == ']') {
                    i++;
                    return out;
                }
                out.add(value(depth));
                skipBlank();
                if (i < n && s.charAt(i) == ',') {
                    i++;
                    continue;
                }
                if (i < n && s.charAt(i) == ']') {
                    i++;
                    return out;
                }
                throw new IllegalArgumentException("bad array at " + i);
            }
        }

        private Map<String, Object> inlineTable(int depth) {
            if (depth > MAX_DEPTH) {
                throw new IllegalArgumentException("nesting too deep");
            }
            expect('{');
            Map<String, Object> out = new LinkedHashMap<String, Object>();
            skipInlineSpace();
            if (i < n && s.charAt(i) == '}') {
                i++;
                return out;
            }
            while (true) {
                skipInlineSpace();
                List<String> path = keyPath();
                skipInlineSpace();
                expect('=');
                skipInlineSpace();
                put(out, path, value(depth));
                skipInlineSpace();
                if (i < n && s.charAt(i) == ',') {
                    i++;
                    skipInlineSpace();
                    if (i < n && s.charAt(i) == '}') {
                        throw new IllegalArgumentException("trailing comma in inline table at " + i);
                    }
                    continue;
                }
                if (i < n && s.charAt(i) == '}') {
                    i++;
                    return out;
                }
                throw new IllegalArgumentException("bad inline table at " + i);
            }
        }

        @SuppressWarnings("unchecked")
        private static void put(Map<String, Object> base, List<String> path, Object v) {
            Map<String, Object> cur = base;
            for (int k = 0; k < path.size() - 1; k++) {
                Object o = cur.get(path.get(k));
                if (o == null) {
                    Map<String, Object> next = new LinkedHashMap<String, Object>();
                    cur.put(path.get(k), next);
                    cur = next;
                } else if (o instanceof Map) {
                    cur = (Map<String, Object>) o;
                } else {
                    throw new IllegalArgumentException("key path crosses a value");
                }
            }
            String last = path.get(path.size() - 1);
            if (cur.containsKey(last)) {
                throw new IllegalArgumentException("duplicate key " + last);
            }
            cur.put(last, v);
        }

        @SuppressWarnings("unchecked")
        private static Map<String, Object> table(Map<String, Object> root, List<String> path) {
            Map<String, Object> cur = root;
            for (int k = 0; k < path.size(); k++) {
                Object o = cur.get(path.get(k));
                if (o == null) {
                    Map<String, Object> next = new LinkedHashMap<String, Object>();
                    cur.put(path.get(k), next);
                    cur = next;
                } else if (o instanceof Map) {
                    cur = (Map<String, Object>) o;
                } else {
                    throw new IllegalArgumentException("table path crosses a value");
                }
            }
            return cur;
        }

        @SuppressWarnings("unchecked")
        private static Map<String, Object> arrayTable(Map<String, Object> root, List<String> path) {
            Map<String, Object> cur = root;
            for (int k = 0; k < path.size() - 1; k++) {
                Object o = cur.get(path.get(k));
                if (o == null) {
                    Map<String, Object> next = new LinkedHashMap<String, Object>();
                    cur.put(path.get(k), next);
                    cur = next;
                } else if (o instanceof Map) {
                    cur = (Map<String, Object>) o;
                } else {
                    throw new IllegalArgumentException("array table path crosses a value");
                }
            }
            String last = path.get(path.size() - 1);
            Object o = cur.get(last);
            List<Object> list;
            if (o == null) {
                list = new ArrayList<Object>();
                cur.put(last, list);
            } else if (o instanceof List) {
                list = (List<Object>) o;
            } else {
                throw new IllegalArgumentException("array table collides with a value");
            }
            Map<String, Object> entry = new LinkedHashMap<String, Object>();
            list.add(entry);
            return entry;
        }
    }
}
