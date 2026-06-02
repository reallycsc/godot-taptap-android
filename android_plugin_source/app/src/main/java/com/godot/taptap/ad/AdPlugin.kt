package com.godot.taptap.ad

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.godotengine.godot.Godot
import org.godotengine.godot.plugin.GodotPlugin
import org.godotengine.godot.plugin.SignalInfo
import org.godotengine.godot.plugin.UsedByGodot

import com.tapsdk.tapad.TapAdConfig
import com.tapsdk.tapad.TapAdManager
import com.tapsdk.tapad.TapAdSdk
import com.tapsdk.tapad.TapAdNative
import com.tapsdk.tapad.AdRequest
import com.tapsdk.tapad.TapRewardVideoAd
import com.tapsdk.tapad.TapAdCustomController

class AdPlugin(godot: Godot) : GodotPlugin(godot) {

    companion object {
        private const val TAG = "AdPlugin"
    }

    private var adInitialized: Boolean = false
    private var rewardedAd: TapRewardVideoAd? = null
    private var adNative: TapAdNative? = null

    init {
        Log.e(TAG, "AdPlugin constructed")
    }

    override fun getPluginName(): String = "AdPlugin"

    override fun getPluginSignals(): MutableSet<SignalInfo> {
        return mutableSetOf(
            SignalInfo("on_ad_initialized", String::class.java),
            SignalInfo("on_rewarded_loaded"),
            SignalInfo("on_rewarded_cached"),
            SignalInfo("on_rewarded_load_failed", String::class.java),
            SignalInfo("on_rewarded_show"),
            SignalInfo("on_rewarded_complete", String::class.java),
            SignalInfo("on_rewarded_skipped"),
            SignalInfo("on_rewarded_close"),
            SignalInfo("on_rewarded_error", String::class.java)
        )
    }

    private var initRetryCount: Int = 0

    @UsedByGodot
    fun initAd(mediaId: String, mediaKey: String, mediaName: String, tapClientId: String) {
        log("initAd called: mediaId=$mediaId thread=${Thread.currentThread().name}")
        if (adInitialized) {
            log("Ad SDK already initialized")
            safeEmit("on_ad_initialized", "1")
            return
        }
        val activity = this.activity
        if (activity == null) {
            log("initAd failed: no activity, retrying on main thread in 2s")
            Handler(Looper.getMainLooper()).postDelayed({
                val act = this.activity
                if (act == null) {
                    log("initAd retry failed: still no activity")
                    safeEmit("on_ad_initialized", "0")
                } else {
                    initAdInternal(act, mediaId, mediaKey, mediaName, tapClientId)
                }
            }, 2000)
            return
        }
        if (Looper.myLooper() != Looper.getMainLooper()) {
            log("initAd: posting to main thread")
            Handler(Looper.getMainLooper()).post {
                initAdInternal(activity, mediaId, mediaKey, mediaName, tapClientId)
            }
            return
        }
        initAdInternal(activity, mediaId, mediaKey, mediaName, tapClientId)
    }

    private fun initAdInternal(activity: Activity, mediaId: String, mediaKey: String, mediaName: String, tapClientId: String) {
        log("initAdInternal: thread=${Thread.currentThread().name} retry=$initRetryCount")
        if (adInitialized) {
            log("Ad SDK already initialized (internal)")
            safeEmit("on_ad_initialized", "1")
            return
        }
        try {
            if (TapAdManager.get().tapAdConfig != null) {
                log("initAdInternal: SDK already initialized by Application, creating adNative")
                adInitialized = true
                adNative = TapAdManager.get().createAdNative(activity)
                safeEmit("on_ad_initialized", "1")
                return
            }
        } catch (e: Exception) {
            log("initAdInternal: TapAdManager.tapAdConfig check failed: ${e.message}")
        }
        val appContext = activity.applicationContext
        log("initAdInternal: activity=${activity.javaClass.simpleName} applicationContext=${appContext?.javaClass?.simpleName} app=${activity.application?.javaClass?.simpleName}")
        if (appContext == null) {
            initRetryCount++
            if (initRetryCount < 10) {
                log("initAdInternal: applicationContext is null, retrying in ${initRetryCount * 2}s")
                Handler(Looper.getMainLooper()).postDelayed({
                    initAdInternal(activity, mediaId, mediaKey, mediaName, tapClientId)
                }, (initRetryCount * 2000).toLong())
                return
            } else {
                log("initAdInternal: applicationContext still null after $initRetryCount retries, trying with activity")
            }
        }
        try {
            val mediaIdLong = mediaId.toLongOrNull() ?: run {
                log("initAd failed: invalid mediaId format")
                safeEmit("on_ad_initialized", "0")
                return
            }
            val context: Context = appContext ?: activity.application ?: activity
            log("initAdInternal: using context=${context.javaClass.simpleName} cacheDir=${context.cacheDir?.absolutePath}")
            fixSdkInternalContext(context)
            initTapCacheManager()
            val config = TapAdConfig.Builder()
                .withMediaId(mediaIdLong)
                .withMediaName(mediaName)
                .withMediaKey(mediaKey)
                .withTapClientId(tapClientId)
                .enableDebug(false)
                .shakeEnabled(false)
                .withCustomController(object : TapAdCustomController() {
                    override fun isCanUseLocation(): Boolean = true
                    override fun isCanUsePhoneState(): Boolean = true
                    override fun isCanUseWifiState(): Boolean = true
                    override fun isCanUseWriteExternal(): Boolean = true
                    override fun alist(): Boolean = true
                    override fun isCanUseAndroidId(): Boolean = true
                })
                .build()
            TapAdSdk.init(context, config)
            adInitialized = true
            adNative = TapAdManager.get().createAdNative(activity)
            log("Ad SDK initialized OK")
            safeEmit("on_ad_initialized", "1")
        } catch (e: Exception) {
            log("Ad SDK init failed: ${e.message}")
            e.printStackTrace()
            initRetryCount++
            if (initRetryCount < 10) {
                log("initAdInternal: retrying in ${initRetryCount * 2}s")
                Handler(Looper.getMainLooper()).postDelayed({
                    initAdInternal(activity, mediaId, mediaKey, mediaName, tapClientId)
                }, (initRetryCount * 2000).toLong())
            } else {
                safeEmit("on_ad_initialized", "0")
            }
        }
    }

    @UsedByGodot
    fun isAdInitialized(): Boolean = adInitialized

    @UsedByGodot
    fun requestAdPermissions() {
        val activity = this.activity ?: return
        try {
            TapAdManager.get().requestPermissionIfNecessary(activity, true)
            log("Ad permissions requested")
        } catch (e: Exception) {
            log("requestPermissionIfNecessary failed: ${e.message}")
        }
    }

    @UsedByGodot
    fun loadRewardedVideo(spaceId: String) {
        log("loadRewardedVideo called: spaceId=$spaceId thread=${Thread.currentThread().name}")
        val activity = this.activity
        val native = adNative
        if (activity == null || native == null) {
            log("loadRewardedVideo failed: SDK not initialized")
            safeEmit("on_rewarded_load_failed", "SDK not initialized")
            return
        }
        if (Looper.myLooper() != Looper.getMainLooper()) {
            log("loadRewardedVideo: posting to main thread")
            Handler(Looper.getMainLooper()).post {
                loadRewardedVideoInternal(native, activity, spaceId)
            }
            return
        }
        loadRewardedVideoInternal(native, activity, spaceId)
    }

    private fun loadRewardedVideoInternal(native: TapAdNative, activity: Activity, spaceId: String) {
        try {
            val spaceIdLong = spaceId.toLongOrNull() ?: run {
                log("loadRewardedVideo failed: invalid spaceId format")
                safeEmit("on_rewarded_load_failed", "invalid spaceId format")
                return
            }
            val adRequest = AdRequest.Builder()
                .withSpaceId(spaceIdLong)
                .build()
            native.loadRewardVideoAd(adRequest, object : TapAdNative.RewardVideoAdListener {
                override fun onRewardVideoAdLoad(ad: TapRewardVideoAd) {
                    rewardedAd = ad
                    log("Reward video ad loaded OK")
                    safeEmit("on_rewarded_loaded")
                }
                override fun onRewardVideoCached(ad: TapRewardVideoAd) {
                    log("Reward video ad cached")
                    safeEmit("on_rewarded_cached")
                }
                override fun onError(code: Int, msg: String?) {
                    log("Reward video ad load failed: code=$code msg=$msg")
                    safeEmit("on_rewarded_load_failed", "code=$code msg=$msg")
                }
            })
        } catch (e: Exception) {
            log("loadRewardedVideo exception: ${e.message}")
            safeEmit("on_rewarded_load_failed", e.message ?: "unknown error")
        }
    }

    @UsedByGodot
    fun isRewardedVideoLoaded(): Boolean = rewardedAd != null && rewardedAd!!.isValid

    @UsedByGodot
    fun showRewardedVideo() {
        log("showRewardedVideo called")
        val ad = rewardedAd
        if (ad == null || !ad.isValid) {
            log("showRewardedVideo failed: ad not loaded or expired")
            safeEmit("on_rewarded_error", "ad not loaded or expired")
            return
        }
        val activity = this.activity
        if (activity == null) {
            safeEmit("on_rewarded_error", "no activity")
            return
        }
        try {
            ad.setRewardAdInteractionListener(object : TapRewardVideoAd.RewardAdInteractionListener {
                override fun onAdShow(ad: TapRewardVideoAd) { log("Reward video ad shown"); safeEmit("on_rewarded_show") }
                override fun onAdClose(ad: TapRewardVideoAd) { log("Reward video ad closed"); safeEmit("on_rewarded_close"); this@AdPlugin.rewardedAd = null }
                override fun onVideoComplete(ad: TapRewardVideoAd) { log("Reward video ad video complete") }
                override fun onVideoError(ad: TapRewardVideoAd) { log("Reward video ad video error"); safeEmit("on_rewarded_error", "video playback error") }
                override fun onRewardVerify(ad: TapRewardVideoAd, verifyResult: Boolean, rewardAmount: Int, rewardName: String?, errorCode: Int, errorMsg: String?) {
                    if (verifyResult) { val reward = "${rewardName ?: "reward"}:$rewardAmount"; log("Reward verified: $reward"); safeEmit("on_rewarded_complete", reward) }
                    else { log("Reward verify failed: code=$errorCode msg=$errorMsg"); safeEmit("on_rewarded_error", "reward verify failed: code=$errorCode") }
                }
                override fun onSkippedVideo(ad: TapRewardVideoAd) { log("Reward video ad skipped"); safeEmit("on_rewarded_skipped") }
                override fun onAdClick(ad: TapRewardVideoAd) { log("Reward video ad clicked") }
                override fun onAdValidShow(ad: TapRewardVideoAd) { log("Reward video ad valid show") }
            })
            ad.showRewardVideoAd(activity)
        } catch (e: Exception) {
            log("showRewardedVideo exception: ${e.message}")
            safeEmit("on_rewarded_error", e.message ?: "unknown error")
        }
    }

    private fun log(msg: String) { Log.e(TAG, msg) }

    private fun initTapCacheManager() {
        try {
            val clazz = Class.forName("com.tapsdk.tapad.ll")
            val getInstance = clazz.getDeclaredMethod("a")
            val instance = getInstance.invoke(null)
            val initMethod = clazz.getDeclaredMethod("b")
            initMethod.invoke(instance)
            val dField = clazz.getDeclaredField("d")
            dField.isAccessible = true
            val initialized = dField.getBoolean(instance)
            log("initTapCacheManager: initialized=$initialized")
        } catch (e: Exception) {
            log("initTapCacheManager: failed - ${e.message}")
        }
    }

    private fun fixSdkInternalContext(context: Context) {
        try {
            val clazz = Class.forName("com.tapsdk.tapad.i1")
            val field = clazz.getDeclaredField("a")
            field.isAccessible = true
            val currentValue = field.get(null)
            if (currentValue == null) {
                val appContext = context.applicationContext ?: context
                field.set(null, appContext)
                log("fixSdkInternalContext: set i1.a to ${appContext.javaClass.simpleName}")
            } else {
                log("fixSdkInternalContext: i1.a already set to ${currentValue.javaClass.simpleName}")
            }
        } catch (e: Exception) {
            log("fixSdkInternalContext: failed - ${e.message}")
        }
    }

    private fun safeEmit(signalName: String, vararg args: Any?) {
        try {
            val activity = this.activity
            log("safeEmit: $signalName args=${args.toList()} activity=${activity != null}")
            if (activity != null) {
                Handler(Looper.getMainLooper()).post {
                    try {
                        emitSignal(signalName, *args)
                        log("safeEmit OK: $signalName")
                    } catch (e: Exception) {
                        Log.e(TAG, "safeEmit emitSignal error: ${e.message}")
                    }
                }
            } else {
                emitSignal(signalName, *args)
            }
        } catch (e: Exception) {
            Log.e(TAG, "safeEmit error: ${e.message}")
        }
    }
}
