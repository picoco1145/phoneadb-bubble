package kr.hc.phoneadb.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 작은 JSON 읽기와 쓰기. 객체는 Map, 배열은 List, 수는 Double 로 읽는다. */
public final class Json {
    private static final int MAX_DEPTH = 40;

    private final String s;
    private int i;

    private Json(String s) { this.s = s; }

    public static Object parse(String text) throws BadReply {
        Json j = new Json(text);
        Object v = j.value(0);
        j.space();
        if (j.i != text.length()) throw j.bad();
        return v;
    }

    /** object("a", 1, "b", "글") → {"a":1,"b":"글"} */
    public static String object(Object... pairs) {
        StringBuilder b = new StringBuilder("{");
        for (int k = 0; k < pairs.length; k += 2) {
            if (k > 0) b.append(',');
            b.append(quote((String) pairs[k])).append(':');
            Object v = pairs[k + 1];
            b.append(v instanceof String ? quote((String) v) : String.valueOf(v));
        }
        return b.append('}').toString();
    }

    public static String quote(String text) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : text.toCharArray()) {
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c < 0x20 || c == 0x2028 || c == 0x2029) b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }
        return b.append('"').toString();
    }

    private BadReply bad() { return new BadReply("JSON 형식 오류: " + i + "번째 글자"); }

    private void space() {
        while (i < s.length() && " \t\r\n".indexOf(s.charAt(i)) >= 0) i++;
    }

    private boolean take(char c) {
        space();
        if (i >= s.length() || s.charAt(i) != c) return false;
        i++;
        return true;
    }

    private void need(char c) throws BadReply {
        if (!take(c)) throw bad();
    }

    private Object value(int depth) throws BadReply {
        space();
        if (i >= s.length() || depth > MAX_DEPTH) throw bad();
        char c = s.charAt(i);
        if (c == '"') return string();
        if (take('[')) {
            List<Object> out = new ArrayList<>();
            if (take(']')) return out;
            do out.add(value(depth + 1)); while (take(','));
            need(']');
            return out;
        }
        if (take('{')) {
            Map<String, Object> out = new LinkedHashMap<>();
            if (take('}')) return out;
            do {
                space();
                String key = string();
                need(':');
                out.put(key, value(depth + 1));
            } while (take(','));
            need('}');
            return out;
        }
        if (word("true")) return Boolean.TRUE;
        if (word("false")) return Boolean.FALSE;
        if (word("null")) return null;
        int from = i;
        while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
        try {
            return Double.valueOf(s.substring(from, i));
        } catch (NumberFormatException e) {
            throw bad();
        }
    }

    private boolean word(String w) {
        if (!s.startsWith(w, i)) return false;
        i += w.length();
        return true;
    }

    private String string() throws BadReply {
        if (i >= s.length() || s.charAt(i++) != '"') throw bad();
        StringBuilder b = new StringBuilder();
        while (i < s.length()) {
            char c = s.charAt(i++);
            if (c == '"') return b.toString();
            if (c < 0x20) throw bad();
            if (c != '\\') {
                b.append(c);
                continue;
            }
            if (i >= s.length()) break;
            char e = s.charAt(i++);
            int at = "\"\\/bfnrt".indexOf(e);
            if (at >= 0) {
                b.append("\"\\/\b\f\n\r\t".charAt(at));
            } else if (e == 'u' && i + 4 <= s.length()) {
                int code = 0;
                for (int k = 0; k < 4; k++) {
                    int d = Character.digit(s.charAt(i++), 16);
                    if (d < 0) throw bad();
                    code = code * 16 + d;
                }
                b.append((char) code);
            } else {
                throw bad();
            }
        }
        throw bad();
    }
}
