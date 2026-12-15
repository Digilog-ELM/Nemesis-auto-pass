package com.gen5w.autoconsent.svc;

/**
 * Pure, deterministic state machine for Gen5W ConsentScreenUI auto-pass (v1.1.0).
 *
 * Proven real-car behavior (MQ422HEV KOR 260902):
 *  - On UserProfile-enabled Gen5W vehicles, IModeManager.agreeUserLicense() only notifies listeners
 *    and does NOT close ConsentScreen or flip isUserClickedAgree() to true.
 *  - IMicomFactoryService.hideConsentScreen() broadcasts com.mobis.intent.action.HIDE_CONSENT_SCREEN,
 *    which triggers ConsentScreen.confirm() -> setUser() -> notifyConsentScreenChanged(1) ->
 *    UserAgree Intent -> isUserClickedAgree() == true and closes the screen cleanly.
 *  - During boot, ConsentScreen's confirm button stays disabled until sys.boot.enabled_screen=true
 *    (mScreenEnabled=true). Waiting briefly for enabled_screen (capped at ENABLED_WAIT_MAX_MS)
 *    before applying delayMs + calling hideConsentScreen() ensures fast, reliable dismissal.
 */
public final class ConsentStateMachine {
    public enum State {
        IDLE,
        WAITING_READY,
        DELAYING,
        WAIT_CAMERA_CLEAR,
        ATTEMPTING,
        VERIFYING,
        DONE,
        GAVE_UP
    }

    public enum Action {
        NONE,
        CALL_HIDE,
        CALL_AGREE,
        CALL_BOTH
    }

    public static final int MAX_ATTEMPTS = 6;
    public static final long RETRY_INTERVAL_MS = 500L;
    public static final long VERIFY_WAIT_MS = 450L;
    public static final long CAMERA_SETTLE_MS = 800L;
    public static final long ENABLED_WAIT_MAX_MS = 4000L;
    public static final long CYCLE_TIMEOUT_MS = 45000L;
    public static final long SLEEP_GAP_MS = 15000L;
    public static final long SCREEN_OFF_REARM_MS = 3000L;

    public static final class Snapshot {
        public final long nowMs;
        public final ConsentConfig config;
        public final boolean bootCompleted;
        public final boolean micomReady;
        public final boolean enabledScreen;
        public final boolean powerOff;
        public final boolean screenOn;
        public final boolean cameraActive;
        public final Boolean userClickedAgree;
        public final boolean hideAvailable;

        public Snapshot(long nowMs, ConsentConfig config,
                        boolean bootCompleted, boolean micomReady,
                        boolean enabledScreen,
                        boolean powerOff, boolean screenOn,
                        boolean cameraActive, Boolean userClickedAgree,
                        boolean hideAvailable) {
            this.nowMs = nowMs;
            this.config = config == null ? ConsentConfig.defaults() : config;
            this.bootCompleted = bootCompleted;
            this.micomReady = micomReady;
            this.enabledScreen = enabledScreen;
            this.powerOff = powerOff;
            this.screenOn = screenOn;
            this.cameraActive = cameraActive;
            this.userClickedAgree = userClickedAgree;
            this.hideAvailable = hideAvailable;
        }
    }

    public static final class Decision {
        public final Action action;
        public final String note;

        Decision(Action action, String note) {
            this.action = action;
            this.note = note;
        }
    }

    private State state = State.WAITING_READY;
    private String cycleReason = "boot";
    private long lastTickMs = -1L;
    private long cycleActiveElapsedMs = 0L;
    private long waitEnabledSinceMs = -1L;
    private long readySinceMs = -1L;
    private long cameraClearedAtMs = -1L;
    private long lastAttemptAtMs = -1L;
    private long verifySinceMs = -1L;
    private int attempts = 0;
    private boolean sawFalseThisCycle = false;

    private Boolean lastPowerOff = null;
    private Boolean lastScreenOn = null;
    private long screenOffSinceMs = -1L;
    private Boolean lastUserAgreed = null;

    private int totalPasses = 0;
    private String lastNote = "init";

    public State state() {
        return state;
    }

    public int attempts() {
        return attempts;
    }

    public int totalPasses() {
        return totalPasses;
    }

    public String cycleReason() {
        return cycleReason;
    }

    public String lastNote() {
        return lastNote;
    }

    public boolean isActiveCycle() {
        return state == State.WAITING_READY
                || state == State.DELAYING
                || state == State.WAIT_CAMERA_CLEAR
                || state == State.ATTEMPTING
                || state == State.VERIFYING;
    }

    /** Explicitly starts a fresh pass cycle (e.g. from ACTION_ACC_STATUS_CHANGED or manual UI button). */
    public String triggerWake(String reason, long nowMs) {
        cycleReason = (reason == null || reason.trim().isEmpty()) ? "wake" : reason.trim();
        state = State.WAITING_READY;
        cycleActiveElapsedMs = 0L;
        waitEnabledSinceMs = -1L;
        readySinceMs = -1L;
        cameraClearedAtMs = -1L;
        lastAttemptAtMs = -1L;
        verifySinceMs = -1L;
        attempts = 0;
        sawFalseThisCycle = false;
        lastNote = "rearmed(" + cycleReason + ")";
        return lastNote;
    }

    public Decision tick(Snapshot s) {
        long dt = 0L;
        if (lastTickMs >= 0L && s.nowMs >= lastTickMs) {
            dt = s.nowMs - lastTickMs;
        }

        // 1. Detect passive wake / re-arm transitions even while DONE/IDLE/GAVE_UP
        String autoRearm = detectTransitions(s, dt);
        lastTickMs = s.nowMs;

        if (autoRearm != null) {
            triggerWake(autoRearm, s.nowMs);
        }

        // 2. Respect disabled toggle immediately without mutating car state
        if (!s.config.enabled) {
            if (isActiveCycle()) {
                state = State.IDLE;
                lastNote = "disabled";
                return new Decision(Action.NONE, lastNote);
            }
            return new Decision(Action.NONE, null);
        }

        // 3. Inactive states just observe transitions
        if (state == State.DONE || state == State.GAVE_UP || state == State.IDLE) {
            return new Decision(Action.NONE, null);
        }

        // 4. Power off / screen off / boot or micom not ready -> wait cleanly
        if (!s.bootCompleted || !s.micomReady || s.powerOff || !s.screenOn) {
            waitEnabledSinceMs = -1L;
            if (state != State.WAITING_READY) {
                state = State.WAITING_READY;
                readySinceMs = -1L;
                verifySinceMs = -1L;
                lastNote = "waiting_ready(boot=" + s.bootCompleted
                        + ",micom=" + s.micomReady
                        + ",pwrOff=" + s.powerOff
                        + ",scr=" + s.screenOn + ")";
                return new Decision(Action.NONE, lastNote);
            }
            return new Decision(Action.NONE, null);
        }

        // 5. Camera / reverse protection: pause everything while rear camera/AVM is shown
        boolean blockedByCamera = s.config.waitCamera && s.cameraActive;
        if (blockedByCamera) {
            cameraClearedAtMs = -1L;
            if (state != State.WAIT_CAMERA_CLEAR) {
                state = State.WAIT_CAMERA_CLEAR;
                verifySinceMs = -1L;
                lastNote = "camera_active_hold";
                return new Decision(Action.NONE, lastNote);
            }
            return new Decision(Action.NONE, null);
        }

        // 6. Camera just cleared -> enforce settle window before touching consent UI
        if (state == State.WAIT_CAMERA_CLEAR) {
            if (cameraClearedAtMs < 0L) {
                cameraClearedAtMs = s.nowMs;
                lastNote = "camera_cleared_settling";
                return new Decision(Action.NONE, lastNote);
            }
            if (s.nowMs - cameraClearedAtMs < CAMERA_SETTLE_MS) {
                return new Decision(Action.NONE, null);
            }
            if (readySinceMs < 0L) readySinceMs = s.nowMs;
            state = State.DELAYING;
            lastNote = "camera_settled";
        }

        // 7. Count active elapsed budget (only while ready and not held by camera)
        cycleActiveElapsedMs += Math.min(dt, 5000L);
        if (cycleActiveElapsedMs >= CYCLE_TIMEOUT_MS && state != State.VERIFYING) {
            state = State.GAVE_UP;
            lastNote = "cycle_timeout(" + cycleActiveElapsedMs + "ms)";
            return new Decision(Action.NONE, lastNote);
        }

        // 8. Transition WAITING_READY -> wait briefly for sys.boot.enabled_screen=true, then DELAYING
        if (state == State.WAITING_READY) {
            if (!s.enabledScreen && Boolean.FALSE.equals(s.userClickedAgree)) {
                if (waitEnabledSinceMs < 0L) {
                    waitEnabledSinceMs = s.nowMs;
                    lastNote = "waiting_enabled_screen";
                    return new Decision(Action.NONE, lastNote);
                }
                if (s.nowMs - waitEnabledSinceMs < ENABLED_WAIT_MAX_MS) {
                    return new Decision(Action.NONE, null);
                }
            }
            readySinceMs = s.nowMs;
            if (Boolean.FALSE.equals(s.userClickedAgree)) {
                sawFalseThisCycle = true;
            }
            state = State.DELAYING;
            lastNote = "delaying(" + s.config.delayMs + "ms,en=" + s.enabledScreen + ")";
            if (s.config.delayMs > 0L) {
                return new Decision(Action.NONE, lastNote);
            }
        }

        // 9. Wait configured delay (allows profile selection / UI stabilization / late ACC reset)
        if (state == State.DELAYING) {
            if (Boolean.FALSE.equals(s.userClickedAgree)) {
                sawFalseThisCycle = true;
            } else if (sawFalseThisCycle && Boolean.TRUE.equals(s.userClickedAgree)) {
                state = State.DONE;
                lastNote = "manual_agreed_during_delay";
                return new Decision(Action.NONE, lastNote);
            }
            if (s.nowMs - readySinceMs < s.config.delayMs) {
                return new Decision(Action.NONE, null);
            }
            state = State.ATTEMPTING;
        }

        // 10. VERIFYING after API call
        if (state == State.VERIFYING) {
            if (Boolean.TRUE.equals(s.userClickedAgree)) {
                state = State.DONE;
                totalPasses++;
                lastNote = "passed_verified(attempts=" + attempts + ")";
                return new Decision(Action.NONE, lastNote);
            }
            if (s.nowMs - verifySinceMs < VERIFY_WAIT_MS) {
                return new Decision(Action.NONE, null);
            }
            state = State.ATTEMPTING;
        }

        // 11. ATTEMPTING
        if (state == State.ATTEMPTING) {
            if (s.userClickedAgree == null) {
                // IModeManager unavailable right now; wait without burning attempts
                return new Decision(Action.NONE, null);
            }
            if (s.userClickedAgree.booleanValue()) {
                state = State.DONE;
                if (attempts > 0) {
                    totalPasses++;
                    lastNote = "passed_confirmed(attempts=" + attempts + ")";
                } else {
                    lastNote = "already_agreed";
                }
                return new Decision(Action.NONE, lastNote);
            }
            if (attempts >= MAX_ATTEMPTS) {
                state = State.GAVE_UP;
                lastNote = "max_attempts_reached(" + attempts + ")";
                return new Decision(Action.NONE, lastNote);
            }
            if (lastAttemptAtMs >= 0L && (s.nowMs - lastAttemptAtMs) < RETRY_INTERVAL_MS) {
                return new Decision(Action.NONE, null);
            }
            attempts++;
            lastAttemptAtMs = s.nowMs;
            verifySinceMs = s.nowMs;
            state = State.VERIFYING;
            Action act = selectAction(s.config.hideMode, s.hideAvailable);
            lastNote = "call_" + act.name().toLowerCase() + "(attempt=" + attempts + "/" + MAX_ATTEMPTS + ")";
            return new Decision(act, lastNote);
        }

        return new Decision(Action.NONE, null);
    }

    private static Action selectAction(String mode, boolean hideAvailable) {
        if (ConsentConfig.MODE_AGREE_ONLY.equals(mode)) {
            return Action.CALL_AGREE;
        }
        if (ConsentConfig.MODE_BOTH.equals(mode)) {
            return hideAvailable ? Action.CALL_BOTH : Action.CALL_AGREE;
        }
        // MODE_HIDE_FIRST (default & proven on MQ4/Gen5W UserProfile builds)
        return hideAvailable ? Action.CALL_HIDE : Action.CALL_AGREE;
    }

    private String detectTransitions(Snapshot s, long dt) {
        String reason = null;

        if (lastTickMs >= 0L && dt >= SLEEP_GAP_MS) {
            reason = "sleep_jump(" + (dt / 1000L) + "s)";
        }

        if (lastPowerOff != null && lastPowerOff.booleanValue() && !s.powerOff) {
            reason = "power_on";
        }
        lastPowerOff = Boolean.valueOf(s.powerOff);

        if (!s.screenOn) {
            if (screenOffSinceMs < 0L) screenOffSinceMs = s.nowMs;
        } else {
            if (lastScreenOn != null && !lastScreenOn.booleanValue()) {
                long offDur = screenOffSinceMs >= 0L ? (s.nowMs - screenOffSinceMs) : 0L;
                if (offDur >= SCREEN_OFF_REARM_MS && reason == null && !isActiveCycle()) {
                    reason = "screen_on(" + (offDur / 1000L) + "s)";
                }
            }
            screenOffSinceMs = -1L;
        }
        lastScreenOn = Boolean.valueOf(s.screenOn);

        if (s.userClickedAgree != null) {
            if (Boolean.TRUE.equals(lastUserAgreed) && !s.userClickedAgree.booleanValue()) {
                if (reason == null && !isActiveCycle()) {
                    reason = "agree_reset_false";
                }
            }
            lastUserAgreed = s.userClickedAgree;
        }

        return reason;
    }
}
