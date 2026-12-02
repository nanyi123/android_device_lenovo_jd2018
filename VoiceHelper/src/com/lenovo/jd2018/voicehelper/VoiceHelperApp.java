package com.lenovo.jd2018.voicehelper;

import android.app.Application;
import android.content.Context;
import android.media.AudioManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.telephony.PreciseCallState;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyCallback;
import android.telephony.TelephonyManager;
import android.util.Log;
import android.util.SparseArray;
import android.util.SparseIntArray;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;

/**
 * Persistent device helper that notifies Qualcomm's multi_voice_session Audio HAL
 * of per-slot VSID (VoiceMMode1/VoiceMMode2) and call_state transitions.
 */
public class VoiceHelperApp extends Application {
    private static final String TAG = "Jd2018VoiceHelper";

    // Modem-assigned VSIDs on jd2018 (decimal for str_parms_get_int base-10 atoi)
    private static final int VSID_SLOT_0 = 297816064; // 0x11C05000 (VoiceMMode1)
    private static final int VSID_SLOT_1 = 299651072; // 0x11DC5000 (VoiceMMode2)

    // voice_extn call_state values
    private static final int HAL_CALL_INACTIVE = 1;
    private static final int HAL_CALL_ACTIVE = 2;
    private static final int HAL_CALL_HOLD = 3;

    private AudioManager mAudioManager;
    private SubscriptionManager mSubscriptionManager;
    private TelephonyManager mTelephonyManager;
    private Handler mHandler;
    private Executor mExecutor;

    private final SparseArray<SlotCallback> mCallbacks = new SparseArray<>();
    private final SparseIntArray mLastStates = new SparseIntArray();

    private final SubscriptionManager.OnSubscriptionsChangedListener mSubsListener =
            new SubscriptionManager.OnSubscriptionsChangedListener() {
                @Override
                public void onSubscriptionsChanged() {
                    refreshSubscriptions();
                }
            };

    @Override
    public void onCreate() {
        super.onCreate();
        mAudioManager = getSystemService(AudioManager.class);
        mSubscriptionManager = getSystemService(SubscriptionManager.class);
        mTelephonyManager = getSystemService(TelephonyManager.class);

        if (mAudioManager == null || mSubscriptionManager == null || mTelephonyManager == null) {
            Log.e(TAG, "Missing required system services");
            return;
        }

        HandlerThread thread = new HandlerThread(TAG);
        thread.start();
        mHandler = new Handler(thread.getLooper());
        mExecutor = mHandler::post;

        mSubscriptionManager.addOnSubscriptionsChangedListener(mExecutor, mSubsListener);
        mHandler.post(this::refreshSubscriptions);
        Log.i(TAG, "Started");
    }

    private void refreshSubscriptions() {
        List<SubscriptionInfo> activeSubs = mSubscriptionManager.getActiveSubscriptionInfoList();
        Set<Integer> activeSubIds = new HashSet<>();

        if (activeSubs != null) {
            for (SubscriptionInfo info : activeSubs) {
                int subId = info.getSubscriptionId();
                int slotIndex = info.getSimSlotIndex();
                if (slotIndex < 0 || slotIndex > 1) {
                    continue;
                }
                activeSubIds.add(subId);
                SlotCallback existing = mCallbacks.get(subId);
                if (existing != null && existing.slotIndex == slotIndex) {
                    continue;
                }
                if (existing != null) {
                    unregisterSlotCallback(subId, existing);
                }
                TelephonyManager subTm = mTelephonyManager.createForSubscriptionId(subId);
                SlotCallback cb = new SlotCallback(subId, slotIndex, subTm);
                try {
                    subTm.registerTelephonyCallback(mExecutor, cb);
                    mCallbacks.put(subId, cb);
                    Log.i(TAG, "Registered callback for slot=" + slotIndex + " subId=" + subId);
                } catch (SecurityException e) {
                    Log.e(TAG, "Failed to register callback for subId=" + subId, e);
                }
            }
        }

        for (int i = mCallbacks.size() - 1; i >= 0; i--) {
            int subId = mCallbacks.keyAt(i);
            if (!activeSubIds.contains(subId)) {
                SlotCallback cb = mCallbacks.valueAt(i);
                unregisterSlotCallback(subId, cb);
                mCallbacks.removeAt(i);
            }
        }
    }

    private void unregisterSlotCallback(int subId, SlotCallback cb) {
        try {
            cb.tm.unregisterTelephonyCallback(cb);
        } catch (Exception ignored) {
        }
        updateSlotState(cb.slotIndex, subId, HAL_CALL_INACTIVE);
    }

    private void updateSlotState(int slotIndex, int subId, int newState) {
        int prevState = mLastStates.get(slotIndex, HAL_CALL_INACTIVE);
        if (prevState == newState) {
            return;
        }
        mLastStates.put(slotIndex, newState);
        int vsid = (slotIndex == 0) ? VSID_SLOT_0 : VSID_SLOT_1;
        String params = "vsid=" + vsid + ";call_state=" + newState;
        mAudioManager.setParameters(params);
        Log.i(TAG, "slot=" + slotIndex + " subId=" + subId + " -> " + params);
    }

    private static int mapPreciseCallState(PreciseCallState state) {
        int fg = state.getForegroundCallState();
        int bg = state.getBackgroundCallState();
        if (fg == PreciseCallState.PRECISE_CALL_STATE_ACTIVE
                || fg == PreciseCallState.PRECISE_CALL_STATE_DIALING
                || fg == PreciseCallState.PRECISE_CALL_STATE_ALERTING) {
            return HAL_CALL_ACTIVE;
        }
        if (bg == PreciseCallState.PRECISE_CALL_STATE_HOLDING) {
            return HAL_CALL_HOLD;
        }
        return HAL_CALL_INACTIVE;
    }

    private final class SlotCallback extends TelephonyCallback
            implements TelephonyCallback.PreciseCallStateListener {
        final int subId;
        final int slotIndex;
        final TelephonyManager tm;

        SlotCallback(int subId, int slotIndex, TelephonyManager tm) {
            this.subId = subId;
            this.slotIndex = slotIndex;
            this.tm = tm;
        }

        @Override
        public void onPreciseCallStateChanged(PreciseCallState callState) {
            int halState = mapPreciseCallState(callState);
            updateSlotState(slotIndex, subId, halState);
        }
    }
}
