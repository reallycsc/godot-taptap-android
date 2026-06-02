package com.godot.game;

import android.app.Application;
import android.util.Log;

import com.tapsdk.tapad.TapAdConfig;
import com.tapsdk.tapad.TapAdCustomController;
import com.tapsdk.tapad.TapAdSdk;

public class AdApplication extends Application {

    private static final String TAG = "AdApplication";

    private static long MEDIA_ID = 0L;
    private static String MEDIA_KEY = "";
    private static String MEDIA_NAME = "";
    private static String TAP_CLIENT_ID = "";

    public static void configure(long mediaId, String mediaKey, String mediaName, String tapClientId) {
        MEDIA_ID = mediaId;
        MEDIA_KEY = mediaKey;
        MEDIA_NAME = mediaName;
        TAP_CLIENT_ID = tapClientId;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        if (MEDIA_ID != 0L && !MEDIA_KEY.isEmpty()) {
            initAdSdk();
        }
    }

    private void initAdSdk() {
        try {
            TapAdConfig config = new TapAdConfig.Builder()
                    .withMediaId(MEDIA_ID)
                    .withMediaName(MEDIA_NAME)
                    .withMediaKey(MEDIA_KEY)
                    .withTapClientId(TAP_CLIENT_ID)
                    .enableDebug(false)
                    .shakeEnabled(false)
                    .withCustomController(new TapAdCustomController() {
                        @Override public boolean isCanUseLocation() { return true; }
                        @Override public boolean isCanUsePhoneState() { return true; }
                        @Override public boolean isCanUseWifiState() { return true; }
                        @Override public boolean isCanUseWriteExternal() { return true; }
                        @Override public boolean alist() { return true; }
                        @Override public boolean isCanUseAndroidId() { return true; }
                    })
                    .build();
            TapAdSdk.init(this, config);
            Log.e(TAG, "Ad SDK initialized in Application.onCreate");
        } catch (Exception e) {
            Log.e(TAG, "Ad SDK init failed in Application.onCreate: " + e.getMessage());
        }
    }
}
