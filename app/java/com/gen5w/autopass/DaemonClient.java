package com.gen5w.autopass;

import android.net.LocalSocket;
import android.net.LocalSocketAddress;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;

/**
 * Lightweight abstract UNIX socket client for the root Auto Pass daemon (@auto-pass-ctl).
 */
public final class DaemonClient {
    public static final String SOCKET_NAME = "auto-pass-ctl";

    private DaemonClient() {
    }

    /** Sends a single-line command and returns the single-line response, or null on error. */
    public static String request(String command, int timeoutMs) {
        LocalSocket sock = new LocalSocket();
        try {
            sock.connect(new LocalSocketAddress(SOCKET_NAME, LocalSocketAddress.Namespace.ABSTRACT));
            sock.setSoTimeout(timeoutMs);
            OutputStream out = sock.getOutputStream();
            out.write((command + "\n").getBytes("UTF-8"));
            out.flush();
            BufferedReader in = new BufferedReader(new InputStreamReader(sock.getInputStream(), "UTF-8"));
            return in.readLine();
        } catch (Throwable t) {
            return null;
        } finally {
            try {
                sock.close();
            } catch (Throwable ignored) {
            }
        }
    }

    /** Unescapes the single-line escaped log payload returned by the daemon's LOG command. */
    public static String unescapeLog(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\\' && i + 1 < raw.length()) {
                char next = raw.charAt(i + 1);
                if (next == 'n') {
                    sb.append('\n');
                    i++;
                    continue;
                }
                if (next == '\\') {
                    sb.append('\\');
                    i++;
                    continue;
                }
            }
            sb.append(c);
        }
        return sb.toString();
    }
}
