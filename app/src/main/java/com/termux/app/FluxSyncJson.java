package com.termux.app;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal ordered JSON reader/writer plus the exact System.Text.Json payload serializer used by
 * FluxShell Desktop. Payload hashes must match .NET byte for byte, including property order and
 * the default JavaScriptEncoder escaping rules, so Android cannot use org.json for the wire payload.
 */
final class FluxSyncJson {
    private FluxSyncJson() {}

    // ---------- Reader ----------

    static Object parse(String text) {
        if (text == null) throw new IllegalArgumentException("JSON is null");
        Reader reader = new Reader(text);
        Object value = reader.value();
        reader.skipWhitespace();
        if (!reader.done()) throw new IllegalArgumentException("Trailing JSON data");
        return value;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> parseObject(String text) {
        Object value = parse(text);
        if (!(value instanceof Map)) throw new IllegalArgumentException("JSON object expected");
        return (Map<String, Object>) value;
    }

    private static final class Reader {
        private final String text;
        private int pos;
        Reader(String text) { this.text = text; }
        boolean done() { return pos >= text.length(); }
        void skipWhitespace() {
            while (pos < text.length()) {
                char c = text.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\r' || c == '\n') pos++; else break;
            }
        }
        Object value() {
            skipWhitespace();
            if (pos >= text.length()) throw new IllegalArgumentException("Unexpected end of JSON");
            char c = text.charAt(pos);
            if (c == '{') return object();
            if (c == '[') return array();
            if (c == '"') return string();
            if (c == 't') { expect("true"); return Boolean.TRUE; }
            if (c == 'f') { expect("false"); return Boolean.FALSE; }
            if (c == 'n') { expect("null"); return null; }
            if (c == '-' || (c >= '0' && c <= '9')) return number();
            throw new IllegalArgumentException("Invalid JSON at " + pos);
        }
        private void expect(String literal) {
            if (!text.startsWith(literal, pos)) throw new IllegalArgumentException("Invalid JSON at " + pos);
            pos += literal.length();
        }
        private Map<String, Object> object() {
            Map<String, Object> map = new LinkedHashMap<>();
            pos++;
            skipWhitespace();
            if (pos < text.length() && text.charAt(pos) == '}') { pos++; return map; }
            while (true) {
                skipWhitespace();
                if (pos >= text.length() || text.charAt(pos) != '"') throw new IllegalArgumentException("Object key expected");
                String key = string();
                skipWhitespace();
                if (pos >= text.length() || text.charAt(pos) != ':') throw new IllegalArgumentException("Colon expected");
                pos++;
                Object value = value();
                map.put(key, value);
                skipWhitespace();
                if (pos >= text.length()) throw new IllegalArgumentException("Unterminated object");
                char c = text.charAt(pos++);
                if (c == '}') return map;
                if (c != ',') throw new IllegalArgumentException("Comma expected");
            }
        }
        private List<Object> array() {
            List<Object> list = new ArrayList<>();
            pos++;
            skipWhitespace();
            if (pos < text.length() && text.charAt(pos) == ']') { pos++; return list; }
            while (true) {
                list.add(value());
                skipWhitespace();
                if (pos >= text.length()) throw new IllegalArgumentException("Unterminated array");
                char c = text.charAt(pos++);
                if (c == ']') return list;
                if (c != ',') throw new IllegalArgumentException("Comma expected");
            }
        }
        private String string() {
            if (text.charAt(pos) != '"') throw new IllegalArgumentException("String expected");
            pos++;
            StringBuilder out = new StringBuilder();
            while (pos < text.length()) {
                char c = text.charAt(pos++);
                if (c == '"') return out.toString();
                if (c == '\\') {
                    if (pos >= text.length()) throw new IllegalArgumentException("Invalid escape");
                    char e = text.charAt(pos++);
                    switch (e) {
                        case '"': out.append('"'); break;
                        case '\\': out.append('\\'); break;
                        case '/': out.append('/'); break;
                        case 'b': out.append('\b'); break;
                        case 'f': out.append('\f'); break;
                        case 'n': out.append('\n'); break;
                        case 'r': out.append('\r'); break;
                        case 't': out.append('\t'); break;
                        case 'u':
                            if (pos + 4 > text.length()) throw new IllegalArgumentException("Invalid unicode escape");
                            int code = 0;
                            for (int i = 0; i < 4; i++) {
                                int d = Character.digit(text.charAt(pos++), 16);
                                if (d < 0) throw new IllegalArgumentException("Invalid unicode escape");
                                code = (code << 4) | d;
                            }
                            out.append((char) code);
                            break;
                        default: throw new IllegalArgumentException("Invalid escape");
                    }
                } else {
                    if (c < 0x20) throw new IllegalArgumentException("Control character in JSON string");
                    out.append(c);
                }
            }
            throw new IllegalArgumentException("Unterminated string");
        }
        private Object number() {
            int start = pos;
            if (text.charAt(pos) == '-') pos++;
            int digits = pos;
            while (pos < text.length() && text.charAt(pos) >= '0' && text.charAt(pos) <= '9') pos++;
            if (pos == digits) throw new IllegalArgumentException("Invalid number");
            boolean real = false;
            if (pos < text.length() && text.charAt(pos) == '.') {
                real = true; pos++;
                int frac = pos;
                while (pos < text.length() && text.charAt(pos) >= '0' && text.charAt(pos) <= '9') pos++;
                if (pos == frac) throw new IllegalArgumentException("Invalid number");
            }
            if (pos < text.length() && (text.charAt(pos) == 'e' || text.charAt(pos) == 'E')) {
                real = true; pos++;
                if (pos < text.length() && (text.charAt(pos) == '+' || text.charAt(pos) == '-')) pos++;
                int exp = pos;
                while (pos < text.length() && text.charAt(pos) >= '0' && text.charAt(pos) <= '9') pos++;
                if (pos == exp) throw new IllegalArgumentException("Invalid number");
            }
            String token = text.substring(start, pos);
            if (!real) {
                try { return Long.parseLong(token); } catch (NumberFormatException ignored) {}
            }
            return Double.parseDouble(token);
        }
    }

    // ---------- Writer ----------

    static String escape(String value) {
        if (value == null) return "";
        StringBuilder out = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"': out.append("\\u0022"); break;
                case '\\': out.append("\\\\"); break;
                case '\b': out.append("\\b"); break;
                case '\t': out.append("\\t"); break;
                case '\n': out.append("\\n"); break;
                case '\f': out.append("\\f"); break;
                case '\r': out.append("\\r"); break;
                case '&': out.append("\\u0026"); break;
                case '\'': out.append("\\u0027"); break;
                case '+': out.append("\\u002B"); break;
                case '<': out.append("\\u003C"); break;
                case '>': out.append("\\u003E"); break;
                case '`': out.append("\\u0060"); break;
                default:
                    if (c < 0x20 || c == 0x7F || c >= 0x80) {
                        out.append("\\u");
                        String hex = Integer.toHexString(c).toUpperCase(java.util.Locale.ROOT);
                        for (int n = hex.length(); n < 4; n++) out.append('0');
                        out.append(hex);
                    } else {
                        out.append(c);
                    }
            }
        }
        return out.toString();
    }

    static String quote(String value) { return "\"" + escape(value) + "\""; }

    static String serializeProfile(FluxSyncProfile p) {
        FluxSyncProfile s = p.sanitized();
        StringBuilder out = new StringBuilder(384);
        out.append("{\"Id\":").append(quote(s.id));
        out.append(",\"Name\":").append(quote(s.name));
        out.append(",\"Host\":").append(quote(s.host));
        out.append(",\"User\":").append(quote(s.user));
        out.append(",\"Port\":").append(s.port);
        out.append(",\"Key\":").append(quote(s.key));
        out.append(",\"Group\":").append(quote(s.group));
        out.append(",\"AuthMode\":").append(quote(s.authMode));
        out.append(",\"JumpProfileId\":").append(s.jumpProfileId == null ? "null" : quote(s.jumpProfileId));
        out.append(",\"KeepAlive\":").append(s.keepAlive);
        out.append(",\"ConnectTimeout\":").append(s.connectTimeout);
        out.append(",\"ReconnectAttempts\":").append(s.reconnectAttempts);
        out.append(",\"PersistentTmux\":").append(s.persistentTmux ? "true" : "false");
        out.append(",\"TmuxSession\":").append(quote(s.tmuxSession));
        out.append(",\"EncryptedPassword\":").append(quote(s.encryptedPassword));
        out.append(",\"EncryptedPassphrase\":").append(quote(s.encryptedPassphrase));
        out.append(",\"Favorite\":").append(s.favorite ? "true" : "false");
        out.append(",\"UpdatedAt\":").append(s.updatedAt);
        out.append('}');
        return out.toString();
    }

    static String serializeSettings(FluxSyncedSettings s) {
        FluxSyncedSettings v = s == null ? new FluxSyncedSettings() : s;
        return "{\"DefaultShell\":" + quote(v.defaultShell) +
            ",\"FontSize\":" + v.fontSize +
            ",\"ConfirmDelete\":" + (v.confirmDelete ? "true" : "false") +
            ",\"UpdatedAt\":" + v.updatedAt + "}";
    }

    static String serializePayload(FluxSyncPayload payload) {
        FluxSyncPayload p = payload == null ? new FluxSyncPayload() : payload;
        StringBuilder out = new StringBuilder(512);
        out.append("{\"DeviceId\":").append(quote(p.deviceId));
        out.append(",\"DeviceName\":").append(quote(p.deviceName));
        out.append(",\"Timestamp\":").append(p.timestamp);
        out.append(",\"Profiles\":[");
        if (p.profiles != null) {
            boolean first = true;
            for (FluxSyncProfile profile : p.profiles) {
                if (profile == null) continue;
                if (!first) out.append(',');
                first = false;
                out.append(serializeProfile(profile));
            }
        }
        out.append("],\"DeletedProfiles\":{");
        if (p.deletedProfiles != null) {
            boolean first = true;
            for (Map.Entry<String, Long> entry : p.deletedProfiles.entrySet()) {
                if (!first) out.append(',');
                first = false;
                out.append(quote(entry.getKey())).append(':').append(entry.getValue() == null ? 0L : entry.getValue());
            }
        }
        out.append("},\"Settings\":").append(serializeSettings(p.settings)).append('}');
        return out.toString();
    }

    // ---------- Typed conversion ----------

    @SuppressWarnings("unchecked")
    static FluxSyncPayload payloadFromMap(Map<String, Object> map) {
        if (map == null) throw new IllegalArgumentException("Payload expected");
        FluxSyncPayload payload = new FluxSyncPayload();
        payload.deviceId = string(map.get("DeviceId"), "");
        payload.deviceName = string(map.get("DeviceName"), "");
        payload.timestamp = longValue(map.get("Timestamp"), 0L);
        Object profilesValue = map.get("Profiles");
        if (profilesValue instanceof List) {
            for (Object item : (List<Object>) profilesValue) {
                if (item instanceof Map) payload.profiles.add(profileFromMap((Map<String, Object>) item));
            }
        }
        Object deletedValue = map.get("DeletedProfiles");
        if (deletedValue instanceof Map) {
            for (Map.Entry<String, Object> entry : ((Map<String, Object>) deletedValue).entrySet()) {
                payload.deletedProfiles.put(entry.getKey(), longValue(entry.getValue(), 0L));
            }
        }
        Object settingsValue = map.get("Settings");
        if (settingsValue instanceof Map) {
            Map<String, Object> s = (Map<String, Object>) settingsValue;
            FluxSyncedSettings settings = new FluxSyncedSettings();
            settings.defaultShell = string(s.get("DefaultShell"), settings.defaultShell);
            settings.fontSize = (int) longValue(s.get("FontSize"), settings.fontSize);
            settings.confirmDelete = bool(s.get("ConfirmDelete"), settings.confirmDelete);
            settings.updatedAt = longValue(s.get("UpdatedAt"), 0L);
            payload.settings = settings;
        }
        return payload;
    }

    static FluxSyncProfile profileFromMap(Map<String, Object> map) {
        FluxSyncProfile p = new FluxSyncProfile();
        p.id = normalizeUuid(string(map.get("Id"), ""));
        p.name = string(map.get("Name"), "");
        p.host = string(map.get("Host"), "");
        p.user = string(map.get("User"), "");
        p.port = (int) longValue(map.get("Port"), 22);
        p.key = string(map.get("Key"), "");
        p.group = string(map.get("Group"), "");
        p.authMode = string(map.get("AuthMode"), "agent");
        Object jump = map.get("JumpProfileId");
        p.jumpProfileId = jump == null ? null : normalizeUuid(String.valueOf(jump));
        p.keepAlive = (int) longValue(map.get("KeepAlive"), 30);
        p.connectTimeout = (int) longValue(map.get("ConnectTimeout"), 10);
        p.reconnectAttempts = (int) longValue(map.get("ReconnectAttempts"), 3);
        p.persistentTmux = bool(map.get("PersistentTmux"), false);
        p.tmuxSession = string(map.get("TmuxSession"), "");
        p.encryptedPassword = string(map.get("EncryptedPassword"), "");
        p.encryptedPassphrase = string(map.get("EncryptedPassphrase"), "");
        p.favorite = bool(map.get("Favorite"), false);
        p.updatedAt = longValue(map.get("UpdatedAt"), 0L);
        return p;
    }

    static String normalizeUuid(String value) {
        if (value == null) throw new IllegalArgumentException("Missing UUID");
        try { return java.util.UUID.fromString(value).toString(); }
        catch (IllegalArgumentException e) { throw new IllegalArgumentException("Invalid UUID"); }
    }

    static String string(Object value, String fallback) {
        return value instanceof String ? (String) value : fallback;
    }

    static long longValue(Object value, long fallback) {
        if (value instanceof Long) return (Long) value;
        if (value instanceof Number) return ((Number) value).longValue();
        return fallback;
    }

    static int intValue(Object value, int fallback) {
        return (int) longValue(value, fallback);
    }

    static boolean bool(Object value, boolean fallback) {
        return value instanceof Boolean ? (Boolean) value : fallback;
    }

    static String envelopeError(String message) {
        return "{\"ok\":false,\"error\":" + quote(message == null ? "Error" : message) + "}";
    }

    static byte[] utf8(String value) { return value.getBytes(StandardCharsets.UTF_8); }

    static String fromUtf8(byte[] value) { return new String(value, StandardCharsets.UTF_8); }

    static String rawBytes(byte[] data) { return new String(data, StandardCharsets.ISO_8859_1); }

    static void appendQuoted(ByteArrayOutputStream out, String value) {
        byte[] bytes = utf8(quote(value));
        out.write(bytes, 0, bytes.length);
    }
}
