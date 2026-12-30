package cc.jaxy.oos.phone;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.telecom.Call;
import android.telephony.ServiceState;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;
import java.lang.reflect.Method;
import java.util.List;

final class CallNetwork {
    static final String ACTION_IMS_STATE_CHANGED = "cc.jaxy.oos.ims.STATE_CHANGED";

    private static final String EXTRA_CALL_RAT_TYPE = "CallRadioTech";
    private static final String EXTRA_CALL_RAT_TYPE_ALT = "callRadioTech";
    private static final String EXTRA_CALL_NETWORK_TYPE = "android.telecom.extra.CALL_NETWORK_TYPE";
    private static final String EXTRA_CALL_TECHNOLOGY_TYPE = "android.telecom.extra.CALL_TECHNOLOGY_TYPE";

    // ServiceState.RIL_RADIO_TECHNOLOGY_*
    private static final int RIL_RAT_LTE = 14;
    private static final int RIL_RAT_IWLAN = 18;
    private static final int RIL_RAT_LTE_CA = 19;
    private static final int RIL_RAT_NR = 20;

    // PhoneConstants.PHONE_TYPE_*
    private static final int PHONE_TYPE_GSM = 1;
    private static final int PHONE_TYPE_CDMA = 2;
    private static final int PHONE_TYPE_SIP = 3;
    private static final int PHONE_TYPE_IMS = 5;

    // TelephonyManager.NETWORK_TYPE_*
    private static final int NET_LTE_CA = 19;
    private static final int NET_NR = 20;

    static final class Badge {
        final String label;
        final boolean ims;
        final boolean wifi;
        final boolean hd;

        Badge(String label, boolean ims, boolean wifi, boolean hd) {
            this.label = label == null ? "" : label;
            this.ims = ims;
            this.wifi = wifi;
            this.hd = hd;
        }

        boolean isEmpty() {
            return label.isEmpty() && !hd;
        }
    }

    static final Badge EMPTY = new Badge("", false, false, false);

    private CallNetwork() { }

    static Badge forCall(Context context, Call call) {
        if (call == null) return EMPTY;
        Call.Details details = call.getDetails();
        if (details == null) return EMPTY;

        boolean hd = details.hasProperty(Call.Details.PROPERTY_HIGH_DEF_AUDIO);
        if (details.hasProperty(Call.Details.PROPERTY_WIFI)) {
            return new Badge("VoWiFi", true, true, hd);
        }

        Bundle extras = details.getExtras();
        if (extras != null) {
            // 1. IMS CallRadioTech extra (RIL_RADIO_TECHNOLOGY_* as String)
            int rilRat = parseIntExtra(extras, EXTRA_CALL_RAT_TYPE);
            if (rilRat <= 0) rilRat = parseIntExtra(extras, EXTRA_CALL_RAT_TYPE_ALT);
            if (rilRat > 0) {
                Badge b = badgeFromRilRat(rilRat, hd);
                if (!b.label.isEmpty()) return b;
            }

            // 2. Android 10+ Telecom CALL_NETWORK_TYPE extra (TelephonyManager.NETWORK_TYPE_*)
            int callNetType = extras.getInt(EXTRA_CALL_NETWORK_TYPE, TelephonyManager.NETWORK_TYPE_UNKNOWN);
            if (callNetType != TelephonyManager.NETWORK_TYPE_UNKNOWN) {
                Badge b = badgeFromNetworkType(callNetType, true, hd);
                if (!b.label.isEmpty()) return b;
            }

            // 3. TelephonyConnection CALL_TECHNOLOGY_TYPE extra (PHONE_TYPE_IMS / GSM / CDMA / SIP)
            int phoneType = extras.getInt(EXTRA_CALL_TECHNOLOGY_TYPE, 0);
            if (phoneType == PHONE_TYPE_IMS) {
                int voiceNet = readVoiceNetworkType(context);
                if (voiceNet == TelephonyManager.NETWORK_TYPE_IWLAN) {
                    return new Badge("VoWiFi", true, true, hd);
                }
                if (voiceNet == NET_NR) {
                    return new Badge("VoNR", true, false, hd);
                }
                return new Badge("VoLTE", true, false, hd);
            }
            if (phoneType == PHONE_TYPE_SIP) {
                return new Badge("SIP", true, false, hd);
            }
            if (phoneType == PHONE_TYPE_GSM || phoneType == PHONE_TYPE_CDMA) {
                Badge cs = badgeFromNetworkType(readVoiceNetworkType(context), false, hd);
                if (!cs.label.isEmpty()) return cs;
            }
        }

        // 4. Fallback: inspect current voice network type on active subscription
        int voiceNet = readVoiceNetworkType(context);
        if (voiceNet != TelephonyManager.NETWORK_TYPE_UNKNOWN) {
            Badge b = badgeFromNetworkType(voiceNet, hd || isImsVoiceRegistered(context), hd);
            if (!b.label.isEmpty()) return b;
        }
        return hd ? new Badge("", false, false, true) : EMPTY;
    }

    static Badge forIdle(Context context) {
        if (context == null) return EMPTY;
        ActiveSub active = resolveActiveSub(context);
        if (active == null) return EMPTY;

        // 1. Live IMS voice state published per-slot (works accurately on DSDS Slot 1 too)
        String imsProp = getSystemProperty("gsm.ims.voice." + active.slotIndex);
        if ("vowifi".equalsIgnoreCase(imsProp)) {
            return new Badge("VoWiFi", true, true, false);
        }
        if ("vonr".equalsIgnoreCase(imsProp)) {
            return new Badge("VoNR", true, false, false);
        }
        if ("volte".equalsIgnoreCase(imsProp)) {
            return new Badge("VoLTE", true, false, false);
        }

        // 2. Standard Android TelephonyManager IMS getters (single-SIM / slot 0 / API 29+)
        TelephonyManager subTm = active.telephony;
        if (subTm != null) {
            if (invokeBoolean(subTm, "isWifiCallingAvailable")) {
                return new Badge("VoWiFi", true, true, false);
            }
            if ((active.slotIndex == 0 || Build.VERSION.SDK_INT >= 29)
                    && invokeBoolean(subTm, "isVolteAvailable")) {
                int voiceNet = safeVoiceNetworkType(subTm);
                if (voiceNet == NET_NR) return new Badge("VoNR", true, false, false);
                return new Badge("VoLTE", true, false, false);
            }

            // 3. Fallback to CS voice network type when registered in service
            try {
                ServiceState ss = subTm.getServiceState();
                if (ss != null && ss.getState() == ServiceState.STATE_IN_SERVICE) {
                    int voiceNet = safeVoiceNetworkType(subTm);
                    if (voiceNet == TelephonyManager.NETWORK_TYPE_IWLAN) {
                        return new Badge("VoWiFi", true, true, false);
                    }
                    // On CS networks (3G/2G) display 3G/2G; on LTE without IMS registered, stay quiet
                    // so the user isn't misled into thinking VoLTE is active.
                    return badgeFromNetworkType(voiceNet, false, false);
                }
            } catch (Throwable ignored) { }
        }
        return EMPTY;
    }

    static String summary(Badge badge) {
        if (badge == null || badge.isEmpty()) return "";
        if (!badge.label.isEmpty() && badge.hd) return badge.label + " · HD";
        if (!badge.label.isEmpty()) return badge.label;
        return badge.hd ? "HD" : "";
    }

    static void apply(Context context, TextView techView, TextView hdView, Badge badge) {
        if (badge == null) badge = EMPTY;
        float density = context.getResources().getDisplayMetrics().density;
        int stroke = Math.max(1, Math.round(density));
        float radius = 4f * density;

        if (techView != null) {
            if (badge.label.isEmpty()) {
                techView.setVisibility(View.GONE);
            } else {
                techView.setText(badge.label);
                GradientDrawable bg = new GradientDrawable();
                bg.setShape(GradientDrawable.RECTANGLE);
                bg.setCornerRadius(radius);
                if (badge.wifi) {
                    bg.setColor(0xFF143322);
                    bg.setStroke(stroke, context.getColor(cc.jaxy.oos.common.R.color.keypad_call));
                    techView.setTextColor(context.getColor(cc.jaxy.oos.common.R.color.keypad_call));
                } else if (badge.ims) {
                    bg.setColor(context.getColor(cc.jaxy.oos.common.R.color.keypad_accent_soft));
                    bg.setStroke(stroke, context.getColor(cc.jaxy.oos.common.R.color.keypad_accent_border));
                    techView.setTextColor(context.getColor(cc.jaxy.oos.common.R.color.keypad_accent_border));
                } else {
                    bg.setColor(context.getColor(cc.jaxy.oos.common.R.color.keypad_surface_alt));
                    bg.setStroke(stroke, context.getColor(cc.jaxy.oos.common.R.color.keypad_border));
                    techView.setTextColor(context.getColor(cc.jaxy.oos.common.R.color.keypad_secondary));
                }
                techView.setBackground(bg);
                techView.setVisibility(View.VISIBLE);
            }
        }

        if (hdView != null) {
            if (!badge.hd) {
                hdView.setVisibility(View.GONE);
            } else {
                hdView.setText("HD");
                GradientDrawable bg = new GradientDrawable();
                bg.setShape(GradientDrawable.RECTANGLE);
                bg.setCornerRadius(radius);
                bg.setColor(context.getColor(cc.jaxy.oos.common.R.color.keypad_surface));
                bg.setStroke(stroke, context.getColor(cc.jaxy.oos.common.R.color.keypad_muted));
                hdView.setTextColor(context.getColor(cc.jaxy.oos.common.R.color.keypad_primary));
                hdView.setBackground(bg);
                hdView.setVisibility(View.VISIBLE);
            }
        }
    }

    static TelephonyManager getActiveTelephony(Context context) {
        ActiveSub active = resolveActiveSub(context);
        return active != null ? active.telephony : null;
    }

    private static Badge badgeFromRilRat(int rat, boolean hd) {
        switch (rat) {
            case RIL_RAT_IWLAN:
                return new Badge("VoWiFi", true, true, hd);
            case RIL_RAT_NR:
                return new Badge("VoNR", true, false, hd);
            case RIL_RAT_LTE:
            case RIL_RAT_LTE_CA:
                return new Badge("VoLTE", true, false, hd);
            case 3:  // UMTS
            case 7:  // EVDO_0
            case 8:  // EVDO_A
            case 9:  // HSDPA
            case 10: // HSUPA
            case 11: // HSPA
            case 12: // EVDO_B
            case 13: // EHRPD
            case 15: // HSPAP
            case 17: // TD_SCDMA
                return new Badge("3G", false, false, hd);
            case 1:  // GPRS
            case 2:  // EDGE
            case 4:  // IS95A
            case 5:  // IS95B
            case 6:  // 1xRTT
            case 16: // GSM
                return new Badge("2G", false, false, hd);
            default:
                return EMPTY;
        }
    }

    private static Badge badgeFromNetworkType(int networkType, boolean allowLteAsVolte, boolean hd) {
        switch (networkType) {
            case TelephonyManager.NETWORK_TYPE_IWLAN:
                return new Badge("VoWiFi", true, true, hd);
            case NET_NR:
                return allowLteAsVolte ? new Badge("VoNR", true, false, hd) : new Badge("5G", false, false, hd);
            case TelephonyManager.NETWORK_TYPE_LTE:
            case NET_LTE_CA:
                return allowLteAsVolte ? new Badge("VoLTE", true, false, hd) : EMPTY;
            case TelephonyManager.NETWORK_TYPE_UMTS:
            case TelephonyManager.NETWORK_TYPE_EVDO_0:
            case TelephonyManager.NETWORK_TYPE_EVDO_A:
            case TelephonyManager.NETWORK_TYPE_HSDPA:
            case TelephonyManager.NETWORK_TYPE_HSUPA:
            case TelephonyManager.NETWORK_TYPE_HSPA:
            case TelephonyManager.NETWORK_TYPE_EVDO_B:
            case TelephonyManager.NETWORK_TYPE_EHRPD:
            case TelephonyManager.NETWORK_TYPE_HSPAP:
            case TelephonyManager.NETWORK_TYPE_TD_SCDMA:
                return new Badge("3G", false, false, hd);
            case TelephonyManager.NETWORK_TYPE_GPRS:
            case TelephonyManager.NETWORK_TYPE_EDGE:
            case TelephonyManager.NETWORK_TYPE_CDMA:
            case TelephonyManager.NETWORK_TYPE_1xRTT:
            case TelephonyManager.NETWORK_TYPE_IDEN:
            case TelephonyManager.NETWORK_TYPE_GSM:
                return new Badge("2G", false, false, hd);
            default:
                return EMPTY;
        }
    }

    private static boolean isImsVoiceRegistered(Context context) {
        ActiveSub active = resolveActiveSub(context);
        if (active == null) return false;
        if (!TextUtils.isEmpty(getSystemProperty("gsm.ims.voice." + active.slotIndex))) return true;
        return active.telephony != null && (invokeBoolean(active.telephony, "isWifiCallingAvailable")
                || ((active.slotIndex == 0 || Build.VERSION.SDK_INT >= 29)
                && invokeBoolean(active.telephony, "isVolteAvailable")));
    }

    private static int readVoiceNetworkType(Context context) {
        ActiveSub active = resolveActiveSub(context);
        return active != null && active.telephony != null
                ? safeVoiceNetworkType(active.telephony)
                : TelephonyManager.NETWORK_TYPE_UNKNOWN;
    }

    private static int safeVoiceNetworkType(TelephonyManager tm) {
        try {
            return tm.getVoiceNetworkType();
        } catch (RuntimeException ignored) {
            return TelephonyManager.NETWORK_TYPE_UNKNOWN;
        }
    }

    private static int parseIntExtra(Bundle extras, String key) {
        Object val = extras.get(key);
        if (val instanceof Integer) return (Integer) val;
        if (val instanceof String) {
            try { return Integer.parseInt(((String) val).trim()); } catch (NumberFormatException ignored) { }
        }
        return -1;
    }

    private static boolean invokeBoolean(Object target, String methodName) {
        try {
            Method m = target.getClass().getMethod(methodName);
            Object r = m.invoke(target);
            return Boolean.TRUE.equals(r);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String getSystemProperty(String key) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Method get = sp.getMethod("get", String.class, String.class);
            Object val = get.invoke(null, key, "");
            return val instanceof String ? ((String) val).trim() : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static final class ActiveSub {
        final int slotIndex;
        final TelephonyManager telephony;

        ActiveSub(int slotIndex, TelephonyManager telephony) {
            this.slotIndex = slotIndex;
            this.telephony = telephony;
        }
    }

    private static ActiveSub resolveActiveSub(Context context) {
        TelephonyManager tm = context.getSystemService(TelephonyManager.class);
        if (tm == null) return null;
        SubscriptionManager sm = context.getSystemService(SubscriptionManager.class);
        if (sm == null) return new ActiveSub(0, tm);
        List<SubscriptionInfo> list = null;
        try {
            list = sm.getActiveSubscriptionInfoList();
        } catch (SecurityException ignored) { }
        if (list == null || list.isEmpty()) return null;

        int preferredSub = SubscriptionManager.getDefaultVoiceSubscriptionId();
        if (!SubscriptionManager.isValidSubscriptionId(preferredSub)) {
            preferredSub = SubscriptionManager.getDefaultDataSubscriptionId();
        }
        SubscriptionInfo chosen = list.get(0);
        for (SubscriptionInfo info : list) {
            if (info.getSubscriptionId() == preferredSub) {
                chosen = info;
                break;
            }
        }
        TelephonyManager subTm = tm;
        try {
            subTm = tm.createForSubscriptionId(chosen.getSubscriptionId());
        } catch (Throwable ignored) { }
        return new ActiveSub(chosen.getSimSlotIndex(), subTm);
    }
}
