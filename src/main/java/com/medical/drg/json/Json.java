package com.medical.drg.json;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 极简 JSON 编解码器：无第三方依赖。
 * 解析为 Map/List/String/Long/Double/Boolean/null；
 * 序列化支持 Map、Iterable、数组以及 Java record（按组件反射输出）。
 */
public final class Json {

    private Json() {
    }

    // ---------------- 解析 ----------------

    public static Object parse(String text) {
        Parser p = new Parser(text);
        Object value = p.parseValue();
        p.skipWs();
        if (p.pos < text.length()) {
            throw new IllegalArgumentException("JSON 解析失败：尾部存在多余字符（位置 " + p.pos + "）");
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseObject(String text) {
        Object v = parse(text);
        if (!(v instanceof Map<?, ?>)) {
            throw new IllegalArgumentException("JSON 根节点必须是对象");
        }
        return (Map<String, Object>) v;
    }

    private static final class Parser {
        private final String s;
        private int pos;

        Parser(String s) {
            this.s = s;
        }

        void skipWs() {
            while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) {
                pos++;
            }
        }

        Object parseValue() {
            skipWs();
            if (pos >= s.length()) {
                throw error("意外结束");
            }
            char c = s.charAt(pos);
            if (c == '{') {
                return parseObject();
            }
            if (c == '[') {
                return parseArray();
            }
            if (c == '"') {
                return parseString();
            }
            if (c == 't' || c == 'f') {
                return parseBool();
            }
            if (c == 'n') {
                return parseNull();
            }
            return parseNumber();
        }

        Map<String, Object> parseObject() {
            expect('{');
            Map<String, Object> map = new LinkedHashMap<>();
            skipWs();
            if (peek() == '}') {
                pos++;
                return map;
            }
            while (true) {
                skipWs();
                String key = parseString();
                skipWs();
                expect(':');
                Object value = parseValue();
                map.put(key, value);
                skipWs();
                char c = next();
                if (c == ',') {
                    continue;
                }
                if (c == '}') {
                    break;
                }
                throw error("对象中期望 ',' 或 '}'，实际为 '" + c + "'");
            }
            return map;
        }

        List<Object> parseArray() {
            expect('[');
            List<Object> list = new ArrayList<>();
            skipWs();
            if (peek() == ']') {
                pos++;
                return list;
            }
            while (true) {
                list.add(parseValue());
                skipWs();
                char c = next();
                if (c == ',') {
                    continue;
                }
                if (c == ']') {
                    break;
                }
                throw error("数组中期望 ',' 或 ']'，实际为 '" + c + "'");
            }
            return list;
        }

        String parseString() {
            expect('"');
            StringBuilder sb = new StringBuilder();
            while (pos < s.length()) {
                char c = s.charAt(pos++);
                if (c == '"') {
                    return sb.toString();
                }
                if (c == '\\') {
                    if (pos >= s.length()) {
                        throw error("转义序列未结束");
                    }
                    char e = s.charAt(pos++);
                    switch (e) {
                        case '"' -> sb.append('"');
                        case '\\' -> sb.append('\\');
                        case '/' -> sb.append('/');
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            if (pos + 4 > s.length()) {
                                throw error("unicode 转义不完整");
                            }
                            String hex = s.substring(pos, pos + 4);
                            pos += 4;
                            sb.append((char) Integer.parseInt(hex, 16));
                        }
                        default -> throw error("非法转义字符 \\" + e);
                    }
                } else {
                    sb.append(c);
                }
            }
            throw error("字符串未闭合");
        }

        Boolean parseBool() {
            if (s.startsWith("true", pos)) {
                pos += 4;
                return Boolean.TRUE;
            }
            if (s.startsWith("false", pos)) {
                pos += 5;
                return Boolean.FALSE;
            }
            throw error("非法布尔字面量");
        }

        Object parseNull() {
            if (s.startsWith("null", pos)) {
                pos += 4;
                return null;
            }
            throw error("非法字面量");
        }

        Number parseNumber() {
            int start = pos;
            if (peek() == '-') {
                pos++;
            }
            while (pos < s.length() && "0123456789.eE+-".indexOf(s.charAt(pos)) >= 0) {
                pos++;
            }
            String token = s.substring(start, pos);
            if (token.isEmpty() || "-".equals(token)) {
                throw error("非法数字");
            }
            if (token.contains(".") || token.contains("e") || token.contains("E")) {
                return Double.parseDouble(token);
            }
            try {
                return Long.parseLong(token);
            } catch (NumberFormatException ex) {
                return Double.parseDouble(token);
            }
        }

        char peek() {
            return pos < s.length() ? s.charAt(pos) : '\0';
        }

        char next() {
            if (pos >= s.length()) {
                throw error("意外结束");
            }
            return s.charAt(pos++);
        }

        void expect(char expected) {
            skipWs();
            if (pos >= s.length() || s.charAt(pos) != expected) {
                throw error("期望 '" + expected + "'，位置附近: "
                        + s.substring(Math.max(0, pos - 10), Math.min(s.length(), pos + 10)));
            }
            pos++;
        }

        IllegalArgumentException error(String message) {
            return new IllegalArgumentException("JSON 解析错误（位置 " + pos + "）：" + message);
        }
    }

    // ---------------- 序列化 ----------------

    public static String stringify(Object value) {
        StringBuilder sb = new StringBuilder();
        render(sb, value, 0, false);
        return sb.toString();
    }

    public static String pretty(Object value) {
        StringBuilder sb = new StringBuilder();
        render(sb, value, 0, true);
        return sb.toString();
    }

    private static void render(StringBuilder sb, Object value, int indent, boolean pretty) {
        if (value == null) {
            sb.append("null");
        } else if (value instanceof String s) {
            quote(sb, s);
        } else if (value instanceof Boolean b) {
            sb.append(b.booleanValue());
        } else if (value instanceof Number n) {
            sb.append(n.toString());
        } else if (value instanceof Map<?, ?> map) {
            renderMap(sb, map, indent, pretty);
        } else if (value instanceof Iterable<?> iterable) {
            renderIterable(sb, iterable, indent, pretty);
        } else if (value.getClass().isArray()) {
            renderIterable(sb, java.util.Arrays.asList((Object[]) value), indent, pretty);
        } else if (value instanceof Record record) {
            renderRecord(sb, record, indent, pretty);
        } else {
            quote(sb, value.toString());
        }
    }

    private static void renderMap(StringBuilder sb, Map<?, ?> map, int indent, boolean pretty) {
        if (map.isEmpty()) {
            sb.append("{}");
            return;
        }
        sb.append('{');
        var it = map.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<?, ?> entry = it.next();
            if (pretty) {
                sb.append('\n');
                indent(sb, indent + 1);
            }
            quote(sb, String.valueOf(entry.getKey()));
            sb.append(':');
            if (pretty) {
                sb.append(' ');
            }
            render(sb, entry.getValue(), indent + 1, pretty);
            if (it.hasNext()) {
                sb.append(',');
            }
        }
        if (pretty) {
            sb.append('\n');
            indent(sb, indent);
        }
        sb.append('}');
    }

    private static void renderIterable(StringBuilder sb, Iterable<?> iterable, int indent, boolean pretty) {
        List<Object> list = new ArrayList<>();
        for (Object item : iterable) {
            list.add(item);
        }
        if (list.isEmpty()) {
            sb.append("[]");
            return;
        }
        sb.append('[');
        for (int i = 0; i < list.size(); i++) {
            if (pretty) {
                sb.append('\n');
                indent(sb, indent + 1);
            }
            render(sb, list.get(i), indent + 1, pretty);
            if (i < list.size() - 1) {
                sb.append(',');
            }
        }
        if (pretty) {
            sb.append('\n');
            indent(sb, indent);
        }
        sb.append(']');
    }

    private record Component(String name, Method accessor) {
    }

    private static final Map<Class<?>, List<Component>> COMPONENT_CACHE = new ConcurrentHashMap<>();

    private static List<Component> components(Class<?> recordClass) {
        return COMPONENT_CACHE.computeIfAbsent(recordClass, c -> {
            List<Component> list = new ArrayList<>();
            for (RecordComponent rc : c.getRecordComponents()) {
                Method accessor = rc.getAccessor();
                accessor.setAccessible(true);
                list.add(new Component(rc.getName(), accessor));
            }
            return list;
        });
    }

    private static void renderRecord(StringBuilder sb, Record record, int indent, boolean pretty) {
        List<Component> components = components(record.getClass());
        if (components.isEmpty()) {
            sb.append("{}");
            return;
        }
        sb.append('{');
        for (int i = 0; i < components.size(); i++) {
            Component component = components.get(i);
            Object value;
            try {
                value = component.accessor().invoke(record);
            } catch (IllegalAccessException | InvocationTargetException e) {
                throw new IllegalStateException("序列化 record 字段失败: " + component.name(), e);
            }
            if (pretty) {
                sb.append('\n');
                indent(sb, indent + 1);
            }
            quote(sb, component.name());
            sb.append(':');
            if (pretty) {
                sb.append(' ');
            }
            render(sb, value, indent + 1, pretty);
            if (i < components.size() - 1) {
                sb.append(',');
            }
        }
        if (pretty) {
            sb.append('\n');
            indent(sb, indent);
        }
        sb.append('}');
    }

    private static void indent(StringBuilder sb, int level) {
        sb.append("  ".repeat(Math.max(0, level)));
    }

    private static void quote(StringBuilder sb, String raw) {
        sb.append('"');
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
    }
}
