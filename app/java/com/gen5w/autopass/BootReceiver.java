package com.gen5w.autopass;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

/**
 * Non-blocking receiver for BOOT_COMPLETED and HKMC ACTION_ACC_STATUS_CHANGED.
 *
 * CRITICAL: ACTION_ACC_STATUS_CHANGED is an Ordered Broadcast on Gen5W.
 * Never call goAsync() or sleep/retry inside onReceive() — doing so stalls the system
 * broadcast queue and delays ConsentScreen / HIDE_CONSENT_SCREEN delivery!
 * Instead, onReceive() fires a single 250ms best-effort wake on a background thread and
 * returns immediately (<1ms).
 */
public final class BootReceiver extends BroadcastReceiver {
    private static final String TAG = "AutoPass.boot";

    @Override
    public void onReceive(Context context, Intent intent) {
        final String action = intent == null ? "null" : String.valueOf(intent.getAction());
        final String extraTag = summarizeExtras(intent);
        Log.i(TAG, "onReceive action=" + action + (extraTag.isEmpty() ? "" : " " + extraTag));

        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                String shortAction = action;
                int dot = shortAction.lastIndexOf('.');
                if (dot >= 0 && dot + 1 < shortAction.length()) {
                    shortAction = shortAction.substring(dot + 1);
                }
                String payload = extraTag.isEmpty() ? shortAction : (shortAction + "(" + extraTag + ")");
                String resp = DaemonClient.request("WAKE|" + payload, 250);
                if (resp != null && resp.startsWith("OK")) {
                    Log.i(TAG, "daemon wake ack: " + resp);
                }
            }
        }, "auto-pass-wake");
        t.setDaemon(true);
        t.start();
    }

    private static String summarizeExtras(Intent intent) {
        if (intent == null) return "";
        Bundle b = intent.getExtras();
        if (b == null || b.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (String k : b.keySet()) {
            if (count >= 3) break;
            Object v = b.get(k);
            if (v == null) continue;
            if (sb.length() > 0) sb.append(',');
            String sk = k;
            int dot = sk.lastIndexOf('.');
            if (dot >= 0 && dot + 1 < sk.length()) sk = sk.substring(dot + 1);
            sb.append(sk).append('=').append(String.valueOf(v));
            count++;
        }
        return sb.toString();
    }
}
