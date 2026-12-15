package com.gen5w.autoconsent.svc;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * Shared configuration backed by HMG-API's mod settings JSON (/data/hmgapi/settings/auto-pass.json).
 * Pure Java JSON parser/serializer so identical code runs on Android 4.4.2 and host JVM tests.
 */
public final class ConsentConfig {
    public static final String MODE_HIDE_FIRST = "hide_first";
    public static final String MODE_BOTH = "both";
    public static final String MODE_AGREE_ONLY = "agree_only";

    public static final boolean DEFAULT_ENABLED = true;
    public static final long DEFAULT_DELAY_MS = 1500L;
    public static final String DEFAULT_HIDE_MODE = MODE_HIDE_FIRST;
    public static final boolean DEFAULT_WAIT_CAMERA = true;

    public static final long MIN_DELAY_MS = 0L;
    public static final long MAX_DELAY_MS = 10000L;

    public final boolean enabled;
    public final long delayMs;
    public final String hideMode;
    public final boolean waitCamera;

    public ConsentConfig(boolean enabled, long delayMs, String hideMode, boolean waitCamera) {
        this.enabled = enabled;
        this.delayMs = clampDelayMs(delayMs);
        this.hideMode = normalizeHideMode(hideMode);
        this.waitCamera = waitCamera;
    }

    public static ConsentConfig defaults() {
        return new ConsentConfig(DEFAULT_ENABLED, DEFAULT_DELAY_MS, DEFAULT_HIDE_MODE, DEFAULT_WAIT_CAMERA);
    }

    public static long clampDelayMs(long ms) {
        if (ms < MIN_DELAY_MS) return MIN_DELAY_MS;
        if (ms > MAX_DELAY_MS) return MAX_DELAY_MS;
        return ms;
    }

    /**
     * Normalizes v1.1.0 API mode names and migrates v1.0.0 values seamlessly:
     *  - "hide_first" / "fallback" / "always" -> "hide_first"
     *  - "both" -> "both"
     *  - "agree_only" / "off" -> "agree_only"
     */
    public static String normalizeHideMode(String mode) {
        if (mode == null) return DEFAULT_HIDE_MODE;
        String m = mode.trim().toLowerCase();
        if (MODE_HIDE_FIRST.equals(m) || "fallback".equals(m) || "always".equals(m)) return MODE_HIDE_FIRST;
        if (MODE_BOTH.equals(m)) return MODE_BOTH;
        if (MODE_AGREE_ONLY.equals(m) || "off".equals(m)) return MODE_AGREE_ONLY;
        return DEFAULT_HIDE_MODE;
    }

    public static ConsentConfig fromJsonString(String raw) {
        if (raw == null || raw.trim().isEmpty()) return defaults();
        Map<String, String> map = parseFlatJson(raw);
        if (map.isEmpty()) return defaults();
        boolean en = map.containsKey("enabled") ? parseBool(map.get("enabled"), DEFAULT_ENABLED) : DEFAULT_ENABLED;
        long delay = map.containsKey("delay_ms") ? parseDelay(map.get("delay_ms"), DEFAULT_DELAY_MS) : DEFAULT_DELAY_MS;
        String hide = map.containsKey("hide_mode") ? normalizeHideMode(map.get("hide_mode")) : DEFAULT_HIDE_MODE;
        boolean cam = map.containsKey("wait_camera") ? parseBool(map.get("wait_camera"), DEFAULT_WAIT_CAMERA) : DEFAULT_WAIT_CAMERA;
        return new ConsentConfig(en, delay, hide, cam);
    }

    /** Formats as a compact JSON object compatible with HMG-API SettingsForm. */
    public String toJsonString() {
        return "{\"enabled\":" + enabled
                + ",\"delay_ms\":\"" + delayMs + "\""
                + ",\"hide_mode\":\"" + hideMode + "\""
                + ",\"wait_camera\":" + waitCamera + "}";
    }

    public ConsentConfig withUpdate(String key, String value) {
        if ("enabled".equals(key)) {
            return new ConsentConfig(parseBool(value, enabled), delayMs, hideMode, waitCamera);
        }
        if ("delay_ms".equals(key)) {
            return new ConsentConfig(enabled, parseDelay(value, delayMs), hideMode, waitCamera);
        }
        if ("hide_mode".equals(key)) {
            return new ConsentConfig(enabled, delayMs, normalizeHideMode(value), waitCamera);
        }
        if ("wait_camera".equals(key)) {
            return new ConsentConfig(enabled, delayMs, hideMode, parseBool(value, waitCamera));
        }
        return this;
    }

    private static long parseDelay(String v, long fallback) {
        if (v == null || v.trim().isEmpty()) return fallback;
        try {
            return clampDelayMs(Long.parseLong(v.trim()));
        } catch (Throwable t) {
            return fallback;
        }
    }

    private static boolean parseBool(String v, boolean fallback) {
        if (v == null) return fallback;
        String s = v.trim().toLowerCase();
        if ("true".equals(s) || "1".equals(s) || "on".equals(s)) return true;
        if ("false".equals(s) || "0".equals(s) || "off".equals(s)) return false;
        return fallback;
    }

    /** Minimal flat JSON object parser (supports strings, booleans, numbers, null). */
    static Map<String, String> parseFlatJson(String s) {
        Map<String, String> out = new HashMap<String, String>();
        int n = s.length();
        int i = skipWs(s, 0);
        if (i >= n || s.charAt(i) != '{') return out;
        i++;
        while (i < n) {
            i = skipWs(s, i);
            if (i >= n || s.charAt(i) == '}') break;
            if (s.charAt(i) == ',') {
                i++;
                continue;
            }
            if (s.charAt(i) != '"') break;
            int[] pos = new int[]{i};
            String key = readJsonString(s, pos);
            i = skipWs(s, pos[0]);
            if (i >= n || s.charAt(i) != ':') break;
            i = skipWs(s, i + 1);
            if (i >= n) break;
            String val;
            if (s.charAt(i) == '"') {
                pos[0] = i;
                val = readJsonString(s, pos);
                i = pos[0];
            } else {
                int start = i;
                while (i < n && s.charAt(i) != ',' && s.charAt(i) != '}' && !Character.isWhitespace(s.charAt(i))) {
                    i++;
                }
                val = s.substring(start, i);
            }
            if (key != null) {
                out.put(key, val);
            }
        }
        return out;
    }

    private static int skipWs(String s, int i) {
        int n = s.length();
        while (i < n && Character.isWhitespace(s.charAt(i))) i++;
        return i;
    }

    private static String readJsonString(String s, int[] pos) {
        int i = pos[0];
        int n = s.length();
        if (i >= n || s.charAt(i) != '"') return null;
        i++;
        StringBuilder sb = new StringBuilder();
        while (i < n) {
            char c = s.charAt(i++);
            if (c == '\\' && i < n) {
                char esc = s.charAt(i++);
                if (esc == '"' || esc == '\\' || esc == '/') sb.append(esc);
                else if (esc == 'n') sb.append('\n');
                else if (esc == 'r') sb.append('\r');
                else if (esc == 't') sb.append('\t');
                else sb.append(esc);
            } else if (c == '"') {
                pos[0] = i;
                return sb.toString();
            } else {
                sb.append(c);
            }
        }
        pos[0] = i;
        return sb.toString();
    }

    public static ConsentConfig load(File modDir, File settingsFile) {
        ConsentConfig base = defaults();
        if (settingsFile != null && settingsFile.isFile() && settingsFile.length() <= 65536L) {
            try {
                base = fromJsonString(readAll(settingsFile));
            } catch (Throwable ignored) {
            }
        }
        if (modDir != null && new File(modDir, ".disabled").isFile()) {
            return new ConsentConfig(false, base.delayMs, base.hideMode, base.waitCamera);
        }
        return base;
    }

    public static boolean save(File settingsFile, ConsentConfig cfg) {
        if (settingsFile == null || cfg == null) return false;
        File parent = settingsFile.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        File tmp = new File(settingsFile.getPath() + ".tmp");
        try {
            byte[] bytes = (cfg.toJsonString() + "\n").getBytes("UTF-8");
            FileOutputStream out = new FileOutputStream(tmp, false);
            try {
                out.write(bytes);
                out.getFD().sync();
            } finally {
                out.close();
            }
            if (!tmp.renameTo(settingsFile)) {
                FileOutputStream direct = new FileOutputStream(settingsFile, false);
                try {
                    direct.write(bytes);
                } finally {
                    direct.close();
                }
                tmp.delete();
            }
            return true;
        } catch (Throwable t) {
            try {
                tmp.delete();
            } catch (Throwable ignored) {
            }
            return false;
        }
    }

    @Override
    public String toString() {
        return "enabled=" + enabled + " delay=" + delayMs + "ms mode=" + hideMode + " waitCam=" + waitCamera;
    }

    private static String readAll(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[2048];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), "UTF-8");
        } finally {
            in.close();
        }
    }
}
