package com.gen5w.autopass;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

/**
 * Compact 1920x720 @ 240dpi (1280x420dp usable under 90px Gen5W StatusBar) automotive UI
 * for Auto Pass v1.1.0 (by Digilog-ELM).
 *  - Zero vertical clipping even with the 90px top StatusBar always visible.
 *  - Top-right Digilog-ELM signature integrated into header corner.
 *  - Synchronizes settings directly with /data/hmgapi/settings/auto-pass.json via daemon IPC.
 */
public final class MainActivity extends Activity {
    private static final int BG = 0xFF0C121E;
    private static final int PANEL = 0xFF151E2E;
    private static final int CARD_INNER = 0xFF1B273B;
    private static final int BORDER = 0xFF2B3B54;
    private static final int ACCENT = 0xFF2FD3C4;
    private static final int ACCENT_FILL = 0xFF144246;
    private static final int TEXT = 0xFFF1F5F9;
    private static final int MUTED = 0xFF94A3B8;
    private static final int GREEN = 0xFF22C55E;
    private static final int GREEN_FILL = 0xFF14532D;
    private static final int RED = 0xFFEF4444;
    private static final int RED_FILL = 0xFF5B1B1F;
    private static final int AMBER = 0xFFFBBF24;

    private static final long[] DELAY_VALUES = {0L, 500L, 1000L, 1500L, 3000L, 5000L};
    private static final String[] DELAY_LABELS = {"즉시", "0.5초", "1초", "1.5초", "3초", "5초"};
    private static final String[] MODE_VALUES = {"hide_first", "both", "agree_only"};
    private static final String[] MODE_LABELS = {"hideConsent 우선 (권장)", "hide + agree 동시", "agreeUserLicense만"};

    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile boolean alive = false;
    private volatile boolean pollBusy = false;

    private boolean curEnabled = true;
    private long curDelayMs = 1500L;
    private String curHideMode = "hide_first";
    private boolean curWaitCamera = true;

    private Button btnMaster;
    private Button btnWaitCam;
    private final Button[] delayBtns = new Button[DELAY_VALUES.length];
    private final Button[] modeBtns = new Button[MODE_VALUES.length];

    private TextView tvConnBadge;
    private TextView tvStateBig;
    private TextView tvStateDetail;
    private TextView tvAgreeVal;
    private TextView tvCamVal;
    private TextView tvPwrVal;
    private TextView tvPropVal;
    private TextView tvCapVal;
    private TextView tvActionVal;
    private TextView tvLogBody;
    private ScrollView logScroll;

    private final Runnable pollTask = new Runnable() {
        @Override
        public void run() {
            if (!alive) return;
            refreshFromDaemon(false);
            ui.postDelayed(this, 2000L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
        refreshControls();
    }

    @Override
    protected void onStart() {
        super.onStart();
        alive = true;
        refreshFromDaemon(true);
        ui.removeCallbacks(pollTask);
        ui.postDelayed(pollTask, 2000L);
    }

    @Override
    protected void onStop() {
        alive = false;
        ui.removeCallbacks(pollTask);
        super.onStop();
    }

    // ---- UI Construction (strictly sized for 420dp usable height under 90px StatusBar) ----

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(18), dp(8), dp(18), dp(10));

        root.addView(buildHeader(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        bodyLp.topMargin = dp(8);

        LinearLayout left = buildLeftStatusColumn();
        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 0.43f);
        leftLp.rightMargin = dp(10);
        body.addView(left, leftLp);

        LinearLayout right = buildRightSettingsColumn();
        LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 0.57f);
        body.addView(right, rightLp);

        root.addView(body, bodyLp);
        return root;
    }

    private View buildHeader() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(14), dp(7), dp(14), dp(7));
        bar.setBackground(roundRect(PANEL, BORDER, dp(11)));

        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvTitle = makeText("Auto Pass", 18f, TEXT, true);
        titleRow.addView(tvTitle);

        TextView tvVer = makeText("v1.2.1", 11f, ACCENT, true);
        tvVer.setPadding(dp(7), dp(1), dp(7), dp(1));
        tvVer.setBackground(roundRect(ACCENT_FILL, ACCENT, dp(5)));
        LinearLayout.LayoutParams verLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        verLp.leftMargin = dp(8);
        titleRow.addView(tvVer, verLp);

        TextView tvSub = makeText("부팅 안전문구 자동 통과 · NEMESIS 단독 (HMG-API 불필요) · 후방카메라 충돌 방지", 11f, MUTED, false);
        tvSub.setSingleLine(true);
        tvSub.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(2);

        titleBox.addView(titleRow);
        titleBox.addView(tvSub, subLp);
        bar.addView(titleBox, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        btnMaster = makeButton("", 13f);
        btnMaster.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sendSet("enabled", String.valueOf(!curEnabled));
            }
        });
        LinearLayout.LayoutParams masterLp = new LinearLayout.LayoutParams(dp(134), dp(36));
        masterLp.rightMargin = dp(7);
        bar.addView(btnMaster, masterLp);

        Button btnRefresh = makeButton("새로고침", 12.5f);
        btnRefresh.setBackground(roundRect(CARD_INNER, BORDER, dp(8)));
        btnRefresh.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                refreshFromDaemon(true);
            }
        });
        LinearLayout.LayoutParams refLp = new LinearLayout.LayoutParams(dp(86), dp(36));
        refLp.rightMargin = dp(7);
        bar.addView(btnRefresh, refLp);

        Button btnClose = makeButton("닫기", 12.5f);
        btnClose.setBackground(roundRect(CARD_INNER, BORDER, dp(8)));
        btnClose.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(dp(66), dp(36));
        closeLp.rightMargin = dp(8);
        bar.addView(btnClose, closeLp);

        // Top-right corner author signature (Digilog-ELM) integrated cleanly without extra row height
        TextView tvSig = makeText("Digilog-ELM", 10.5f, ACCENT, true);
        tvSig.setPadding(dp(7), dp(2), dp(7), dp(2));
        tvSig.setBackground(roundRect(BG, BORDER, dp(5)));
        LinearLayout.LayoutParams sigLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sigLp.gravity = Gravity.TOP;
        bar.addView(tvSig, sigLp);

        return bar;
    }

    private LinearLayout buildLeftStatusColumn() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundRect(PANEL, BORDER, dp(12)));
        card.setPadding(dp(14), dp(10), dp(14), dp(10));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView lbl = makeText("실시간 동작 상태", 12.5f, MUTED, true);
        top.addView(lbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tvConnBadge = makeText("연결 대기 중", 11f, AMBER, true);
        tvConnBadge.setPadding(dp(7), dp(2), dp(7), dp(2));
        tvConnBadge.setBackground(roundRect(CARD_INNER, BORDER, dp(6)));
        top.addView(tvConnBadge);
        card.addView(top);

        // Compact horizontal hero bar (saves ~42dp vertically vs tall centered card)
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.HORIZONTAL);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        hero.setBackground(roundRect(CARD_INNER, BORDER, dp(9)));
        hero.setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        heroLp.topMargin = dp(7);
        heroLp.bottomMargin = dp(6);

        tvStateBig = makeText("대기 중", 18f, ACCENT, true);
        hero.addView(tvStateBig);

        tvStateDetail = makeText("데몬 응답 대기 중", 11f, MUTED, false);
        tvStateDetail.setGravity(Gravity.RIGHT);
        tvStateDetail.setSingleLine(true);
        tvStateDetail.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams detLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        detLp.leftMargin = dp(8);
        hero.addView(tvStateDetail, detLp);
        card.addView(hero, heroLp);

        tvAgreeVal = addDiagRow(card, "isUserClickedAgree()");
        tvCamVal = addDiagRow(card, "후방카메라 / R단");
        tvPwrVal = addDiagRow(card, "전원 / 화면 상태");
        tvPropVal = addDiagRow(card, "부팅 프로퍼티");
        tvCapVal = addDiagRow(card, "API 탐지");
        tvActionVal = addDiagRow(card, "최근 실행 결과");

        View spacer = new View(this);
        card.addView(spacer, new LinearLayout.LayoutParams(1, 0, 1f));

        Button btnManual = makeButton("지금 상태 확인 · 수동 통과 테스트", 13f);
        btnManual.setBackground(roundRect(ACCENT_FILL, ACCENT, dp(9)));
        btnManual.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sendTrigger();
            }
        });
        LinearLayout.LayoutParams manLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(38));
        manLp.topMargin = dp(6);
        card.addView(btnManual, manLp);
        return card;
    }

    private TextView addDiagRow(LinearLayout parent, String label) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(4);

        TextView k = makeText(label, 12f, MUTED, false);
        row.addView(k, new LinearLayout.LayoutParams(dp(136), ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView v = makeText("-", 12f, TEXT, true);
        v.setSingleLine(true);
        v.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        parent.addView(row, rowLp);
        return v;
    }

    private LinearLayout buildRightSettingsColumn() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        // Card 1: Compact Settings (~170dp)
        LinearLayout setCard = new LinearLayout(this);
        setCard.setOrientation(LinearLayout.VERTICAL);
        setCard.setBackground(roundRect(PANEL, BORDER, dp(12)));
        setCard.setPadding(dp(14), dp(9), dp(14), dp(9));

        TextView lblDelay = makeText("확인 버튼 활성화 후 대기 시간 (프로필 선택 여유)", 12f, TEXT, true);
        setCard.addView(lblDelay);

        LinearLayout delayRow = new LinearLayout(this);
        delayRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams drLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        drLp.topMargin = dp(5);
        for (int i = 0; i < DELAY_VALUES.length; i++) {
            final long ms = DELAY_VALUES[i];
            Button b = makeButton(DELAY_LABELS[i], 12f);
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    sendSet("delay_ms", String.valueOf(ms));
                }
            });
            delayBtns[i] = b;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(33), 1f);
            if (i > 0) lp.leftMargin = dp(5);
            delayRow.addView(b, lp);
        }
        setCard.addView(delayRow, drLp);

        TextView lblMode = makeText("호출 API 방식", 12f, TEXT, true);
        LinearLayout.LayoutParams lmLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lmLp.topMargin = dp(8);
        setCard.addView(lblMode, lmLp);

        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams mrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mrLp.topMargin = dp(5);
        for (int i = 0; i < MODE_VALUES.length; i++) {
            final String val = MODE_VALUES[i];
            Button b = makeButton(MODE_LABELS[i], 11.5f);
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    sendSet("hide_mode", val);
                }
            });
            modeBtns[i] = b;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(33), 1f);
            if (i > 0) lp.leftMargin = dp(6);
            modeRow.addView(b, lp);
        }
        setCard.addView(modeRow, mrLp);

        LinearLayout camRow = new LinearLayout(this);
        camRow.setOrientation(LinearLayout.HORIZONTAL);
        camRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams crLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        crLp.topMargin = dp(8);

        TextView lblCam = makeText("후방카메라·AVM 표시 중 대기 (후진 해제 후 처리)", 12f, TEXT, false);
        camRow.addView(lblCam, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        btnWaitCam = makeButton("", 12f);
        btnWaitCam.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sendSet("wait_camera", String.valueOf(!curWaitCamera));
            }
        });
        camRow.addView(btnWaitCam, new LinearLayout.LayoutParams(dp(96), dp(32)));
        setCard.addView(camRow, crLp);

        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scLp.bottomMargin = dp(8);
        col.addView(setCard, scLp);

        // Card 2: Spacious scrollable log viewer (~165dp remaining even with 90px StatusBar!)
        LinearLayout logCard = new LinearLayout(this);
        logCard.setOrientation(LinearLayout.VERTICAL);
        logCard.setBackground(roundRect(PANEL, BORDER, dp(12)));
        logCard.setPadding(dp(14), dp(8), dp(14), dp(8));

        TextView lblLog = makeText("최근 동작 로그 (/data/local/tmp/auto-pass.log)", 11.5f, MUTED, true);
        logCard.addView(lblLog);

        logScroll = new ScrollView(this);
        logScroll.setBackground(roundRect(BG, BORDER, dp(7)));
        logScroll.setPadding(dp(9), dp(6), dp(9), dp(6));
        tvLogBody = new TextView(this);
        tvLogBody.setText("로그 불러오는 중...");
        tvLogBody.setTextColor(MUTED);
        tvLogBody.setTextSize(10.5f);
        tvLogBody.setTypeface(Typeface.MONOSPACE);
        logScroll.addView(tvLogBody);

        LinearLayout.LayoutParams lsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        lsLp.topMargin = dp(5);
        logCard.addView(logScroll, lsLp);

        col.addView(logCard, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return col;
    }

    // ---- Daemon IPC ----

    private void refreshFromDaemon(final boolean includeLog) {
        if (pollBusy) return;
        pollBusy = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final String statusResp = DaemonClient.request("STATUS", 1500);
                    final String logResp = includeLog ? DaemonClient.request("LOG", 1500) : null;
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!alive) return;
                            applyStatus(statusResp);
                            if (includeLog) applyLog(logResp);
                        }
                    });
                } finally {
                    pollBusy = false;
                }
            }
        }, "auto-pass-poll").start();
    }

    private void sendSet(final String key, final String value) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                DaemonClient.request("SET|" + key + "|" + value, 1500);
                final String statusResp = DaemonClient.request("STATUS", 1500);
                final String logResp = DaemonClient.request("LOG", 1500);
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!alive) return;
                        applyStatus(statusResp);
                        applyLog(logResp);
                    }
                });
            }
        }, "auto-pass-set").start();
    }

    private void sendTrigger() {
        tvStateDetail.setText("수동 확인 요청 전송 중...");
        new Thread(new Runnable() {
            @Override
            public void run() {
                DaemonClient.request("TRIGGER|ui", 1500);
                try {
                    Thread.sleep(450L);
                } catch (InterruptedException ignored) {
                }
                final String statusResp = DaemonClient.request("STATUS", 1500);
                final String logResp = DaemonClient.request("LOG", 1500);
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!alive) return;
                        applyStatus(statusResp);
                        applyLog(logResp);
                    }
                });
            }
        }, "auto-pass-trigger").start();
    }

    private void applyStatus(String resp) {
        if (resp == null || !resp.startsWith("OK ")) {
            tvConnBadge.setText("데몬 미연결");
            tvConnBadge.setTextColor(RED);
            tvStateBig.setText("데몬 대기 중");
            tvStateBig.setTextColor(AMBER);
            tvStateDetail.setText("재부팅 또는 NEMESIS에서 Auto Pass 확인");
            return;
        }
        try {
            JSONObject o = new JSONObject(resp.substring(3));
            curEnabled = o.optBoolean("enabled", true);
            curDelayMs = o.optLong("delay_ms", 1500L);
            curHideMode = o.optString("hide_mode", "hide_first");
            curWaitCamera = o.optBoolean("wait_camera", true);
            refreshControls();

            tvConnBadge.setText("데몬 연결됨 (fd=" + o.optInt("fd", -1) + ")");
            tvConnBadge.setTextColor(GREEN);

            String st = o.optString("state", "IDLE");
            tvStateBig.setText(translateState(st));
            tvStateBig.setTextColor(stateColor(st));

            int passes = o.optInt("total_passes", 0);
            String lastTime = o.optString("last_pass_time", "-");
            tvStateDetail.setText("누적 통과 " + passes + "회 (" + lastTime + ")");

            String agreed = o.optString("user_agreed", "unknown");
            tvAgreeVal.setText(agreed);
            tvAgreeVal.setTextColor("true".equals(agreed) ? GREEN : ("false".equals(agreed) ? AMBER : MUTED));

            boolean cam = o.optBoolean("camera_active", false);
            tvCamVal.setText((cam ? "활성 (대기)" : "미활성") + " [" + o.optString("camera_detail", "-") + "]");
            tvCamVal.setTextColor(cam ? AMBER : GREEN);

            boolean pwrOff = o.optBoolean("power_off", false);
            boolean scrOn = o.optBoolean("screen_on", true);
            tvPwrVal.setText("전원 " + (pwrOff ? "OFF" : "ON") + " · 화면 " + (scrOn ? "ON" : "OFF"));

            tvPropVal.setText("boot=" + o.optString("prop_boot_completed", "-")
                    + " en=" + o.optString("prop_enabled_screen", "-")
                    + " show=" + o.optString("prop_show_screen", "-"));

            tvCapVal.setText(o.optString("capabilities", "-"));
            tvActionVal.setText(o.optString("last_action", "-"));
        } catch (Throwable t) {
            tvStateDetail.setText("파싱 오류: " + t.getMessage());
        }
    }

    private void applyLog(String resp) {
        if (resp == null || !resp.startsWith("OK ")) return;
        String text = DaemonClient.unescapeLog(resp.substring(3));
        tvLogBody.setText(text.isEmpty() ? "(로그 없음)" : text);
        logScroll.post(new Runnable() {
            @Override
            public void run() {
                logScroll.fullScroll(View.FOCUS_DOWN);
            }
        });
    }

    private void refreshControls() {
        btnMaster.setText(curEnabled ? "자동 통과 ON" : "자동 통과 OFF");
        btnMaster.setBackground(roundRect(curEnabled ? GREEN_FILL : RED_FILL, curEnabled ? GREEN : RED, dp(8)));

        btnWaitCam.setText(curWaitCamera ? "대기 ON" : "대기 OFF");
        btnWaitCam.setBackground(roundRect(curWaitCamera ? GREEN_FILL : BG, curWaitCamera ? GREEN : BORDER, dp(8)));
        btnWaitCam.setTextColor(curWaitCamera ? TEXT : MUTED);

        for (int i = 0; i < DELAY_VALUES.length; i++) {
            boolean sel = (DELAY_VALUES[i] == curDelayMs);
            delayBtns[i].setBackground(roundRect(sel ? ACCENT_FILL : BG, sel ? ACCENT : BORDER, dp(8)));
            delayBtns[i].setTextColor(sel ? TEXT : MUTED);
        }

        for (int i = 0; i < MODE_VALUES.length; i++) {
            boolean sel = MODE_VALUES[i].equals(curHideMode);
            modeBtns[i].setBackground(roundRect(sel ? ACCENT_FILL : BG, sel ? ACCENT : BORDER, dp(8)));
            modeBtns[i].setTextColor(sel ? TEXT : MUTED);
        }
    }

    private static String translateState(String st) {
        if ("DONE".equals(st)) return "동의 통과 완료";
        if ("DELAYING".equals(st)) return "대기 카운트 중";
        if ("WAIT_CAMERA_CLEAR".equals(st)) return "후방카메라 대기";
        if ("ATTEMPTING".equals(st)) return "자동 통과 호출 중";
        if ("VERIFYING".equals(st)) return "통과 결과 확인 중";
        if ("WAITING_READY".equals(st)) return "화면 준비 대기";
        if ("GAVE_UP".equals(st)) return "재시도 한도 도달";
        return "대기 / 꺼짐";
    }

    private static int stateColor(String st) {
        if ("DONE".equals(st)) return GREEN;
        if ("WAIT_CAMERA_CLEAR".equals(st) || "DELAYING".equals(st) || "VERIFYING".equals(st)) return AMBER;
        if ("GAVE_UP".equals(st)) return RED;
        return ACCENT;
    }

    // ---- View Helpers ----

    private TextView makeText(String text, float sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        tv.setIncludeFontPadding(false);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private Button makeButton(String text, float sp) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(TEXT);
        b.setTextSize(sp);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setAllCaps(false);
        b.setIncludeFontPadding(false);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(6), 0, dp(6), 0);
        return b;
    }

    private GradientDrawable roundRect(int fill, int stroke, int radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radiusPx);
        d.setStroke(dp(1), stroke);
        return d;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
