package com.gen5w.autoconsent.svc;

import com.gen5w.autopass.DaemonClient;

/**
 * Host JVM unit tests for Auto Pass v1.1.0:
 *  - hideConsentScreen()-first primary dismissal & verification
 *  - sys.boot.enabled_screen readiness waiting (+4s cap)
 *  - rear camera / AVM hold + settle protection
 *  - ACC wake, delayed ModeManager reset, QuickBoot sleep jump, power/screen transitions
 *  - v1.0.0 -> v1.1.0 config migration ("fallback"/"always" -> "hide_first", "off" -> "agree_only")
 *  - totalPasses counter & MAX_ATTEMPTS hard guard
 */
public final class AutoPassHostTest {
    private static int passed;

    public static void main(String[] args) {
        normalBootWaitsEnabledScreenThenDelayThenCallsHide();
        enabledScreenTimeoutCapProceedsAfter4s();
        manualAgreeDuringDelaySkipsApiCall();
        rearCameraHoldsIndefinitelyThenSettlesAndCallsHide();
        rearCameraInterruptingDelayPausesCleanly();
        hideFirstFallsBackToAgreeWhenHideUnavailable();
        bothAndAgreeOnlyModesWork();
        accWakeReArmsAndPassesWithTotalPassesCounted();
        accWakeDelayedModeManagerResetCaughtDuringDelay();
        accWakeShortStopAlreadyAgreedDoesNothing();
        quickBootSleepJumpAndPowerScreenTransitionsReArm();
        agreeResetTrueToFalseReArms();
        maxAttemptsStopsCallingUntilNextWake();
        disabledToggleBlocksAllCalls();
        configMigrationAndClamping();
        logUnescapeHelper();
        System.out.println("AutoPassHostTest: " + passed + " passed");
    }

    private static ConsentStateMachine.Snapshot snap(
            long now, ConsentConfig cfg,
            boolean boot, boolean micom, boolean enabledScr,
            boolean pwrOff, boolean scrOn,
            boolean cam, Boolean agreed, boolean hideAvail) {
        return new ConsentStateMachine.Snapshot(
                now, cfg, boot, micom, enabledScr, pwrOff, scrOn, cam, agreed, hideAvail);
    }

    static void normalBootWaitsEnabledScreenThenDelayThenCallsHide() {
        ConsentStateMachine fsm = new ConsentStateMachine();
        ConsentConfig cfg = ConsentConfig.defaults(); // delay=1500ms, mode=hide_first

        // Boot not ready -> WAITING_READY
        eq(ConsentStateMachine.Action.NONE, fsm.tick(snap(0, cfg, false, false, false, false, true, false, false, true)).action);
        eq(ConsentStateMachine.State.WAITING_READY, fsm.state());

        // boot_completed=1, but sys.boot.enabled_screen=false -> waits cleanly
        eq(ConsentStateMachine.Action.NONE, fsm.tick(snap(1000, cfg, true, true, false, false, true, false, false, true)).action);
        eq(ConsentStateMachine.State.WAITING_READY, fsm.state());
        eq(ConsentStateMachine.Action.NONE, fsm.tick(snap(2500, cfg, true, true, false, false, true, false, false, true)).action);
        eq(ConsentStateMachine.State.WAITING_READY, fsm.state());

        // sys.boot.enabled_screen=true at t=3000 -> starts 1500ms delay
        eq(ConsentStateMachine.Action.NONE, fsm.tick(snap(3000, cfg, true, true, true, false, true, false, false, true)).action);
        eq(ConsentStateMachine.State.DELAYING, fsm.state());

        // Inside 1.5s delay at t=4400 -> NONE
        eq(ConsentStateMachine.Action.NONE, fsm.tick(snap(4400, cfg, true, true, true, false, true, false, false, true)).action);

        // At t=4500 -> immediately calls CALL_HIDE (NOT agree!)
        eq(ConsentStateMachine.Action.CALL_HIDE, fsm.tick(snap(4500, cfg, true, true, true, false, true, false, false, true)).action);
        eq(ConsentStateMachine.State.VERIFYING, fsm.state());
        eq(1, fsm.attempts());

        // 200ms later userClickedAgree flips true -> immediately DONE and totalPasses=1!
        eq(ConsentStateMachine.Action.NONE, fsm.tick(snap(4700, cfg, true, true, true, false, true, false, true, true)).action);
        eq(ConsentStateMachine.State.DONE, fsm.state());
        eq(1, fsm.totalPasses());

        // Never calls again
        eq(ConsentStateMachine.Action.NONE, fsm.tick(snap(10000, cfg, true, true, true, false, true, false, true, true)).action);
        eq(1, fsm.attempts());
    }

    static void enabledScreenTimeoutCapProceedsAfter4s() {
        ConsentStateMachine fsm = new ConsentStateMachine();
        ConsentConfig cfg = new ConsentConfig(true, 0L, ConsentConfig.MODE_HIDE_FIRST, true);

        // Trim never sets sys.boot.enabled_screen=true -> waits up to 4000ms then proceeds
        eq(ConsentStateMachine.Action.NONE, fsm.tick(snap(1000, cfg, true, true, false, false, true, false, false, true)).action);
        eq(ConsentStateMachine.Action.NONE, fsm.tick(snap(4500, cfg, true, true, false, false, true, false, false, true)).action);
        eq(ConsentStateMachine.Action.CALL_HIDE, fsm.tick(snap(5000, cfg, true, true, false, false, true, false, false, true)).action);
    }

    static void manualAgreeDuringDelaySkipsApiCall() {
        ConsentStateMachine fsm = new ConsentStateMachine();
        ConsentConfig cfg = ConsentConfig.defaults();

        eq(ConsentStateMachine.Action.NONE, fsm.tick(snap(1000, cfg, true, true, true, false, true, false, false, true)).action);
        eq(ConsentStateMachine.Action.NONE, fsm.tick(snap(1600, cfg, true, true, true, false, true, false, true, true)).action);
        eq(ConsentStateMachine.State.DONE, fsm.state());
        eq(0, fsm.attempts());
        eq(0, fsm.totalPasses());
    }

    static void rearCameraHoldsIndefinitelyThenSettlesAndCallsHide() {
        ConsentStateMachine fsm = new ConsentStateMachine();
        ConsentConfig cfg = ConsentConfig.defaults(); // delay=1500ms, waitCamera=true

        for (long t = 0; t <= 60000; t += 2000) {
            eq(ConsentStateMachine.Action.NONE,
                    fsm.tick(snap(t, cfg, true, true, true, false, true, true, false, true)).action);
            eq(ConsentStateMachine.State.WAIT_CAMERA_CLEAR, fsm.state());
        }
        eq(0, fsm.attempts());

        // Camera clears at t=62000 -> 800ms settle -> t=62800 starts 1500ms delay -> t=64300 CALL_HIDE
        eq(ConsentStateMachine.Action.NONE, fsm.tick(snap(62000, cfg, true, true, true, false, true, false, false, true)).action);
        eq(ConsentStateMachine.Action.NONE, fsm.tick(snap(62600, cfg, true, true, true, false, true, false, false, true)).action);
        eq(ConsentStateMachine.Action.NONE, fsm.tick(snap(62800, cfg, true, true, true, false, true, false, false, true)).action);
        eq(ConsentStateMachine.State.DELAYING, fsm.state());
        eq(ConsentStateMachine.Action.CALL_HIDE, fsm.tick(snap(64300, cfg, true, true, true, false, true, false, false, true)).action);
        eq(ConsentStateMachine.Action.NONE, fsm.tick(snap(64600, cfg, true, true, true, false, true, false, true, true)).action);
        eq(ConsentStateMachine.State.DONE, fsm.state());
        eq(1, fsm.totalPasses());
    }

    static void rearCameraInterruptingDelayPausesCleanly() {
        ConsentStateMachine fsm = new ConsentStateMachine();
        ConsentConfig cfg = ConsentConfig.defaults();

        eq(ConsentStateMachine.Action.NONE, fsm.tick(snap(1000, cfg, true, true, true, false, true, false, false, true)).action);
        eq(ConsentStateMachine.Action.NONE, fsm.tick(snap(1800, cfg, true, true, true, false, true, true, false, true)).action);
        eq(ConsentStateMachine.State.WAIT_CAMERA_CLEAR, fsm.state());

        eq(ConsentStateMachine.Action.NONE, fsm.tick(snap(4000, cfg, true, true, true, false, true, false, false, true)).action);
        eq(ConsentStateMachine.Action.NONE, fsm.tick(snap(4600, cfg, true, true, true, false, true, false, false, true)).action);
        eq(ConsentStateMachine.Action.CALL_HIDE, fsm.tick(snap(4800, cfg, true, true, true, false, true, false, false, true)).action);
    }

    static void hideFirstFallsBackToAgreeWhenHideUnavailable() {
        ConsentStateMachine fsm = new ConsentStateMachine();
        ConsentConfig cfg = new ConsentConfig(true, 0L, ConsentConfig.MODE_HIDE_FIRST, true);

        eq(ConsentStateMachine.Action.CALL_AGREE,
                fsm.tick(snap(1000, cfg, true, true, true, false, true, false, false, false)).action);
    }

    static void bothAndAgreeOnlyModesWork() {
        ConsentStateMachine fsmBoth = new ConsentStateMachine();
        ConsentConfig cfgBoth = new ConsentConfig(true, 0L, ConsentConfig.MODE_BOTH, true);
        eq(ConsentStateMachine.Action.CALL_BOTH,
                fsmBoth.tick(snap(1000, cfgBoth, true, true, true, false, true, false, false, true)).action);

        ConsentStateMachine fsmAgree = new ConsentStateMachine();
        ConsentConfig cfgAgree = new ConsentConfig(true, 0L, ConsentConfig.MODE_AGREE_ONLY, true);
        eq(ConsentStateMachine.Action.CALL_AGREE,
                fsmAgree.tick(snap(1000, cfgAgree, true, true, true, false, true, false, false, true)).action);
    }

    static void accWakeReArmsAndPassesWithTotalPassesCounted() {
        ConsentStateMachine fsm = new ConsentStateMachine();
        ConsentConfig cfg = new ConsentConfig(true, 500L, ConsentConfig.MODE_HIDE_FIRST, true);

        fsm.tick(snap(1000, cfg, true, true, true, false, true, false, false, true));
        eq(ConsentStateMachine.Action.CALL_HIDE, fsm.tick(snap(1500, cfg, true, true, true, false, true, false, false, true)).action);
        // Simulate agree turning true AFTER VERIFY_WAIT_MS (i.e. inside ATTEMPTING!) -> must still increment totalPasses!
        fsm.tick(snap(2000, cfg, true, true, true, false, true, false, false, true)); // VERIFYING -> ATTEMPTING
        fsm.tick(snap(2200, cfg, true, true, true, false, true, false, true, true));  // ATTEMPTING sees true!
        eq(ConsentStateMachine.State.DONE, fsm.state());
        eq(1, fsm.totalPasses());

        // ACC wake -> second pass
        fsm.triggerWake("ipc:ACTION_ACC_STATUS_CHANGED", 100000);
        fsm.tick(snap(100000, cfg, true, true, true, false, true, false, false, true));
        eq(ConsentStateMachine.Action.CALL_HIDE, fsm.tick(snap(100500, cfg, true, true, true, false, true, false, false, true)).action);
        fsm.tick(snap(100800, cfg, true, true, true, false, true, false, true, true));
        eq(ConsentStateMachine.State.DONE, fsm.state());
        eq(2, fsm.totalPasses());
    }

    static void accWakeDelayedModeManagerResetCaughtDuringDelay() {
        ConsentStateMachine fsm = new ConsentStateMachine();
        ConsentConfig cfg = ConsentConfig.defaults(); // 1500ms

        fsm.tick(snap(1000, cfg, true, true, true, false, true, false, true, true));
        fsm.tick(snap(2500, cfg, true, true, true, false, true, false, true, true));
        eq(ConsentStateMachine.State.DONE, fsm.state());

        fsm.triggerWake("ipc:ACTION_ACC_STATUS_CHANGED", 20000);
        eq(ConsentStateMachine.Action.NONE, fsm.tick(snap(20000, cfg, true, true, true, false, true, false, true, true)).action);
        eq(ConsentStateMachine.Action.NONE, fsm.tick(snap(20400, cfg, true, true, true, false, true, false, false, true)).action);
        eq(ConsentStateMachine.Action.CALL_HIDE, fsm.tick(snap(21500, cfg, true, true, true, false, true, false, false, true)).action);
    }

    static void accWakeShortStopAlreadyAgreedDoesNothing() {
        ConsentStateMachine fsm = new ConsentStateMachine();
        ConsentConfig cfg = ConsentConfig.defaults();

        fsm.tick(snap(1000, cfg, true, true, true, false, true, false, true, true));
        fsm.tick(snap(2500, cfg, true, true, true, false, true, false, true, true));
        eq(ConsentStateMachine.State.DONE, fsm.state());

        fsm.triggerWake("ipc:ACTION_ACC_STATUS_CHANGED", 20000);
        eq(ConsentStateMachine.Action.NONE, fsm.tick(snap(20000, cfg, true, true, true, false, true, false, true, true)).action);
        eq(ConsentStateMachine.Action.NONE, fsm.tick(snap(21500, cfg, true, true, true, false, true, false, true, true)).action);
        eq(ConsentStateMachine.State.DONE, fsm.state());
        eq(0, fsm.attempts());
        eq(0, fsm.totalPasses());
    }

    static void quickBootSleepJumpAndPowerScreenTransitionsReArm() {
        ConsentStateMachine fsm = new ConsentStateMachine();
        ConsentConfig cfg = new ConsentConfig(true, 1000L, ConsentConfig.MODE_HIDE_FIRST, true);

        fsm.tick(snap(1000, cfg, true, true, true, false, true, false, true, true));
        fsm.tick(snap(2000, cfg, true, true, true, false, true, false, true, true));
        eq(ConsentStateMachine.State.DONE, fsm.state());

        // Sleep jump
        fsm.tick(snap(22000, cfg, true, true, true, false, true, false, false, true));
        eq(ConsentStateMachine.State.DELAYING, fsm.state());
        eq(ConsentStateMachine.Action.CALL_HIDE, fsm.tick(snap(23000, cfg, true, true, true, false, true, false, false, true)).action);
        fsm.tick(snap(23300, cfg, true, true, true, false, true, false, true, true));
        eq(ConsentStateMachine.State.DONE, fsm.state());

        // Power OFF -> ON
        fsm.tick(snap(25000, cfg, true, true, true, true, false, false, true, true));
        fsm.tick(snap(27000, cfg, true, true, true, false, true, false, false, true));
        eq(ConsentStateMachine.State.DELAYING, fsm.state());
        eq(ConsentStateMachine.Action.CALL_HIDE, fsm.tick(snap(28000, cfg, true, true, true, false, true, false, false, true)).action);
        fsm.tick(snap(28300, cfg, true, true, true, false, true, false, true, true));
        eq(ConsentStateMachine.State.DONE, fsm.state());

        // Screen OFF >=3s -> ON
        fsm.tick(snap(31000, cfg, true, true, true, false, false, false, true, true));
        fsm.tick(snap(35000, cfg, true, true, true, false, true, false, false, true));
        eq(ConsentStateMachine.State.DELAYING, fsm.state());
    }

    static void agreeResetTrueToFalseReArms() {
        ConsentStateMachine fsm = new ConsentStateMachine();
        ConsentConfig cfg = new ConsentConfig(true, 500L, ConsentConfig.MODE_HIDE_FIRST, true);

        fsm.tick(snap(1000, cfg, true, true, true, false, true, false, true, true));
        fsm.tick(snap(1500, cfg, true, true, true, false, true, false, true, true));
        eq(ConsentStateMachine.State.DONE, fsm.state());

        fsm.tick(snap(3500, cfg, true, true, true, false, true, false, false, true));
        eq(ConsentStateMachine.State.DELAYING, fsm.state());
        eq(ConsentStateMachine.Action.CALL_HIDE, fsm.tick(snap(4000, cfg, true, true, true, false, true, false, false, true)).action);
    }

    static void maxAttemptsStopsCallingUntilNextWake() {
        ConsentStateMachine fsm = new ConsentStateMachine();
        ConsentConfig cfg = new ConsentConfig(true, 0L, ConsentConfig.MODE_HIDE_FIRST, true);

        int calls = 0;
        long t = 1000L;
        for (int i = 0; i < 40; i++) {
            ConsentStateMachine.Decision d = fsm.tick(snap(t, cfg, true, true, true, false, true, false, false, true));
            if (d.action == ConsentStateMachine.Action.CALL_HIDE) calls++;
            t += 300L;
        }
        eq(ConsentStateMachine.MAX_ATTEMPTS, calls);
        eq(ConsentStateMachine.State.GAVE_UP, fsm.state());
    }

    static void disabledToggleBlocksAllCalls() {
        ConsentStateMachine fsm = new ConsentStateMachine();
        ConsentConfig off = new ConsentConfig(false, 0L, ConsentConfig.MODE_HIDE_FIRST, true);

        eq(ConsentStateMachine.Action.NONE, fsm.tick(snap(1000, off, true, true, true, false, true, false, false, true)).action);
        eq(ConsentStateMachine.State.IDLE, fsm.state());
        eq(0, fsm.attempts());
    }

    static void configMigrationAndClamping() {
        // v1.0.0 settings migration
        eqObj("hide_first", ConsentConfig.fromJsonString("{\"hide_mode\":\"fallback\"}").hideMode);
        eqObj("hide_first", ConsentConfig.fromJsonString("{\"hide_mode\":\"always\"}").hideMode);
        eqObj("agree_only", ConsentConfig.fromJsonString("{\"hide_mode\":\"off\"}").hideMode);
        eqObj("both", ConsentConfig.fromJsonString("{\"hide_mode\":\"both\"}").hideMode);

        ConsentConfig parsed = ConsentConfig.fromJsonString(
                "{\"enabled\":false,\"delay_ms\":\"500\",\"hide_mode\":\"hide_first\",\"wait_camera\":false}");
        eq(false, parsed.enabled);
        eq(500L, parsed.delayMs);
        eqObj("hide_first", parsed.hideMode);
        eq(false, parsed.waitCamera);

        ConsentConfig clamped = new ConsentConfig(true, 999999L, "invalid", true);
        eq(ConsentConfig.MAX_DELAY_MS, clamped.delayMs);
        eqObj("hide_first", clamped.hideMode);
    }

    static void logUnescapeHelper() {
        eqObj("line1\nline2\\end", DaemonClient.unescapeLog("line1\\nline2\\\\end"));
    }

    private static void eq(long want, long got) {
        if (want != got) throw new AssertionError("want " + want + " got " + got);
        passed++;
    }

    private static void eq(boolean want, boolean got) {
        if (want != got) throw new AssertionError("want " + want + " got " + got);
        passed++;
    }

    private static void eq(Object want, Object got) {
        if (want == null ? got != null : !want.equals(got)) {
            throw new AssertionError("want " + want + " got " + got);
        }
        passed++;
    }

    private static void eqObj(Object want, Object got) {
        eq(want, got);
    }
}
