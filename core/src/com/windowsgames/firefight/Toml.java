package com.windowsgames.firefight;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal TOML v1.0 reader for the mod metadata file: tables, arrays of tables, dotted keys,
 * basic and literal strings, integers, floats, booleans, arrays and inline tables.
 * Not implemented: date/time values, multi-line strings.
 */
final class Toml {

    private Toml() {
    }

    /**
     * Parses text into nested maps (tables), lists (arrays) and scalar values
     * (String, Long, Double, Boolean). Returns null when the text is not valid TOML.
     */
    static Map<String, Object> parse(String text) {
        if (text == null) {
            return null;
        }
        try {
            return new Parser(text).document();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static final class Parser {
        private final String s;
        private final int n;
        private int i;

        Parser(String text) {
            this.s = text.length() > 0 && text.charAt(0) == '\uFEFF' ? text.substring(1) : text;
            this.n = s.length();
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
                    Object v = value();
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
            if (i < n && s.charAt(i) == '\r') {
                i++;
            }
            if (i < n && s.charAt(i) == '#') {
                while (i < n && s.charAt(i) != '\n') {
                    i++;
                }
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
                return basicString();
            }
            if (c == '\'') {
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

        private Object value() {
            if (i >= n) {
                throw new IllegalArgumentException("value expected");
            }
            char c = s.charAt(i);
            if (c == '"') {
                return basicString();
            }
            if (c == '\'') {
                return literalString();
            }
            if (c == '[') {
                return array();
            }
            if (c == '{') {
                return inlineTable();
            }
            int from = i;
            while (i < n) {
                char d = s.charAt(i);
                if (d == ' ' || d == '\t' || d == '\r' || d == '\n' || d == ',' || d == ']' || d == '}'
                        || d == '#') {
                    break;
                }
                i++;
            }
            if (i == from) {
                throw new IllegalArgumentException("bad value at " + i);
            }
            return scalar(s.substring(from, i));
        }

        private Object scalar(String tok) {
            if ("true".equals(tok)) {
                return Boolean.TRUE;
            }
            if ("false".equals(tok)) {
                return Boolean.FALSE;
            }
            String t = tok.replace("_", "");
            try {
                if (t.matches("[+-]?[0-9]+")) {
                    return Long.valueOf(t);
                }
                if (t.matches("[+-]?0x[0-9a-fA-F]+")) {
                    return Long.valueOf(Long.parseLong(t.substring(t.indexOf('x') + 1), 16)
                            * (t.startsWith("-") ? -1 : 1));
                }
                if (t.matches("[+-]?[0-9]+(\\.[0-9]+)?([eE][+-]?[0-9]+)?")) {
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
                if (c == '\n') {
                    throw new IllegalArgumentException("newline in string");
                }
                if (c != '\\') {
                    sb.append(c);
                    continue;
                }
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
                    sb.appendCodePoint(Integer.parseInt(s.substring(i, i + len), 16));
                    i += len;
                } else {
                    throw new IllegalArgumentException("bad escape \\" + e);
                }
            }
        }

        private String literalString() {
            expect('\'');
            int from = i;
            while (i < n && s.charAt(i) != '\'' && s.charAt(i) != '\n') {
                i++;
            }
            if (i >= n || s.charAt(i) != '\'') {
                throw new IllegalArgumentException("unterminated literal string");
            }
            String out = s.substring(from, i);
            i++;
            return out;
        }

        private List<Object> array() {
            expect('[');
            List<Object> out = new ArrayList<Object>();
            while (true) {
                skipBlank();
                if (i < n && s.charAt(i) == ']') {
                    i++;
                    return out;
                }
                out.add(value());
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

        private Map<String, Object> inlineTable() {
            expect('{');
            Map<String, Object> out = new LinkedHashMap<String, Object>();
            while (true) {
                skipInlineSpace();
                if (i < n && s.charAt(i) == '}') {
                    i++;
                    return out;
                }
                List<String> path = keyPath();
                skipInlineSpace();
                expect('=');
                skipInlineSpace();
                put(out, path, value());
                skipInlineSpace();
                if (i < n && s.charAt(i) == ',') {
                    i++;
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
            cur.put(path.get(path.size() - 1), v);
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
