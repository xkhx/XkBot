package top.zoyn.xkbot.bootstrap;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 极简 JSON 解析器，仅支持读，足以解析 {@code libs.json}。
 *
 * <p>支持：对象、数组、字符串（含 \\、\"、\n、\t、\\u 转义）、整数、小数、true/false/null。
 * 不支持注释。</p>
 *
 * <p>解析后类型：JsonObject -&gt; {@link Map}（保持插入顺序）；JsonArray -&gt; {@link List}；
 * 数字统一为 {@link Double}，字符串为 {@link String}，布尔为 {@link Boolean}，null 为 null。</p>
 */
public final class MiniJson {

    private MiniJson() {
    }

    public static Object parse(final String text) {
        Objects.requireNonNull(text, "text");
        final Cursor c = new Cursor(text);
        c.skipWhitespace();
        final Object value = readValue(c);
        c.skipWhitespace();
        if (!c.eof()) {
            throw new JsonParseException("JSON 解析在第 " + c.pos + " 个字符处遇到多余内容: " + c.peek());
        }
        return value;
    }

    private static Object readValue(final Cursor c) {
        c.skipWhitespace();
        if (c.eof()) {
            throw new JsonParseException("JSON 在第 " + c.pos + " 个字符处意外结束");
        }
        final char ch = c.peek();
        if (ch == '{') return readObject(c);
        if (ch == '[') return readArray(c);
        if (ch == '"') return readString(c);
        if (ch == '-' || (ch >= '0' && ch <= '9')) return readNumber(c);
        if (c.matchLiteral("true")) return Boolean.TRUE;
        if (c.matchLiteral("false")) return Boolean.FALSE;
        if (c.matchLiteral("null")) return null;
        throw new JsonParseException("JSON 在第 " + c.pos + " 个字符处遇到未知 token: " + ch);
    }

    private static Map<String, Object> readObject(final Cursor c) {
        c.expect('{');
        final Map<String, Object> map = new LinkedHashMap<>();
        c.skipWhitespace();
        if (c.peek() == '}') {
            c.next();
            return map;
        }
        while (true) {
            c.skipWhitespace();
            final String key = readString(c);
            c.skipWhitespace();
            c.expect(':');
            final Object value = readValue(c);
            map.put(key, value);
            c.skipWhitespace();
            final char next = c.next();
            if (next == ',') {
                continue;
            }
            if (next == '}') {
                return map;
            }
            throw new JsonParseException("对象在第 " + c.pos + " 个字符处期待 , 或 }，得到 " + next);
        }
    }

    private static List<Object> readArray(final Cursor c) {
        c.expect('[');
        final List<Object> list = new ArrayList<>();
        c.skipWhitespace();
        if (c.peek() == ']') {
            c.next();
            return list;
        }
        while (true) {
            list.add(readValue(c));
            c.skipWhitespace();
            final char next = c.next();
            if (next == ',') {
                continue;
            }
            if (next == ']') {
                return list;
            }
            throw new JsonParseException("数组在第 " + c.pos + " 个字符处期待 , 或 ]，得到 " + next);
        }
    }

    private static String readString(final Cursor c) {
        c.expect('"');
        final StringBuilder sb = new StringBuilder();
        while (!c.eof()) {
            final char ch = c.next();
            if (ch == '"') {
                return sb.toString();
            }
            if (ch == '\\') {
                if (c.eof()) break;
                final char esc = c.next();
                switch (esc) {
                    case '"': sb.append('"'); break;
                    case '\\': sb.append('\\'); break;
                    case '/': sb.append('/'); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    case 'u': {
                        if (c.pos + 4 > c.text.length()) {
                            throw new JsonParseException("不完整的 \\u 转义");
                        }
                        final String hex = c.text.substring(c.pos, c.pos + 4);
                        c.pos += 4;
                        sb.append((char) Integer.parseInt(hex, 16));
                        break;
                    }
                    default:
                        throw new JsonParseException("未知转义字符 \\" + esc);
                }
            } else {
                sb.append(ch);
            }
        }
        throw new JsonParseException("字符串未正常结束");
    }

    private static Object readNumber(final Cursor c) {
        final int start = c.pos;
        if (c.peek() == '-') c.next();
        while (!c.eof() && isNumeric(c.peek())) c.next();
        final String token = c.text.substring(start, c.pos);
        try {
            if (token.contains(".") || token.contains("e") || token.contains("E")) {
                return Double.parseDouble(token);
            }
            final long l = Long.parseLong(token);
            // 优先 Long；调用方按需 cast。
            return l;
        } catch (final NumberFormatException ex) {
            throw new JsonParseException("无效数字: " + token);
        }
    }

    private static boolean isNumeric(final char ch) {
        return (ch >= '0' && ch <= '9') || ch == '.' || ch == 'e' || ch == 'E' || ch == '+' || ch == '-';
    }

    private static final class Cursor {
        final String text;
        int pos;

        Cursor(final String text) {
            this.text = text;
        }

        boolean eof() {
            return pos >= text.length();
        }

        char peek() {
            return text.charAt(pos);
        }

        char next() {
            return text.charAt(pos++);
        }

        void expect(final char expected) {
            if (eof() || text.charAt(pos) != expected) {
                throw new JsonParseException("第 " + pos + " 个字符期待 '" + expected + "'");
            }
            pos++;
        }

        void skipWhitespace() {
            while (!eof()) {
                final char c = text.charAt(pos);
                if (c == ' ' || c == '\n' || c == '\r' || c == '\t') {
                    pos++;
                } else {
                    return;
                }
            }
        }

        boolean matchLiteral(final String literal) {
            if (pos + literal.length() > text.length()) return false;
            if (text.regionMatches(pos, literal, 0, literal.length())) {
                pos += literal.length();
                return true;
            }
            return false;
        }
    }

    /** JSON 解析异常。 */
    public static final class JsonParseException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        JsonParseException(final String message) {
            super(message);
        }
    }
}
