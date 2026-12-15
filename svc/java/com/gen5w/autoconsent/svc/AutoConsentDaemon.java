package com.gen5w.autoconsent.svc;

import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.SystemClock;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Root Dalvik daemon started early at boot by hmgapid for Auto Pass (v1.1.0).
 *  - Primary API: com.hkmc.factory (IMicomFactoryService.hideConsentScreen()) -> broadcasts
 *    com.mobis.intent.action.HIDE_CONSENT_SCREEN which cleanly runs ConsentScreen.confirm(),
 *    selects the active profile, sets isUserClickedAgree=true, and dismisses the screen.
 *  - State verification: com.hkmc.micom.mode (IModeManager.isUserClickedAgree()).
 *  - Fallback API: IModeManager.agreeUserLicense() when hideConsentScreen is unavailable or requested.
 *  - Holds off whenever rear camera / AVM / reverse gear is active.
 *  - Exposes request/response IPC on @auto-pass-ctl with KitKat FD-leak-free close.
 *  - Writes rotating logs to /data/local/tmp/auto-pass.log.
 */
public final class AutoConsentDaemon {
    public static final String SOCKET_NAME = "auto-pass-ctl";
    public static final String VERSION = "1.2.1";
    private static final String LOG_PATH = "/data/local/tmp/auto-pass.log";
    private static final String LOG_OLD_PATH = "/data/local/tmp/auto-pass.log.1";
    private static final String SETTINGS_PATH = "/data/auto-pass/settings.json";
    private static final String LEGACY_SETTINGS_PATH = "/data/hmgapi/settings/auto-pass.json";
    private static final long LOG_MAX_BYTES = 256 * 1024L;
    private static final long ACTIVE_POLL_MS = 150L;
    private static final long IDLE_POLL_MS = 2000L;

    private final File modDir;
    private final File settingsFile = new File(SETTINGS_PATH);
    private final VehicleConsentBridge bridge = new VehicleConsentBridge();
    private final ConsentStateMachine fsm = new ConsentStateMachine();
    private final Object wakeLock = new Object();

    private volatile ConsentConfig currentConfig = ConsentConfig.defaults();
    private volatile Boolean lastAgree = null;
    private volatile boolean lastCamera = false;
    private volatile boolean lastPowerOff = false;
    private volatile boolean lastScreenOn = true;
    private volatile String lastActionResult = "-";
    private volatile String lastPassTime = "-";

    public static void main(String[] args) {
        String dir = System.getenv("HMGAPI_MOD_DIR");
        new AutoConsentDaemon(dir == null || dir.trim().isEmpty() ? null : new File(dir)).run();
    }

    private AutoConsentDaemon(File modDir) {
        this.modDir = modDir;
    }

    private void run() {
        log("started v" + VERSION + " standalone by Digilog-ELM (fd=" + openFdCount() + ")");
        migrateLegacySettingsIfNeeded();
        currentConfig = ConsentConfig.load(modDir, settingsFile);
        log("config " + currentConfig);
        startIpcServer();

        waitForBootAndServices();
        for (String line : bridge.discover()) {
            log(line);
        }
        logProps("boot_ready");

        int idleTicks = 0;
        int rediscoverCooldown = 0;
        while (true) {
            try {
                currentConfig = ConsentConfig.load(modDir, settingsFile);
                if (!bridge.isCoreReady()) {
                    if (rediscoverCooldown <= 0) {
                        for (String line : bridge.discover()) {
                            log(line);
                        }
                        rediscoverCooldown = 10;
                    } else {
                        rediscoverCooldown--;
                    }
                }

                long now = SystemClock.elapsedRealtime();
                boolean bootOk = bridge.isBootCompleted();
                boolean micomOk = bridge.isMicomReady();
                boolean enabledScr = bridge.isEnabledScreen();
                boolean pwrOff = bridge.isPowerOff();
                boolean scrOn = bridge.isScreenOn();
                boolean camOn = bridge.isCameraOrReverseActive();
                Boolean agreed = bridge.isUserClickedAgree();

                lastPowerOff = pwrOff;
                lastScreenOn = scrOn;
                lastCamera = camOn;
                lastAgree = agreed;

                ConsentStateMachine.Snapshot snap = new ConsentStateMachine.Snapshot(
                        now, currentConfig, bootOk, micomOk, enabledScr,
                        pwrOff, scrOn, camOn, agreed, bridge.hasHideCall());

                ConsentStateMachine.Decision d;
                synchronized (fsm) {
                    d = fsm.tick(snap);
                }

                if (d.note != null && !d.note.isEmpty()) {
                    log("state=" + fsm.state() + " " + d.note
                            + " agree=" + agreed
                            + " enScr=" + enabledScr
                            + " cam=" + camOn + "(" + bridge.lastCameraDetail + ")");
                }

                if (d.action == ConsentStateMachine.Action.CALL_HIDE) {
                    callHideLogged();
                } else if (d.action == ConsentStateMachine.Action.CALL_AGREE) {
                    callAgreeLogged();
                } else if (d.action == ConsentStateMachine.Action.CALL_BOTH) {
                    callHideLogged();
                    callAgreeLogged();
                }

                if (fsm.state() == ConsentStateMachine.State.DONE
                        && d.note != null && d.note.startsWith("passed_")) {
                    lastPassTime = nowClock();
                    logProps("passed");
                }

                long sleepMs = fsm.isActiveCycle() ? ACTIVE_POLL_MS : IDLE_POLL_MS;
                if (!fsm.isActiveCycle()) {
                    idleTicks++;
                    if (idleTicks % 180 == 0) {
                        log("heartbeat state=" + fsm.state() + " agree=" + agreed + " fd=" + openFdCount());
                    }
                } else {
                    idleTicks = 0;
                }
                sleepInterruptible(sleepMs);
            } catch (Throwable t) {
                log("loop error: " + t);
                sleepInterruptible(1000L);
            }
        }
    }

    private void migrateLegacySettingsIfNeeded() {
        if (settingsFile.isFile()) return;
        File legacy = new File(LEGACY_SETTINGS_PATH);
        if (legacy.isFile()) {
            ConsentConfig c = ConsentConfig.load(null, legacy);
            ConsentConfig.save(settingsFile, c);
            log("migrated settings from " + LEGACY_SETTINGS_PATH + " -> " + SETTINGS_PATH);
        }
    }

    private void callHideLogged() {
        String err = bridge.hideConsentScreen();
        if (err == null) {
            lastActionResult = "hideConsentScreen: OK";
            log("API hideConsentScreen() -> OK");
        } else {
            lastActionResult = "hideConsentScreen: " + err;
            log("API hideConsentScreen() -> FAIL: " + err);
        }
    }

    private void callAgreeLogged() {
        String err = bridge.agreeUserLicense();
        if (err == null) {
            lastActionResult = "agreeUserLicense: OK";
            log("API agreeUserLicense() -> OK");
        } else {
            lastActionResult = "agreeUserLicense: " + err;
            log("API agreeUserLicense() -> FAIL: " + err);
        }
    }

    private void sleepInterruptible(long ms) {
        synchronized (wakeLock) {
            try {
                wakeLock.wait(ms);
            } catch (InterruptedException ignored) {
            }
        }
    }

    private void wakeLoop() {
        synchronized (wakeLock) {
            wakeLock.notifyAll();
        }
    }

    /** Fast boot wait (200ms ticks) so start=boot catches ConsentScreen the moment boot completes. */
    private void waitForBootAndServices() {
        for (int i = 0; i < 600; i++) {
            if (bridge.isBootCompleted()) {
                return;
            }
            SystemClock.sleep(200L);
        }
    }

    private void logProps(String tag) {
        log("props[" + tag + "] boot_completed=" + VehicleConsentBridge.getProp("sys.boot_completed")
                + " micom_ready=" + VehicleConsentBridge.getProp("sys.micom_ready")
                + " enabled_screen=" + VehicleConsentBridge.getProp("sys.boot.enabled_screen")
                + " confirm_screen=" + VehicleConsentBridge.getProp("sys.boot.confirm_screen")
                + " show_screen=" + VehicleConsentBridge.getProp("sys.boot.show_screen"));
    }

    // ---- IPC Server (single-shot request/response, leak-free on KitKat) ----

    private void startIpcServer() {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                while (true) {
                    LocalServerSocket server = null;
                    try {
                        server = new LocalServerSocket(SOCKET_NAME);
                        log("ipc listening @" + SOCKET_NAME);
                        while (true) {
                            LocalSocket sock = server.accept();
                            handleClient(sock);
                        }
                    } catch (Throwable e) {
                        log("ipc error: " + e);
                        try {
                            if (server != null) server.close();
                        } catch (Throwable ignored) {
                        }
                        SystemClock.sleep(1000L);
                    }
                }
            }
        }, "auto-pass-ipc");
        t.setDaemon(true);
        t.start();
    }

    private void handleClient(LocalSocket sock) {
        try {
            sock.setSoTimeout(3000);
            BufferedReader in = new BufferedReader(new InputStreamReader(sock.getInputStream(), "UTF-8"));
            String line = in.readLine();
            String resp = dispatchCommand(line == null ? "" : line.trim());
            OutputStream out = sock.getOutputStream();
            out.write((resp + "\n").getBytes("UTF-8"));
            out.flush();
        } catch (Throwable t) {
            log("ipc client error: " + t);
        } finally {
            closeAccepted(sock);
        }
    }

    private String dispatchCommand(String cmd) {
        if (cmd.isEmpty() || "PING".equals(cmd)) {
            return "OK pong";
        }
        if ("STATUS".equals(cmd)) {
            return "OK " + buildStatusJson().toString();
        }
        if ("LOG".equals(cmd)) {
            return "OK " + tailLogEscaped(40);
        }
        if (cmd.startsWith("WAKE|")) {
            String src = cmd.substring(5);
            String note;
            synchronized (fsm) {
                note = fsm.triggerWake("ipc:" + src, SystemClock.elapsedRealtime());
            }
            log("ipc WAKE from=" + src + " -> " + note);
            wakeLoop();
            return "OK " + note;
        }
        if (cmd.startsWith("TRIGGER|") || "TRIGGER".equals(cmd)) {
            String src = cmd.startsWith("TRIGGER|") ? cmd.substring(8) : "manual";
            String note;
            synchronized (fsm) {
                note = fsm.triggerWake("manual:" + src, SystemClock.elapsedRealtime());
            }
            log("ipc TRIGGER from=" + src + " -> " + note);
            wakeLoop();
            return "OK " + note;
        }
        if (cmd.startsWith("SET|")) {
            String rest = cmd.substring(4);
            int sep = rest.indexOf('|');
            if (sep <= 0) return "ERR bad_set_syntax";
            String key = rest.substring(0, sep).trim();
            String val = rest.substring(sep + 1).trim();
            ConsentConfig updated = ConsentConfig.load(modDir, settingsFile).withUpdate(key, val);
            if (!ConsentConfig.save(settingsFile, updated)) {
                return "ERR save_failed";
            }
            currentConfig = updated;
            log("ipc SET " + key + "=" + val + " -> " + updated);
            wakeLoop();
            return "OK " + updated.toJsonString();
        }
        return "ERR unknown_cmd";
    }

    private JSONObject buildStatusJson() {
        JSONObject o = new JSONObject();
        try {
            ConsentConfig cfg = currentConfig;
            o.put("version", VERSION);
            o.put("state", fsm.state().name());
            o.put("reason", fsm.cycleReason());
            o.put("note", fsm.lastNote());
            o.put("attempts", fsm.attempts());
            o.put("total_passes", fsm.totalPasses());
            o.put("last_action", lastActionResult);
            o.put("last_pass_time", lastPassTime);
            o.put("fd", openFdCount());

            o.put("enabled", cfg.enabled);
            o.put("delay_ms", cfg.delayMs);
            o.put("hide_mode", cfg.hideMode);
            o.put("wait_camera", cfg.waitCamera);

            o.put("user_agreed", lastAgree == null ? "unknown" : String.valueOf(lastAgree));
            o.put("camera_active", lastCamera);
            o.put("camera_detail", bridge.lastCameraDetail);
            o.put("power_off", lastPowerOff);
            o.put("screen_on", lastScreenOn);
            o.put("capabilities", bridge.capabilitySummary());

            o.put("prop_boot_completed", VehicleConsentBridge.getProp("sys.boot_completed"));
            o.put("prop_enabled_screen", VehicleConsentBridge.getProp("sys.boot.enabled_screen"));
            o.put("prop_confirm_screen", VehicleConsentBridge.getProp("sys.boot.confirm_screen"));
            o.put("prop_show_screen", VehicleConsentBridge.getProp("sys.boot.show_screen"));
        } catch (Throwable ignored) {
        }
        return o;
    }

    /** KitKat LocalSocket.close() leaks accepted FDs because mFdCreatedInternally=false. */
    static void closeAccepted(LocalSocket sock) {
        if (sock == null) return;
        FileDescriptor fd = null;
        try {
            fd = sock.getFileDescriptor();
        } catch (Throwable ignored) {
        }
        try {
            sock.close();
        } catch (Throwable ignored) {
        }
        if (fd != null && fd.valid()) {
            try {
                Object os = Class.forName("libcore.io.Libcore").getField("os").get(null);
                os.getClass().getMethod("close", FileDescriptor.class).invoke(os, fd);
            } catch (Throwable ignored) {
            }
        }
    }

    static int openFdCount() {
        String[] fds = new File("/proc/self/fd").list();
        return fds == null ? -1 : fds.length;
    }

    // ---- Logging ----

    private static synchronized String tailLogEscaped(int maxLines) {
        File f = new File(LOG_PATH);
        if (!f.isFile()) return "(로그 파일 없음)";
        List<String> lines = new ArrayList<String>();
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            try {
                String line;
                while ((line = r.readLine()) != null) {
                    lines.add(line);
                    if (lines.size() > maxLines) {
                        lines.remove(0);
                    }
                }
            } finally {
                r.close();
            }
        } catch (Throwable t) {
            return "(로그 읽기 실패: " + t.getMessage() + ")";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) sb.append("\\n");
            sb.append(lines.get(i).replace("\\", "\\\\").replace("\r", "").replace("\n", ""));
        }
        return sb.toString();
    }

    private static String nowClock() {
        return new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
    }

    private static synchronized void log(String msg) {
        System.out.println("[AutoConsent] " + msg);
        try {
            File f = new File(LOG_PATH);
            if (f.isFile() && f.length() >= LOG_MAX_BYTES) {
                File old = new File(LOG_OLD_PATH);
                if (old.exists()) old.delete();
                f.renameTo(old);
            }
            FileOutputStream out = new FileOutputStream(f, true);
            try {
                String ts = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(new Date());
                out.write((ts + " " + msg + "\n").getBytes("UTF-8"));
            } finally {
                out.close();
            }
        } catch (Throwable ignored) {
        }
    }
}
