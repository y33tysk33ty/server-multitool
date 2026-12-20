package servermultitool.core.config;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.core.Config;
import com.electronwill.nightconfig.core.InMemoryCommentedFormat;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * Reader and writer for JSON with comments: {@code //} and {@code /* *}{@code /} comments, trailing commas, a BOM and
 * CRLF are accepted. Comments directly above a key become that key's comment. Parse errors carry only a line number.
 * A {@code /* *}{@code /} block directly after the root {@code _configVersion} value (before the next key) is the
 * header the writer emits; the parser drops it instead of attaching it to the next key, so rewrites do not grow
 * comments.
 */
public final class Jsonc {
    private Jsonc() {}

    /** An empty in-memory config that keeps keys in insertion order ({@code inMemory()} uses a plain HashMap). */
    static CommentedConfig ordered() {
        return CommentedConfig.of(LinkedHashMap::new, InMemoryCommentedFormat.defaultInstance());
    }

    // ---------------------------------------------------------------- reading

    public static CommentedConfig parse(String text) throws JsoncException {
        return new Parser(text).parseDocument();
    }

    private static final class Parser {
        private final String s;
        private int pos;
        private int line = 1;
        private int depth;
        private boolean afterVersion;

        Parser(String text) {
            this.s = text.startsWith("﻿") ? text.substring(1) : text;
        }

        JsoncException error() {
            return new JsoncException(line);
        }

        CommentedConfig parseDocument() throws JsoncException {
            skip(null);
            if (peek() != '{') throw error();
            CommentedConfig root = parseObject();
            skip(null);
            if (pos < s.length()) throw error();
            return root;
        }

        int peek() {
            return pos < s.length() ? s.charAt(pos) : -1;
        }

        /** Skips whitespace and comments; comments are added to {@code comments} when it is not null. */
        void skip(List<String> comments) throws JsoncException {
            while (pos < s.length()) {
                char ch = s.charAt(pos);
                if (ch == '\n') {
                    line++;
                    pos++;
                } else if (ch == ' ' || ch == '\t' || ch == '\r') {
                    pos++;
                } else if (ch == '/' && pos + 1 < s.length() && s.charAt(pos + 1) == '/') {
                    int end = pos + 2;
                    while (end < s.length() && s.charAt(end) != '\n') end++;
                    if (comments != null) comments.add(s.substring(pos + 2, end).trim());
                    pos = end;
                } else if (ch == '/' && pos + 1 < s.length() && s.charAt(pos + 1) == '*') {
                    int end = s.indexOf("*/", pos + 2);
                    if (end < 0) throw error();
                    String body = s.substring(pos + 2, end);
                    if (afterVersion) {
                        afterVersion = false; // the header block the writer emits: dropped, regenerated on write
                    } else if (comments != null) {
                        comments.add(blockText(body));
                    }
                    for (int i = 0; i < body.length(); i++) if (body.charAt(i) == '\n') line++;
                    pos = end + 2;
                } else {
                    return;
                }
            }
        }

        private static String blockText(String body) {
            List<String> lines = new ArrayList<>();
            for (String l : body.split("\r?\n", -1)) lines.add(l.trim());
            while (!lines.isEmpty() && lines.get(0).isEmpty()) lines.remove(0);
            while (!lines.isEmpty() && lines.get(lines.size() - 1).isEmpty()) lines.remove(lines.size() - 1);
            return String.join("\n", lines);
        }

        CommentedConfig parseObject() throws JsoncException {
            CommentedConfig obj = ordered();
            pos++; // {
            depth++;
            while (true) {
                List<String> comments = new ArrayList<>();
                skip(comments);
                int c = peek();
                if (c == '}') {
                    pos++;
                    depth--;
                    return obj;
                }
                if (c != '"') throw error();
                afterVersion = false;
                String key = parseString();
                skip(null);
                if (peek() != ':') throw error();
                pos++;
                skip(null);
                Object value = parseValue();
                List<String> path = List.of(key);
                obj.set(path, value);
                afterVersion = depth == 1 && key.equals(VERSION_KEY);
                if (comments.isEmpty()) {
                    obj.removeComment(path);
                } else {
                    obj.setComment(path, String.join("\n", comments));
                }
                skip(null);
                int next = peek();
                if (next == ',') {
                    pos++;
                } else if (next != '}') {
                    throw error();
                }
            }
        }

        List<Object> parseArray() throws JsoncException {
            List<Object> list = new ArrayList<>();
            pos++; // [
            while (true) {
                skip(null);
                int c = peek();
                if (c == ']') {
                    pos++;
                    return list;
                }
                list.add(parseValue());
                skip(null);
                int next = peek();
                if (next == ',') {
                    pos++;
                } else if (next != ']') {
                    throw error();
                }
            }
        }

        Object parseValue() throws JsoncException {
            int c = peek();
            if (c == '{') return parseObject();
            if (c == '[') return parseArray();
            if (c == '"') return parseString();
            if (s.startsWith("true", pos)) {
                pos += 4;
                return Boolean.TRUE;
            }
            if (s.startsWith("false", pos)) {
                pos += 5;
                return Boolean.FALSE;
            }
            if (c == '-' || (c >= '0' && c <= '9')) return parseNumber();
            throw error();
        }

        Object parseNumber() throws JsoncException {
            int start = pos;
            if (peek() == '-') pos++;
            int digits = digits();
            if (digits == 0) throw error();
            boolean integral = true;
            if (peek() == '.') {
                integral = false;
                pos++;
                if (digits() == 0) throw error();
            }
            if (peek() == 'e' || peek() == 'E') {
                integral = false;
                pos++;
                if (peek() == '+' || peek() == '-') pos++;
                if (digits() == 0) throw error();
            }
            String num = s.substring(start, pos);
            try {
                if (integral) {
                    BigInteger big = new BigInteger(num);
                    if (big.bitLength() < 32) return big.intValue();
                    if (big.bitLength() < 64) return big.longValue();
                }
                return Double.parseDouble(num);
            } catch (NumberFormatException e) {
                throw error();
            }
        }

        private int digits() {
            int n = 0;
            while (pos < s.length() && s.charAt(pos) >= '0' && s.charAt(pos) <= '9') {
                pos++;
                n++;
            }
            return n;
        }

        String parseString() throws JsoncException {
            pos++; // opening quote
            StringBuilder sb = new StringBuilder();
            while (true) {
                if (pos >= s.length()) throw error();
                char ch = s.charAt(pos++);
                if (ch == '"') return sb.toString();
                if (ch == '\n') {
                    pos--;
                    throw error();
                }
                if (ch != '\\') {
                    sb.append(ch);
                    continue;
                }
                if (pos >= s.length()) throw error();
                char esc = s.charAt(pos++);
                switch (esc) {
                    case '"' -> sb.append('"');
                    case '\\' -> sb.append('\\');
                    case '/' -> sb.append('/');
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'u' -> {
                        if (pos + 4 > s.length()) throw error();
                        try {
                            sb.append((char) Integer.parseInt(s.substring(pos, pos + 4), 16));
                        } catch (NumberFormatException e) {
                            throw error();
                        }
                        pos += 4;
                    }
                    default -> throw error();
                }
            }
        }
    }

    // ---------------------------------------------------------------- writing

    private static final String VERSION_KEY = "_configVersion";

    public static String write(CommentedConfig c, String header) {
        StringBuilder out = new StringBuilder("{\n");
        List<CommentedConfig.Entry> entries = new ArrayList<>(c.entrySet());
        boolean hasHeader = header != null && !header.isBlank();
        CommentedConfig.Entry version = null;
        for (CommentedConfig.Entry e : entries) {
            if (e.getKey().equals(VERSION_KEY)) version = e;
        }
        if (version != null) entries.remove(version);
        int total = entries.size() + (version != null ? 1 : 0);
        int written = 0;
        if (version != null) {
            writeMember(out, version, 1, ++written < total);
        }
        if (hasHeader) writeHeader(out, header);
        for (CommentedConfig.Entry e : entries) {
            writeMember(out, e, 1, ++written < total);
        }
        return out.append("}\n").toString();
    }

    private static void writeHeader(StringBuilder out, String header) {
        String indent = "  ";
        out.append(indent).append("/*\n");
        for (String l : header.replace("\r", "").replace("*/", "* /").split("\n", -1)) {
            out.append(l.isEmpty() ? "" : indent + l).append('\n');
        }
        out.append(indent).append("*/\n");
    }

    private static void writeMember(StringBuilder out, CommentedConfig.Entry e, int depth, boolean comma) {
        String indent = "  ".repeat(depth);
        String comment = e.getComment();
        if (comment != null && !comment.isEmpty()) {
            for (String l : comment.replace("\r", "").split("\n", -1)) {
                if (l.startsWith(" ")) l = l.substring(1);
                out.append(indent).append(l.isEmpty() ? "//" : "// " + l).append('\n');
            }
        }
        out.append(indent).append(quote(e.getKey())).append(": ");
        writeValue(out, e.getValue(), depth);
        out.append(comma ? ",\n" : "\n");
    }

    private static void writeValue(StringBuilder out, Object v, int depth) {
        if (v instanceof CommentedConfig cc) {
            List<CommentedConfig.Entry> entries = new ArrayList<>(cc.entrySet());
            if (entries.isEmpty()) {
                out.append("{}");
                return;
            }
            out.append("{\n");
            for (int i = 0; i < entries.size(); i++) {
                writeMember(out, entries.get(i), depth + 1, i < entries.size() - 1);
            }
            out.append("  ".repeat(depth)).append('}');
        } else if (v instanceof Config plain) {
            CommentedConfig copy = ordered();
            plain.entrySet().forEach(e -> copy.set(List.of(e.getKey()), e.getValue()));
            writeValue(out, copy, depth);
        } else if (v instanceof List<?> list) {
            writeList(out, list, depth);
        } else if (v instanceof String str) {
            out.append(quote(str));
        } else if (v instanceof Boolean || v instanceof Integer || v instanceof Long) {
            out.append(v);
        } else if (v instanceof Number n) {
            double d = n.doubleValue();
            out.append(Double.isNaN(d) || Double.isInfinite(d) ? "0" : n.toString());
        } else {
            out.append(quote(String.valueOf(v)));
        }
    }

    /** Longest list or object in a list that is written on one line. */
    private static final int ONE_LINE = 100;

    /** A short object in a list on one line, such as {@code { "name": "A", "value": "b" }}; null when it does not fit. */
    private static String oneLine(Object v) {
        if (!(v instanceof CommentedConfig c) || c.isEmpty()) {
            return null;
        }
        StringBuilder out = new StringBuilder("{ ");
        String comma = "";
        for (CommentedConfig.Entry e : c.entrySet()) {
            Object value = e.getValue();
            if (value instanceof Config || value instanceof List || e.getComment() != null) {
                return null;
            }
            out.append(comma).append(quote(e.getKey())).append(": ");
            writeValue(out, value, 0);
            comma = ", ";
        }
        return out.length() > 2 * ONE_LINE ? null : out.append(" }").toString();
    }

    private static void writeList(StringBuilder out, List<?> list, int depth) {
        if (list.isEmpty()) {
            out.append("[]");
            return;
        }
        boolean simple = list.stream().noneMatch(x -> x instanceof Config || x instanceof List);
        if (simple) {
            StringBuilder line = new StringBuilder("[");
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) line.append(", ");
                writeValue(line, list.get(i), depth);
            }
            if (line.length() < ONE_LINE) {
                out.append(line).append(']');
                return;
            }
        }
        String inner = "  ".repeat(depth + 1);
        out.append("[\n");
        for (int i = 0; i < list.size(); i++) {
            out.append(inner);
            String line = oneLine(list.get(i));
            if (line != null) {
                out.append(line);
            } else {
                writeValue(out, list.get(i), depth + 1);
            }
            out.append(i < list.size() - 1 ? ",\n" : "\n");
        }
        out.append("  ".repeat(depth)).append(']');
    }

    private static String quote(String str) {
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < str.length(); i++) {
            char ch = str.charAt(i);
            switch (ch) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (ch < 0x20) sb.append(String.format("\\u%04x", (int) ch));
                    else sb.append(ch);
                }
            }
        }
        return sb.append('"').toString();
    }
}
