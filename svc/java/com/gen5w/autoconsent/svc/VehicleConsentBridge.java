package com.gen5w.autoconsent.svc;

import android.os.IBinder;
import android.os.Parcel;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reflection-based Binder bridge to official Hyundai/Kia/Genesis Gen5W services (v1.1.0).
 *
 * Uses runtime Stub.asInterface + Method resolution (with dynamic Stub.TRANSACTION_* fallback)
 * so AIDL transaction codes are never hardcoded across different models or firmware builds.
 *
 * Official APIs:
 *  - com.hkmc.factory (com.hkmc.factory.IMicomFactoryService):
 *      void hideConsentScreen()  [Primary — broadcasts HIDE_CONSENT_SCREEN -> ConsentScreen.confirm()]
 *  - com.hkmc.micom.mode (com.hkmc.mode.IModeManager):
 *      boolean isUserClickedAgree()
 *      void agreeUserLicense()   [Fallback / optional]
 *      boolean isRearViewOn()
 *      boolean isScreenOn()
 *  - com.hkmc.micom.pgs (com.hkmc.pgs.IPgsService):
 *      boolean isReverseStatus()
 *      boolean isDrivingRearViewOn()
 *      (NEVER calls isFrontViewOn(), which maps to isNeedToCameraOff() on Gen5W!)
 *  - com.hkmc.micom.power (com.hkmc.power.IMicomPowerService):
 *      boolean isPowerOff()
 */
final class VehicleConsentBridge {
    static final String SVC_MODE = "com.hkmc.micom.mode";
    static final String IFACE_MODE = "com.hkmc.mode.IModeManager";

    static final String SVC_FACTORY = "com.hkmc.factory";
    static final String IFACE_FACTORY = "com.hkmc.factory.IMicomFactoryService";

    static final String SVC_PGS = "com.hkmc.micom.pgs";
    static final String IFACE_PGS = "com.hkmc.pgs.IPgsService";

    static final String SVC_POWER = "com.hkmc.micom.power";
    static final String IFACE_POWER = "com.hkmc.power.IMicomPowerService";

    static final String SVC_PROFILE = "com.hkmc.userprofile";
    static final String SVC_LOCK = "com.hkmc.lockscreen";

    private static final class ServiceHandle {
        final String serviceName;
        final String defaultIface;
        IBinder binder;
        String iface;
        Object proxy;
        final Map<String, Method> methods = new HashMap<String, Method>();
        final Map<String, Integer> txCodes = new HashMap<String, Integer>();

        ServiceHandle(String serviceName, String defaultIface) {
            this.serviceName = serviceName;
            this.defaultIface = defaultIface;
        }

        void clear() {
            binder = null;
            proxy = null;
            methods.clear();
            txCodes.clear();
        }
    }

    private final Map<String, ServiceHandle> handles = new HashMap<String, ServiceHandle>();
    private boolean hasAgreeQuery = false;
    private boolean hasAgreeCall = false;
    private boolean hasHideCall = false;
    private boolean hasRearViewQuery = false;
    private boolean hasScreenOnQuery = false;
    private boolean hasPgsReverse = false;
    private boolean hasPgsDrivingRear = false;
    private boolean hasPowerOff = false;
    private boolean hasProfileService = false;
    private boolean hasLockService = false;

    volatile String lastCameraDetail = "-";

    VehicleConsentBridge() {
        handles.put(SVC_MODE, new ServiceHandle(SVC_MODE, IFACE_MODE));
        handles.put(SVC_FACTORY, new ServiceHandle(SVC_FACTORY, IFACE_FACTORY));
        handles.put(SVC_PGS, new ServiceHandle(SVC_PGS, IFACE_PGS));
        handles.put(SVC_POWER, new ServiceHandle(SVC_POWER, IFACE_POWER));
    }

    /** Discovers available HKMC services and methods; returns diagnostic log lines. */
    List<String> discover() {
        List<String> lines = new ArrayList<String>();
        hasHideCall = probeMethod(SVC_FACTORY, "hideConsentScreen");
        hasAgreeQuery = probeMethod(SVC_MODE, "isUserClickedAgree");
        hasAgreeCall = probeMethod(SVC_MODE, "agreeUserLicense");
        hasRearViewQuery = probeMethod(SVC_MODE, "isRearViewOn");
        hasScreenOnQuery = probeMethod(SVC_MODE, "isScreenOn");
        hasPgsReverse = probeMethod(SVC_PGS, "isReverseStatus");
        hasPgsDrivingRear = probeMethod(SVC_PGS, "isDrivingRearViewOn");
        hasPowerOff = probeMethod(SVC_POWER, "isPowerOff");
        hasProfileService = getRawBinder(SVC_PROFILE) != null;
        hasLockService = getRawBinder(SVC_LOCK) != null;

        lines.add("discover factory[hideConsent=" + hasHideCall
                + "] mode[isAgree=" + hasAgreeQuery
                + ",agree=" + hasAgreeCall
                + ",rearView=" + hasRearViewQuery
                + ",screenOn=" + hasScreenOnQuery + "]");
        lines.add("discover guards[pgsRev=" + hasPgsReverse
                + ",pgsDrvRear=" + hasPgsDrivingRear
                + ",powerOff=" + hasPowerOff
                + ",profileSvc=" + hasProfileService
                + ",lockSvc=" + hasLockService + "]");
        return lines;
    }

    boolean isCoreReady() {
        return hasAgreeQuery && (hasHideCall || hasAgreeCall);
    }

    String capabilitySummary() {
        return "factory(" + (hasHideCall ? "H" : "-")
                + ") mode(" + (hasAgreeQuery ? "Q" : "-") + (hasAgreeCall ? "A" : "-")
                + ") cam(" + (hasRearViewQuery ? "R" : "-")
                + (hasPgsReverse ? "P" : "-")
                + (hasPgsDrivingRear ? "D" : "-") + ")";
    }

    boolean hasHideCall() {
        return hasHideCall;
    }

    // ---- Official Consent APIs ----

    /** Calls IModeManager.isUserClickedAgree(). Returns null if service unavailable. */
    Boolean isUserClickedAgree() {
        Boolean v = callBool(SVC_MODE, "isUserClickedAgree");
        if (v != null && !hasAgreeQuery) hasAgreeQuery = true;
        return v;
    }

    /** Calls IMicomFactoryService.hideConsentScreen(). Returns null on success or error string. */
    String hideConsentScreen() {
        String err = callVoid(SVC_FACTORY, "hideConsentScreen");
        if (err == null && !hasHideCall) hasHideCall = true;
        return err;
    }

    /** Calls IModeManager.agreeUserLicense(). Returns null on success or error string. */
    String agreeUserLicense() {
        String err = callVoid(SVC_MODE, "agreeUserLicense");
        if (err == null && !hasAgreeCall) hasAgreeCall = true;
        return err;
    }

    // ---- Vehicle State & Camera Guards ----

    boolean isPowerOff() {
        Boolean v = callBool(SVC_POWER, "isPowerOff");
        return Boolean.TRUE.equals(v);
    }

    boolean isScreenOn() {
        Boolean v = callBool(SVC_MODE, "isScreenOn");
        return v == null || v.booleanValue();
    }

    /**
     * Returns true if rear camera, AVM, Rear View Keep-On, or reverse gear is active.
     * Deliberately excludes IPgsService.isFrontViewOn() because on Gen5W it returns isNeedToCameraOff().
     */
    boolean isCameraOrReverseActive() {
        Boolean rearView = callBool(SVC_MODE, "isRearViewOn");
        Boolean pgsRev = callBool(SVC_PGS, "isReverseStatus");
        Boolean drvRear = callBool(SVC_PGS, "isDrivingRearViewOn");

        boolean active = Boolean.TRUE.equals(rearView)
                || Boolean.TRUE.equals(pgsRev)
                || Boolean.TRUE.equals(drvRear);

        lastCameraDetail = "rear=" + tri(rearView) + ",pgs=" + tri(pgsRev) + ",drv=" + tri(drvRear);
        return active;
    }

    // ---- System Properties ----

    static String getProp(String key) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Object v = sp.getMethod("get", String.class).invoke(null, key);
            return v == null ? "" : String.valueOf(v).trim();
        } catch (Throwable t) {
            return "";
        }
    }

    boolean isBootCompleted() {
        return "1".equals(getProp("sys.boot_completed"));
    }

    boolean isMicomReady() {
        String v = getProp("sys.micom_ready");
        return v.isEmpty() || "true".equalsIgnoreCase(v) || "1".equals(v);
    }

    boolean isEnabledScreen() {
        String v = getProp("sys.boot.enabled_screen");
        return "true".equalsIgnoreCase(v) || "1".equals(v);
    }

    // ---- Reflection / Binder Internals ----

    private boolean probeMethod(String svc, String methodName) {
        ServiceHandle h = ensureHandle(svc);
        if (h == null) return false;
        return resolveMethod(h, methodName) != null || resolveTxCode(h, methodName) > 0;
    }

    private Boolean callBool(String svc, String methodName) {
        ServiceHandle h = ensureHandle(svc);
        if (h == null) return null;
        Method m = resolveMethod(h, methodName);
        if (m != null && h.proxy != null) {
            try {
                Object r = m.invoke(h.proxy);
                if (r instanceof Boolean) return (Boolean) r;
                if (r instanceof Number) return Boolean.valueOf(((Number) r).intValue() != 0);
            } catch (Throwable t) {
                h.clear();
            }
        }
        int code = resolveTxCode(h, methodName);
        if (code <= 0) return null;
        Integer raw = transactReadInt(h, code);
        return raw == null ? null : Boolean.valueOf(raw.intValue() != 0);
    }

    private String callVoid(String svc, String methodName) {
        ServiceHandle h = ensureHandle(svc);
        if (h == null) return "service_unavailable:" + svc;
        Method m = resolveMethod(h, methodName);
        if (m != null && h.proxy != null) {
            try {
                m.invoke(h.proxy);
                return null;
            } catch (Throwable t) {
                h.clear();
                return "invoke_error:" + unwrap(t);
            }
        }
        int code = resolveTxCode(h, methodName);
        if (code <= 0) return "method_not_found:" + svc + "." + methodName;
        return transactVoid(h, code);
    }

    private ServiceHandle ensureHandle(String svc) {
        ServiceHandle h = handles.get(svc);
        if (h == null) return null;
        if (h.binder != null && h.binder.isBinderAlive()) {
            return h;
        }
        h.clear();
        IBinder b = getRawBinder(svc);
        if (b == null) return null;
        h.binder = b;
        try {
            String desc = b.getInterfaceDescriptor();
            h.iface = (desc != null && desc.length() > 0) ? desc : h.defaultIface;
        } catch (Throwable t) {
            h.iface = h.defaultIface;
        }
        try {
            Class<?> stub = Class.forName(h.iface + "$Stub");
            Method asInterface = stub.getMethod("asInterface", IBinder.class);
            h.proxy = asInterface.invoke(null, b);
        } catch (Throwable ignored) {
            h.proxy = null;
        }
        return h;
    }

    private Method resolveMethod(ServiceHandle h, String methodName) {
        if (h.methods.containsKey(methodName)) return h.methods.get(methodName);
        Method found = null;
        if (h.proxy != null) {
            try {
                found = h.proxy.getClass().getMethod(methodName);
                found.setAccessible(true);
            } catch (Throwable ignored) {
            }
        }
        if (found == null && h.iface != null) {
            try {
                Class<?> ic = Class.forName(h.iface);
                found = ic.getMethod(methodName);
                found.setAccessible(true);
            } catch (Throwable ignored) {
            }
        }
        h.methods.put(methodName, found);
        return found;
    }

    private int resolveTxCode(ServiceHandle h, String methodName) {
        Integer cached = h.txCodes.get(methodName);
        if (cached != null) return cached.intValue();
        int code = -1;
        if (h.iface != null) {
            try {
                Class<?> stub = Class.forName(h.iface + "$Stub");
                Field f = stub.getDeclaredField("TRANSACTION_" + methodName);
                f.setAccessible(true);
                code = f.getInt(null);
            } catch (Throwable ignored) {
            }
        }
        h.txCodes.put(methodName, Integer.valueOf(code));
        return code;
    }

    private Integer transactReadInt(ServiceHandle h, int code) {
        if (h.binder == null || h.iface == null) return null;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(h.iface);
            h.binder.transact(code, data, reply, 0);
            reply.readException();
            return Integer.valueOf(reply.readInt());
        } catch (Throwable t) {
            h.clear();
            return null;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private String transactVoid(ServiceHandle h, int code) {
        if (h.binder == null || h.iface == null) return "binder_null";
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(h.iface);
            h.binder.transact(code, data, reply, 0);
            reply.readException();
            return null;
        } catch (Throwable t) {
            h.clear();
            return "transact_error:" + unwrap(t);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static IBinder getRawBinder(String svc) {
        try {
            Object raw = Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class)
                    .invoke(null, svc);
            return raw instanceof IBinder ? (IBinder) raw : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String tri(Boolean b) {
        if (b == null) return "?";
        return b.booleanValue() ? "1" : "0";
    }

    private static String unwrap(Throwable t) {
        Throwable c = t;
        while (c.getCause() != null) c = c.getCause();
        return c.getClass().getSimpleName() + ":" + c.getMessage();
    }
}
