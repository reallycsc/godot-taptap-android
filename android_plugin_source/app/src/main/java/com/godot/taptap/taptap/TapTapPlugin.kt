package com.godot.taptap.taptap

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import android.os.Handler
import android.os.Looper
import org.godotengine.godot.Godot
import org.godotengine.godot.plugin.GodotPlugin
import org.godotengine.godot.plugin.SignalInfo
import org.godotengine.godot.plugin.UsedByGodot
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

import com.taptap.sdk.core.TapTapSdk
import com.taptap.sdk.core.TapTapSdkOptions
import com.taptap.sdk.core.TapTapRegion
import com.taptap.sdk.login.TapTapLogin
import com.taptap.sdk.login.TapTapAccount
import com.taptap.sdk.login.Scopes
import com.taptap.sdk.kit.internal.callback.TapTapCallback
import com.taptap.sdk.kit.internal.exception.TapTapException
import com.taptap.sdk.compliance.TapTapCompliance
import com.taptap.sdk.compliance.TapTapComplianceCallback
import com.taptap.sdk.compliance.constants.ComplianceMessage
import com.taptap.sdk.compliance.option.TapTapComplianceOptions
import com.taptap.sdk.cloudsave.TapTapCloudSave
import com.taptap.sdk.cloudsave.internal.TapCloudSaveRequestCallback
import com.taptap.sdk.cloudsave.internal.TapCloudSaveCallback
import com.taptap.sdk.cloudsave.ArchiveMetadata
import com.taptap.sdk.cloudsave.ArchiveData

import com.taptap.sdk.leaderboard.androidx.TapTapLeaderboard
import com.taptap.sdk.leaderboard.callback.TapTapLeaderboardCallback
import com.taptap.sdk.leaderboard.callback.ITapTapLeaderboardResponseCallback
import com.taptap.sdk.leaderboard.data.request.LeaderboardCollection
import com.taptap.sdk.leaderboard.data.request.SubmitScoresRequest
import com.taptap.sdk.leaderboard.data.response.LeaderboardScoresResponse
import com.taptap.sdk.leaderboard.data.response.UserScoreResponse
import com.taptap.sdk.leaderboard.data.response.SubmitScoresResponse
import com.taptap.sdk.leaderboard.data.response.common.Score

import com.taptap.sdk.relation.lite.TapTapRelationLite
import com.taptap.sdk.relation.lite.internal.TapTapRelationLiteCallback
import com.taptap.sdk.relation.lite.internal.TapTapRelationRequestCallback
import com.taptap.sdk.relation.lite.internal.model.RelationLiteUserItem

import com.taptap.sdk.achievement.TapTapAchievement
import com.taptap.sdk.achievement.options.TapTapAchievementOptions
import com.taptap.sdk.db.TapDB
import com.taptap.sdk.core.TapTapEvent
import com.taptap.sdk.initializer.api.option.TapTapSdkOptions as InitTapTapSdkOptions
import com.taptap.sdk.initializer.api.model.RegionType as InitRegionType
import com.taptap.sdk.initializer.api.model.Language as InitLanguage

class TapTapPlugin(godot: Godot) : GodotPlugin(godot) {

    companion object {
        private const val TAG = "TapTapPlugin"
        private const val REQUEST_CODE_PERMISSIONS = 1001
    }

    private var isInitialized = false
    private var complianceInitialized = false
    private var clientId: String = ""
    private val mainHandler = Handler(Looper.getMainLooper())
    private var defaultExceptionHandler: Thread.UncaughtExceptionHandler? = null
    private var logcatProcess: Process? = null
    private var currentArchiveId: String? = null
    private var permissionsCallback: ((Boolean) -> Unit)? = null

    // SDK 初始化状态：TapTapSdk.init() 必须在主线程且 Activity resumed 后调用。
    // 用 initRequested/activityResumed/initInProgress 控制初始化时机，避免过早调用导致卡死。
    private var initRequested = false
    private var activityResumed = false
    private var initInProgress = false
    private var pendingClientToken: String = ""

    override fun getPluginName(): String = "TapTapPlugin"

    override fun getPluginSignals(): MutableSet<SignalInfo> {
        return mutableSetOf(
            SignalInfo("on_sdk_init_result", Boolean::class.javaObjectType, String::class.java),
            SignalInfo("on_login_success", String::class.java),
            SignalInfo("on_login_failed", String::class.java),
            SignalInfo("on_login_canceled"),
            SignalInfo("on_logout_finished"),
            SignalInfo("on_anti_addiction_callback", String::class.java, String::class.java),
            SignalInfo("on_cloud_save_result", String::class.java, String::class.java),
            SignalInfo("on_cloud_save_list", String::class.java),
            SignalInfo("on_cloud_save_data", String::class.java),
            SignalInfo("on_leaderboard_result", String::class.java, String::class.java),
            SignalInfo("on_leaderboard_scores", String::class.java),
            SignalInfo("on_leaderboard_user_score", String::class.java),
            SignalInfo("on_friends_list", String::class.java),
            SignalInfo("on_permissions_result", String::class.java),
            SignalInfo("on_log", String::class.java),
        )
    }

    private fun safeEmit(signalName: String, vararg args: Any) {
        try {
            Log.i(TAG, "safeEmit: attempting to emit $signalName (args=${args.contentToString()})")
            if (Looper.myLooper() == Looper.getMainLooper()) {
                try {
                    emitSignal(signalName, *args)
                    Log.i(TAG, "safeEmit: emitted $signalName on main thread OK")
                } catch (e: Exception) {
                    Log.e(TAG, "emitSignal failed on main thread: $signalName", e)
                }
            } else {
                mainHandler.post {
                    try {
                        emitSignal(signalName, *args)
                        Log.i(TAG, "safeEmit: emitted $signalName via mainHandler OK")
                    } catch (e: Exception) {
                        Log.e(TAG, "emitSignal failed via mainHandler: $signalName", e)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "safeEmit failed: $signalName", e)
        }
    }

    private fun logAndEmit(message: String) {
        Log.i(TAG, message)
        writeLogFile(message)
        safeEmit("on_log", message)
    }

    // 把 Throwable 的完整堆栈转成字符串（用于诊断未被 Exception 捕获的 Error）
    private fun stackTraceToString(t: Throwable): String {
        val sw = StringWriter()
        t.printStackTrace(PrintWriter(sw))
        return sw.toString()
    }

    private fun getLogDir(): File? {
        val act = activity ?: return null
        val base = act.getExternalFilesDir(null) ?: return null
        val dir = File(base, "taptap_logs")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun writeLogFile(message: String) {
        try {
            val dir = getLogDir() ?: return
            val file = File(dir, "debug.log")
            val timestamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
            file.appendText("$timestamp $message\n")
        } catch (_: Exception) {}
    }

    private fun setupCrashHandler() {
        checkPreviousCrashLog()
        startLogcatCapture()
        defaultExceptionHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            val sw = StringWriter()
            sw.append("=== CRASH ===\n")
            sw.append("Thread: ${thread.name}\n")
            sw.append("Exception: ${throwable.javaClass.name}\n")
            sw.append("Message: ${throwable.message}\n")
            sw.append("Stack:\n")
            throwable.printStackTrace(PrintWriter(sw))
            var cause = throwable.cause
            while (cause != null) {
                sw.append("Caused by: ${cause.javaClass.name}: ${cause.message}\n")
                cause.printStackTrace(PrintWriter(sw))
                cause = cause.cause
            }
            val crashInfo = sw.toString()
            Log.e(TAG, crashInfo)
            try {
                val dir = getLogDir()
                if (dir != null) {
                    val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                    File(dir, "crash_$ts.log").writeText(crashInfo)
                }
            } catch (_: Exception) {}
            stopLogcatCapture()
            defaultExceptionHandler?.uncaughtException(thread, throwable)
        }
    }

    private fun startLogcatCapture() {
        try {
            val dir = getLogDir() ?: return
            val logFile = File(dir, "logcat.txt")
            if (logFile.exists()) logFile.delete()
            logcatProcess = Runtime.getRuntime().exec(
                arrayOf("logcat", "-v", "time", "*:V")
            )
            Thread {
                try {
                    val reader = BufferedReader(InputStreamReader(logcatProcess?.inputStream))
                    val writer = logFile.bufferedWriter()
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        writer.write(line)
                        writer.newLine()
                        writer.flush()
                    }
                    writer.close()
                } catch (_: Exception) {}
            }.start()
            logAndEmit("Logcat capture started")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start logcat capture", e)
        }
    }

    private fun stopLogcatCapture() {
        try {
            logcatProcess?.destroy()
            logcatProcess = null
        } catch (_: Exception) {}
    }

    private fun checkPreviousCrashLog() {
        try {
            val dir = getLogDir() ?: return
            val crashFiles = dir.listFiles { f -> f.name.startsWith("crash_") }
            if (crashFiles != null && crashFiles.isNotEmpty()) {
                for (f in crashFiles) {
                    logAndEmit("PREVIOUS CRASH FOUND: ${f.name}")
                    val content = f.readText().take(2000)
                    logAndEmit("Crash content: $content")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to check previous crash log", e)
        }
    }

    @UsedByGodot
    fun initSDK(clientId: String, clientToken: String, serverUrl: String) {
        logAndEmit("initSDK called (v4), setting up TapSDK...")
        this.clientId = clientId
        pendingClientToken = clientToken
        initRequested = true
        setupCrashHandler()
        // TapTapSdk.init() 必须在主线程、且 Activity 处于 resumed 状态时调用。
        // 不依赖 onMainResume() 的生命周期回调时序（该回调在 Godot 插件中触发时机不稳定），
        // 改为延迟到主线程尝试初始化；若 Activity 尚未就绪则通过重试等待就绪，
        // 从而避免“登录提示 SDK is still initializing 但永远不完成初始化”的问题。
        scheduleInitAttempt(0)
    }

    // 供 GDScript 轮询查询当前 SDK 初始化状态。作为 on_sdk_init_result 信号的兜底：
    // 若信号因时序等原因未被 GDScript 接收，仍可通过轮询此方法确认初始化已完成。
    @UsedByGodot
    fun isSdkInitialized(): Boolean {
        return isInitialized
    }

    // onMainResume 作为额外的初始化触发点保留：若此时 SDK 尚未初始化则补一次尝试。
    override fun onMainResume() {
        super.onMainResume()
        activityResumed = true
        if (initRequested && !isInitialized && !initInProgress) {
            logAndEmit("onMainResume: activity resumed, initializing SDK")
            scheduleInitAttempt(0)
        }
    }

    // 延迟到主线程执行初始化。若 Activity 尚未就绪（为 null），则每隔 300ms 重试一次，
    // 直到 Activity 可用或 SDK 已初始化。这样即使 onMainResume 未被调用也能完成初始化。
    private fun scheduleInitAttempt(delayMs: Long) {
        if (isInitialized || initInProgress) return
        mainHandler.postDelayed({
            if (isInitialized || initInProgress) return@postDelayed
            if (activity == null) {
                logAndEmit("scheduleInitAttempt: activity not ready yet, retrying in 300ms")
                scheduleInitAttempt(300)
                return@postDelayed
            }
            tryInitSdk()
        }, delayMs)
    }

    private fun tryInitSdk() {
        if (!initRequested || isInitialized || initInProgress) return
        val act = activity ?: run {
            logAndEmit("tryInitSdk: activity is null, cannot init")
            return
        }
        initInProgress = true
        logAndEmit("tryInitSdk: watchdog armed, then doInitSdk on main thread")
        // 先启动看门狗（后台线程），再在主线程同步调用 doInitSdk。
        // 注意顺序：必须先启动看门狗，否则若 doInitSdk 内部 TapTapSdk.init() 阻塞了主线程，
        // 后面的看门狗代码永远无法执行，就看不到卡住的位置。
        // 看门狗在 8s 后若仍未初始化，输出全线程堆栈，精确定位 init 卡在哪一步。
        Thread {
            try {
                Thread.sleep(8000)
                if (!isInitialized) {
                    Log.w(TAG, "init WATCHDOG triggered: isInitialized still false after init request")
                    writeLogFile("TapSDK v4 init WATCHDOG: isInitialized still false (init stuck on main thread)")
                    writeLogFile(dumpThreads())
                }
            } catch (_: InterruptedException) {}
        }.start()
        // TapTapSdk.init() 必须在 Android 主线程上执行。本方法（tryInitSdk）由
        // scheduleInitAttempt 的 mainHandler.postDelayed 触发，已在安卓主线程上运行，
        // 因此直接同步调用 doInitSdk 即可满足主线程要求。
        // 之前这里多包了一层 mainHandler.post { doInitSdk(...) }：当已处于主线程时，
        // 会向主线程 Handler 队列再入队一次，可能造成 init 回调/后续消息被主线程阻塞，
        // 表现为“TapTapSdk.init() 永不返回”。改为直接同步调用，避免重入卡死。
        doInitSdk(act, clientId, pendingClientToken)
    }

    // 输出所有线程的堆栈（用于诊断主线程/其他线程卡在哪个调用上）
    private fun dumpThreads(): String {
        val sb = StringBuilder("===== THREAD DUMP =====\n")
        try {
            val mainThread = Looper.getMainLooper().thread
            sb.append("Main thread: ${mainThread.name} (id=${mainThread.id})\n")
            for (e in mainThread.stackTrace) {
                sb.append("    at $e\n")
            }
            sb.append("---- all threads ----\n")
            val threads = Thread.getAllStackTraces()
            for ((thread, stack) in threads) {
                if (thread === mainThread) continue
                sb.append("Thread[${thread.name}] state=${thread.state}\n")
                for (e in stack.take(15)) {
                    sb.append("    at $e\n")
                }
            }
        } catch (e: Exception) {
            sb.append("dumpThreads error: ${e.message}\n")
        }
        return sb.toString()
    }

    private fun doInitSdk(activity: Activity, clientId: String, clientToken: String) {
        logAndEmit("doInitSdk: starting TapTapSdk.init() with clientId=$clientId")
        try {
            val sdkOptions = TapTapSdkOptions(
                clientId,
                clientToken,
                TapTapRegion.CN,
                "",
                true,
            )
            val complianceOptions = TapTapComplianceOptions(
                true,
                false,
            )
            val achievementOptions = TapTapAchievementOptions(true)
            TapTapSdk.init(activity, sdkOptions, complianceOptions, achievementOptions)
            // 关键诊断标记：若能打印此行，说明 TapTapSdk.init() 正常返回（未卡死）。
            logAndEmit("doInitSdk: TapTapSdk.init() returned")
            isInitialized = true
            // 初始化 TapDB 数据统计模块（v4 使用 Builder + initialize 模式）
            // 注意：TapDB.Builder 需要 com.taptap.sdk.initializer.api.option.TapTapSdkOptions
            // 而不是主 SDK 使用的 com.taptap.sdk.core.TapTapSdkOptions
            try {
                val gameVersion = try {
                    val pInfo = activity.packageManager.getPackageInfo(activity.packageName, 0)
                    pInfo.versionName ?: ""
                } catch (e: Exception) { "" }
                val dbSdkOptions = InitTapTapSdkOptions(
                    activity,                  // Context
                    clientId,                  // clientId
                    clientToken,               // clientToken
                    InitRegionType.CN,         // region
                    "",                        // channel
                    gameVersion,               // gameVersion
                    false,                     // autoIAPEventEnabled
                    false,                     // overrideBuiltInParameters
                    null,                      // properties
                    "",                        // oaidCert
                    true,                      // enableLog
                    InitLanguage.AUTO,         // preferredLanguage
                    false,                     // useAgeRange
                    false,                     // showSwitchAccount
                    true,                      // enableToast
                    false,                     // disableReflectionOAID
                    false,                     // disableAutoLogDeviceLogin
                    0,                         // screenOrientation
                    false                      // enableTapTapEvent
                )
                val dbBuilder = TapDB.Builder(dbSdkOptions)
                TapDB.initialize(dbBuilder)
                logAndEmit("TapDB initialized OK (version=$gameVersion)")
            } catch (t: Throwable) {
                Log.e(TAG, "TapDB init failed", t)
                logAndEmit("TapDB init FAILED: ${t.javaClass.name}: ${t.message}")
                logAndEmit("TapDB STACK: ${stackTraceToString(t).take(1500)}")
            }
            logAndEmit("TapSDK v4 initialized OK")
            safeEmit("on_sdk_init_result", true, "ok")
        } catch (t: Throwable) {
            // 必须捕获 Throwable（而非仅 Exception）：TapTapSdk.init() 内部可能在类加载/
            // 原生库加载阶段抛出 NoClassDefFoundError / UnsatisfiedLinkError 等 Error，
            // 这类错误若不被捕获会静默逃逸，导致 sdk 永远"未初始化"，登录无反应。
            Log.e(TAG, "Failed to initialize TapSDK v4", t)
            isInitialized = false
            val detail = stackTraceToString(t)
            logAndEmit("TapSDK v4 init FAILED: ${t.javaClass.name}: ${t.message}")
            logAndEmit("STACK: ${detail.take(2000)}")
            safeEmit("on_sdk_init_result", false, "${t.javaClass.name}: ${t.message}")
        }
    }

    @UsedByGodot
    fun initAntiAddiction(clientId: String) {
        logAndEmit("initAntiAddiction called (v4 compliance)")
        try {
            TapTapCompliance.registerComplianceCallback(
                object : TapTapComplianceCallback {
                    override fun onComplianceResult(code: Int, extra: Map<String, Any>?) {
                        val msg = extra?.entries?.joinToString("; ") { "${it.key}=${it.value}" } ?: ""
                        logAndEmit("Compliance callback: code=$code msg=$msg")
                        safeEmit("on_anti_addiction_callback", code.toString(), msg)
                    }
                }
            )
            complianceInitialized = true
            logAndEmit("TapTapCompliance registered OK")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register compliance callback", e)
            logAndEmit("Compliance register FAILED: ${e.javaClass.simpleName}: ${e.message}")
            safeEmit("on_anti_addiction_callback", "500", "compliance_init_failed")
        }
    }

    @UsedByGodot
    fun initUpdate(clientId: String, clientToken: String) {
        logAndEmit("initUpdate called (v4, using intent-based update)")
    }

    @UsedByGodot
    fun login() {
        if (!ensureInitialized("login")) return
        val activity = activity ?: return
        logAndEmit("login called, starting TapTap login...")
        try {
            val scopes = arrayOf(Scopes.SCOPE_PUBLIC_PROFILE, Scopes.SCOPE_USER_FRIENDS)
            TapTapLogin.loginWithScopes(
                activity,
                scopes,
                object : TapTapCallback<TapTapAccount> {
                    override fun onSuccess(account: TapTapAccount) {
                        try {
                            logAndEmit("Login success callback received")
                            val json = JSONObject().apply {
                                put("name", account.name ?: "")
                                put("avatar", account.avatar ?: "")
                                put("user_id", account.openId ?: "")
                                put("openid", account.openId ?: "")
                                put("unionid", account.unionId ?: "")
                            }
                            logAndEmit("Login data prepared, emitting on_login_success")
                            safeEmit("on_login_success", json.toString())
                        } catch (e: Exception) {
                            Log.e(TAG, "Error processing login result", e)
                            safeEmit("on_login_failed", "Parse error: ${e.message}")
                        }
                    }

                    override fun onCancel() {
                        logAndEmit("Login canceled")
                        safeEmit("on_login_canceled")
                    }

                    override fun onFail(exception: TapTapException) {
                        val msg = exception.message ?: "unknown"
                        Log.e(TAG, "Login error: $msg")
                        logAndEmit("Login FAILED: $msg")
                        safeEmit("on_login_failed", msg)
                    }
                }
            )
        } catch (e: Exception) {
            Log.e(TAG, "Login exception", e)
            safeEmit("on_login_failed", "Exception: ${e.message}")
        }
    }

    @UsedByGodot
    fun logout() {
        try {
            TapTapLogin.logout()
            currentArchiveId = null
            safeEmit("on_logout_finished")
            logAndEmit("Logout OK")
        } catch (e: Exception) {
            Log.e(TAG, "Logout error", e)
        }
    }

    @UsedByGodot
    fun checkAntiAddiction() {
        logAndEmit("checkAntiAddiction called, sdkInit=$isInitialized, complianceInit=$complianceInitialized")
        if (!isInitialized) {
            logAndEmit("TapSDK not initialized, emitting code=500")
            safeEmit("on_anti_addiction_callback", "500", "sdk_not_init")
            return
        }
        if (!complianceInitialized) {
            logAndEmit("Compliance not initialized, emitting code=500")
            safeEmit("on_anti_addiction_callback", "500", "compliance_not_init")
            return
        }
        val activity = this.activity
        if (activity == null) {
            logAndEmit("Activity is null, emitting code=500")
            safeEmit("on_anti_addiction_callback", "500", "no_activity")
            return
        }
        val userId = try {
            val account = TapTapLogin.getCurrentTapAccount()
            account?.openId ?: ""
        } catch (e: Exception) {
            Log.e(TAG, "Error getting current account", e)
            ""
        }
        if (userId.isEmpty()) {
            logAndEmit("userId is empty, emitting code=500")
            safeEmit("on_anti_addiction_callback", "500", "no_userid")
            return
        }
        logAndEmit("Starting compliance check for userId=$userId")
        try {
            TapTapCompliance.startup(activity, userId)
            logAndEmit("TapTapCompliance.startup called OK")
        } catch (e: Exception) {
            Log.e(TAG, "TapTapCompliance.startup exception", e)
            logAndEmit("Compliance check FAILED: ${e.javaClass.simpleName}: ${e.message}")
            safeEmit("on_anti_addiction_callback", "500", "check_failed")
        }
    }

    @UsedByGodot
    fun exitAntiAddiction() {
        if (!complianceInitialized) return
        try {
            TapTapCompliance.exit()
            logAndEmit("TapTapCompliance.exit called OK")
        } catch (e: Exception) {
            Log.e(TAG, "TapTapCompliance.exit exception", e)
        }
    }

    @UsedByGodot
    fun checkUpdate() {
        logAndEmit("checkUpdate called (intent-based)")
        val activity = this.activity ?: return
        val appId = clientId.ifEmpty { return }
        try {
            // 使用包含 app_id 的 deep link 打开 TapTap 客户端中的应用详情页
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("taptap://taptap.cn/app?app_id=$appId"))
            intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
            activity.startActivity(intent)
            logAndEmit("Update: opened TapTap app detail (app_id=$appId)")
        } catch (e: Exception) {
            Log.e(TAG, "Update: failed to open TapTap app", e)
            try {
                // 备用：打开 TapTap 网页版应用详情页
                val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.taptap.cn/app/$appId"))
                webIntent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                activity.startActivity(webIntent)
                logAndEmit("Update: opened TapTap web detail (app_id=$appId)")
            } catch (e2: Exception) {
                logAndEmit("Update: failed to open TapTap web: ${e2.message}")
            }
        }
    }

    @UsedByGodot
    fun initCloudSave() {
        logAndEmit("initCloudSave called")
        try {
            TapTapCloudSave.registerCloudSaveCallback(
                object : TapCloudSaveCallback {
                    override fun onResult(resultCode: Int) {
                        logAndEmit("CloudSave status: code=$resultCode")
                        when (resultCode) {
                            300001 -> safeEmit("on_cloud_save_result", "error", "need_login")
                            300002 -> safeEmit("on_cloud_save_result", "error", "init_failed")
                        }
                    }
                }
            )
            logAndEmit("CloudSave callback registered OK")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register CloudSave callback", e)
            logAndEmit("CloudSave register FAILED: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    @UsedByGodot
    fun setCurrentArchiveId(archiveId: String) {
        currentArchiveId = if (archiveId.isEmpty()) null else archiveId
        logAndEmit("setCurrentArchiveId: $currentArchiveId")
    }

    @UsedByGodot
    fun saveToCloud(saveData: String, summary: String) {
        logAndEmit("saveToCloud called, dataLen=${saveData.length}")
        val activity = this.activity ?: run {
            safeEmit("on_cloud_save_result", "error", "no_activity")
            return
        }
        try {
            val saveFile = File(activity.cacheDir, "cloud_save.json")
            saveFile.writeText(saveData)

            val metadata = ArchiveMetadata.Builder()
                .setName("game_save")
                .setSummary(summary)
                .setExtra("")
                .setPlaytime(0)
                .build()

            val callback = object : TapCloudSaveRequestCallback {
                override fun onRequestError(errorCode: Int, errorMessage: String) {
                    logAndEmit("CloudSave error: code=$errorCode msg=$errorMessage")
                    safeEmit("on_cloud_save_result", "error", "code=$errorCode msg=$errorMessage")
                }

                override fun onArchiveCreated(archive: ArchiveData) {
                    currentArchiveId = archive.uuid
                    logAndEmit("CloudSave created: id=${archive.uuid}")
                    safeEmit("on_cloud_save_result", "created", archive.uuid)
                }

                override fun onArchiveUpdated(archive: ArchiveData) {
                    currentArchiveId = archive.uuid
                    logAndEmit("CloudSave updated: id=${archive.uuid}")
                    safeEmit("on_cloud_save_result", "updated", archive.uuid)
                }

                override fun onArchiveDeleted(archive: ArchiveData) {
                    if (currentArchiveId == archive.uuid) {
                        currentArchiveId = null
                    }
                    logAndEmit("CloudSave deleted: id=${archive.uuid}")
                    safeEmit("on_cloud_save_result", "deleted", archive.uuid)
                }

                override fun onArchiveListResult(archiveList: List<ArchiveData>) {
                    logAndEmit("CloudSave list: count=${archiveList.size}")
                }

                override fun onArchiveDataResult(archiveData: ByteArray) {
                    logAndEmit("CloudSave data received: size=${archiveData.size}")
                }

                override fun onArchiveCoverResult(coverData: ByteArray) {
                    logAndEmit("CloudSave cover received: size=${coverData.size}")
                }
            }

            if (currentArchiveId != null) {
                TapTapCloudSave.updateArchive(currentArchiveId!!, metadata, saveFile.absolutePath, null, callback)
                logAndEmit("CloudSave updating existing archive: $currentArchiveId")
            } else {
                logAndEmit("CloudSave archiveId is null, querying archive list first...")
                TapTapCloudSave.getArchiveList(object : TapCloudSaveRequestCallback {
                    override fun onRequestError(errorCode: Int, errorMessage: String) {
                        logAndEmit("CloudSave pre-query list error: code=$errorCode msg=$errorMessage, creating new archive")
                        TapTapCloudSave.createArchive(metadata, saveFile.absolutePath, null, callback)
                    }
                    override fun onArchiveCreated(archive: ArchiveData) {}
                    override fun onArchiveUpdated(archive: ArchiveData) {}
                    override fun onArchiveDeleted(archive: ArchiveData) {}
                    override fun onArchiveDataResult(archiveData: ByteArray) {}
                    override fun onArchiveCoverResult(coverData: ByteArray) {}
                    override fun onArchiveListResult(archiveList: List<ArchiveData>) {
                        if (archiveList.isNotEmpty()) {
                            currentArchiveId = archiveList[0].uuid
                            logAndEmit("CloudSave found existing archive: $currentArchiveId, updating instead of creating")
                            TapTapCloudSave.updateArchive(currentArchiveId!!, metadata, saveFile.absolutePath, null, callback)
                        } else {
                            logAndEmit("CloudSave no existing archive, creating new one")
                            TapTapCloudSave.createArchive(metadata, saveFile.absolutePath, null, callback)
                        }
                    }
                })
            }
        } catch (e: Exception) {
            Log.e(TAG, "saveToCloud exception", e)
            logAndEmit("saveToCloud FAILED: ${e.javaClass.simpleName}: ${e.message}")
            safeEmit("on_cloud_save_result", "error", e.message ?: "unknown")
        }
    }

    @UsedByGodot
    fun loadCloudSaveList() {
        logAndEmit("loadCloudSaveList called")
        try {
            TapTapCloudSave.getArchiveList(object : TapCloudSaveRequestCallback {
                override fun onRequestError(errorCode: Int, errorMessage: String) {
                    logAndEmit("CloudSave list error: code=$errorCode msg=$errorMessage")
                    safeEmit("on_cloud_save_list", "")
                }

                override fun onArchiveCreated(archive: ArchiveData) {}
                override fun onArchiveUpdated(archive: ArchiveData) {}
                override fun onArchiveDeleted(archive: ArchiveData) {}
                override fun onArchiveDataResult(archiveData: ByteArray) {}
                override fun onArchiveCoverResult(coverData: ByteArray) {}

                override fun onArchiveListResult(archiveList: List<ArchiveData>) {
                    logAndEmit("CloudSave list: count=${archiveList.size}")
                    if (archiveList.isNotEmpty()) {
                        currentArchiveId = archiveList[0].uuid
                    }
                    val json = JSONObject()
                    val arr = org.json.JSONArray()
                    for (archive in archiveList) {
                        val obj = JSONObject().apply {
                            put("archiveId", archive.uuid)
                            put("name", archive.name ?: "")
                            put("summary", archive.summary ?: "")
                            put("fileId", archive.fileId ?: "")
                            put("modifiedTime", archive.modifiedTime)
                        }
                        arr.put(obj)
                    }
                    json.put("archives", arr)
                    safeEmit("on_cloud_save_list", json.toString())
                }
            })
        } catch (e: Exception) {
            Log.e(TAG, "loadCloudSaveList exception", e)
            logAndEmit("loadCloudSaveList FAILED: ${e.javaClass.simpleName}: ${e.message}")
            safeEmit("on_cloud_save_list", "")
        }
    }

    @UsedByGodot
    fun loadCloudSaveData(archiveId: String, fileId: String) {
        logAndEmit("loadCloudSaveData called: archiveId=$archiveId fileId=$fileId")
        try {
            TapTapCloudSave.getArchiveData(archiveId, fileId, object : TapCloudSaveRequestCallback {
                override fun onRequestError(errorCode: Int, errorMessage: String) {
                    logAndEmit("CloudSave data error: code=$errorCode msg=$errorMessage")
                    safeEmit("on_cloud_save_data", "")
                }

                override fun onArchiveCreated(archive: ArchiveData) {}
                override fun onArchiveUpdated(archive: ArchiveData) {}
                override fun onArchiveDeleted(archive: ArchiveData) {}
                override fun onArchiveListResult(archiveList: List<ArchiveData>) {}
                override fun onArchiveCoverResult(coverData: ByteArray) {}

                override fun onArchiveDataResult(archiveData: ByteArray) {
                    logAndEmit("CloudSave data received: size=${archiveData.size}")
                    val dataStr = String(archiveData, Charsets.UTF_8)
                    safeEmit("on_cloud_save_data", dataStr)
                }
            })
        } catch (e: Exception) {
            Log.e(TAG, "loadCloudSaveData exception", e)
            logAndEmit("loadCloudSaveData FAILED: ${e.javaClass.simpleName}: ${e.message}")
            safeEmit("on_cloud_save_data", "")
        }
    }

    @UsedByGodot
    fun deleteCloudSave(archiveId: String) {
        logAndEmit("deleteCloudSave called: archiveId=$archiveId")
        try {
            TapTapCloudSave.deleteArchive(archiveId, object : TapCloudSaveRequestCallback {
                override fun onRequestError(errorCode: Int, errorMessage: String) {
                    logAndEmit("CloudSave delete error: code=$errorCode msg=$errorMessage")
                    safeEmit("on_cloud_save_result", "delete_error", "code=$errorCode msg=$errorMessage")
                }

                override fun onArchiveCreated(archive: ArchiveData) {}
                override fun onArchiveUpdated(archive: ArchiveData) {}
                override fun onArchiveListResult(archiveList: List<ArchiveData>) {}
                override fun onArchiveDataResult(archiveData: ByteArray) {}
                override fun onArchiveCoverResult(coverData: ByteArray) {}

                override fun onArchiveDeleted(archive: ArchiveData) {
                    if (currentArchiveId == archive.uuid) {
                        currentArchiveId = null
                    }
                    logAndEmit("CloudSave deleted: ${archive.uuid}")
                    safeEmit("on_cloud_save_result", "deleted", archive.uuid)
                }
            })
        } catch (e: Exception) {
            Log.e(TAG, "deleteCloudSave exception", e)
            safeEmit("on_cloud_save_result", "delete_error", e.message ?: "unknown")
        }
    }

    @UsedByGodot
    fun getCurrentUserId(): String {
        return try {
            TapTapLogin.getCurrentTapAccount()?.openId ?: ""
        } catch (e: Exception) {
            ""
        }
    }

    @UsedByGodot
    fun isUserLoggedIn(): Boolean {
        return try {
            TapTapLogin.getCurrentTapAccount() != null
        } catch (e: Exception) {
            false
        }
    }

    @UsedByGodot
    fun getCurrentUserInfo(): String {
        return try {
            val account = TapTapLogin.getCurrentTapAccount() ?: return ""
            val json = JSONObject().apply {
                put("name", account.name ?: "")
                put("avatar", account.avatar ?: "")
                put("user_id", account.openId ?: "")
                put("openid", account.openId ?: "")
                put("unionid", account.unionId ?: "")
            }
            json.toString()
        } catch (e: Exception) {
            Log.e(TAG, "Error getting current user info", e)
            ""
        }
    }

    @UsedByGodot
    fun getDisplayUserId(): String {
        return try {
            TapTapLogin.getCurrentTapAccount()?.openId ?: ""
        } catch (e: Exception) {
            ""
        }
    }

    @UsedByGodot
    fun initLeaderboard() {
        logAndEmit("initLeaderboard called")
        try {
            TapTapLeaderboard.registerLeaderboardCallback(
                object : TapTapLeaderboardCallback {
                    override fun onLeaderboardResult(code: Int, message: String) {
                        logAndEmit("Leaderboard event: code=$code msg=$message")
                        safeEmit("on_leaderboard_result", code.toString(), message)
                    }
                }
            )
            logAndEmit("Leaderboard callback registered OK")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register leaderboard callback", e)
            logAndEmit("Leaderboard register FAILED: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    @UsedByGodot
    fun submitLeaderboardScore(leaderboardId: String, score: Long) {
        logAndEmit("submitLeaderboardScore called: id=$leaderboardId score=$score")
        try {
            val scoreItem = SubmitScoresRequest.ScoreItem(leaderboardId, score)
            val request = SubmitScoresRequest(listOf(scoreItem))
            TapTapLeaderboard.submitScores(
                request.scores,
                object : ITapTapLeaderboardResponseCallback<SubmitScoresResponse> {
                    override fun onSuccess(result: SubmitScoresResponse) {
                        logAndEmit("Leaderboard score submitted OK")
                        safeEmit("on_leaderboard_result", "0", "submit_success")
                    }
                    override fun onFailure(code: Int, message: String) {
                        logAndEmit("Leaderboard submit failed: code=$code msg=$message")
                        safeEmit("on_leaderboard_result", code.toString(), message)
                    }
                }
            )
        } catch (e: Exception) {
            Log.e(TAG, "submitLeaderboardScore exception", e)
            logAndEmit("submitLeaderboardScore FAILED: ${e.javaClass.simpleName}: ${e.message}")
            safeEmit("on_leaderboard_result", "-1", e.message ?: "unknown")
        }
    }

    @UsedByGodot
    fun loadLeaderboardScores(leaderboardId: String, collection: String, page: String) {
        logAndEmit("loadLeaderboardScores called: id=$leaderboardId collection=$collection page=$page")
        try {
            val col = if (collection == "FRIENDS") LeaderboardCollection.FRIENDS else LeaderboardCollection.PUBLIC
            TapTapLeaderboard.loadLeaderboardScores(
                leaderboardId,
                col,
                page,
                null,
                object : ITapTapLeaderboardResponseCallback<LeaderboardScoresResponse> {
                    override fun onSuccess(result: LeaderboardScoresResponse) {
                        try {
                            val json = JSONObject()
                            val lb = result.leaderboard
                            val lbObj = JSONObject().apply {
                                put("id", lb?.id ?: "")
                                put("name", lb?.name ?: "")
                            }
                            json.put("leaderboard", lbObj)
                            val arr = org.json.JSONArray()
                            for (score in result.scores) {
                                arr.put(scoreToJson(score))
                            }
                            json.put("scores", arr)
                            json.put("nextPage", result.nextPage ?: "")
                            logAndEmit("Leaderboard scores loaded: count=${result.scores.size}")
                            safeEmit("on_leaderboard_scores", json.toString())
                        } catch (e: Exception) {
                            Log.e(TAG, "Error parsing leaderboard scores", e)
                            safeEmit("on_leaderboard_scores", "")
                        }
                    }
                    override fun onFailure(code: Int, message: String) {
                        logAndEmit("Leaderboard load failed: code=$code msg=$message")
                        safeEmit("on_leaderboard_scores", "")
                    }
                }
            )
        } catch (e: Exception) {
            Log.e(TAG, "loadLeaderboardScores exception", e)
            logAndEmit("loadLeaderboardScores FAILED: ${e.javaClass.simpleName}: ${e.message}")
            safeEmit("on_leaderboard_scores", "")
        }
    }

    @UsedByGodot
    fun loadCurrentUserScore(leaderboardId: String, collection: String) {
        logAndEmit("loadCurrentUserScore called: id=$leaderboardId collection=$collection")
        try {
            val col = if (collection == "FRIENDS") LeaderboardCollection.FRIENDS else LeaderboardCollection.PUBLIC
            TapTapLeaderboard.loadCurrentPlayerLeaderboardScore(
                leaderboardId,
                col,
                null,
                object : ITapTapLeaderboardResponseCallback<UserScoreResponse> {
                    override fun onSuccess(result: UserScoreResponse) {
                        try {
                            val json = scoreToJson(result.currentUserScore ?: return)
                            logAndEmit("Leaderboard user score: rank=${result.currentUserScore?.rank} score=${result.currentUserScore?.score}")
                            safeEmit("on_leaderboard_user_score", json.toString())
                        } catch (e: Exception) {
                            Log.e(TAG, "Error parsing user score", e)
                            safeEmit("on_leaderboard_user_score", "")
                        }
                    }
                    override fun onFailure(code: Int, message: String) {
                        logAndEmit("Leaderboard user score failed: code=$code msg=$message")
                        safeEmit("on_leaderboard_user_score", "")
                    }
                }
            )
        } catch (e: Exception) {
            Log.e(TAG, "loadCurrentUserScore exception", e)
            logAndEmit("loadCurrentUserScore FAILED: ${e.javaClass.simpleName}: ${e.message}")
            safeEmit("on_leaderboard_user_score", "")
        }
    }

    private fun scoreToJson(score: Score): JSONObject {
        val userObj = JSONObject().apply {
            val u = score.user
            put("name", u?.name ?: "")
            put("openid", u?.openid ?: "")
            put("avatar", u?.avatar?.url ?: "")
        }
        return JSONObject().apply {
            put("rank", score.rank?.toString() ?: "0")
            put("rankDisplay", score.rankDisplay ?: "")
            put("score", score.score?.toString() ?: "0")
            put("scoreDisplay", score.scoreDisplay ?: "")
            put("user", userObj)
        }
    }

    @UsedByGodot
    fun requestRuntimePermissions() {
        val activity = activity ?: run {
            safeEmit("on_permissions_result", "no_activity")
            return
        }
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (activity.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
                needed.add("android.permission.POST_NOTIFICATIONS")
            }
            if (activity.checkSelfPermission("android.permission.READ_MEDIA_AUDIO") != PackageManager.PERMISSION_GRANTED) {
                needed.add("android.permission.READ_MEDIA_AUDIO")
            }
        } else {
            if (activity.checkSelfPermission("android.permission.READ_EXTERNAL_STORAGE") != PackageManager.PERMISSION_GRANTED) {
                needed.add("android.permission.READ_EXTERNAL_STORAGE")
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (!activity.packageManager.canRequestPackageInstalls()) {
                needed.add("android.permission.REQUEST_INSTALL_PACKAGES")
            }
        }
        if (needed.isEmpty()) {
            logAndEmit("All runtime permissions already granted")
            safeEmit("on_permissions_result", "granted")
            return
        }
        logAndEmit("Requesting runtime permissions: $needed")
        activity.requestPermissions(needed.toTypedArray(), REQUEST_CODE_PERMISSIONS)
    }

    override fun onMainRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (requestCode == REQUEST_CODE_PERMISSIONS) {
            val granted = grantResults.all { it == PackageManager.PERMISSION_GRANTED }
            logAndEmit("Runtime permissions result: granted=$granted")
            safeEmit("on_permissions_result", if (granted) "granted" else "denied")
        }
    }

    private fun ensureInitialized(method: String): Boolean {
        if (!isInitialized) {
            Log.w(TAG, "$method: TapSDK not initialized")
            return false
        }
        return true
    }

    @UsedByGodot
    fun readContentUriToCache(contentUri: String, destFileName: String): String {
        val activity = activity ?: run {
            Log.e(TAG, "readContentUriToCache: Activity is null")
            return ""
        }
        try {
            val uri = Uri.parse(contentUri)
            val inputStream = activity.contentResolver.openInputStream(uri) ?: run {
                Log.e(TAG, "readContentUriToCache: Cannot open InputStream for $contentUri")
                return ""
            }
            val cacheDir = activity.cacheDir
            val outFile = File(cacheDir, "audio_pick/$destFileName")
            outFile.parentFile?.mkdirs()
            if (outFile.exists()) outFile.delete()
            inputStream.use { input ->
                FileOutputStream(outFile).use { output ->
                    input.copyTo(output, 8192)
                }
            }
            Log.i(TAG, "readContentUriToCache: saved $contentUri -> ${outFile.absolutePath} (${outFile.length()} bytes)")
            return outFile.absolutePath
        } catch (e: Exception) {
            Log.e(TAG, "readContentUriToCache failed", e)
            return ""
        }
    }

    @UsedByGodot
    fun getContentUriFileName(contentUri: String): String {
        val activity = activity ?: return ""
        try {
            val uri = Uri.parse(contentUri)
            val cursor = activity.contentResolver.query(uri, null, null, null, null) ?: return ""
            cursor.use {
                if (it.moveToFirst()) {
                    val displayNameIndex = it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (displayNameIndex >= 0) {
                        return it.getString(displayNameIndex)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "getContentUriFileName failed", e)
        }
        return ""
    }

    @UsedByGodot
    fun getContentUriSize(contentUri: String): Long {
        val activity = activity ?: return -1L
        try {
            val uri = Uri.parse(contentUri)
            val cursor = activity.contentResolver.query(uri, null, null, null, null) ?: return -1L
            cursor.use {
                if (it.moveToFirst()) {
                    val sizeIndex = it.getColumnIndex(android.provider.OpenableColumns.SIZE)
                    if (sizeIndex >= 0) {
                        return it.getLong(sizeIndex)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "getContentUriSize failed", e)
        }
        return -1L
    }

    @UsedByGodot
    fun initFriends() {
        logAndEmit("initFriends called (TapTapRelationLite)")
        try {
            TapTapRelationLite.registerRelationLiteCallback(
                object : TapTapRelationLiteCallback {
                    override fun onRelationLiteResult(code: Int) {
                        when (code) {
                            700001 -> logAndEmit("RelationLite: NEED_LOGIN - user not logged in")
                            700002 -> logAndEmit("RelationLite: NEED_USER_FRIENDS_SCOPE - user_friends scope not authorized, please re-login")
                            else -> logAndEmit("RelationLite callback: code=$code")
                        }
                    }
                }
            )
            logAndEmit("RelationLite callback registered OK")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register RelationLite callback", e)
            logAndEmit("RelationLite register FAILED: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    @UsedByGodot
    fun getFriendsList(nextPageToken: String) {
        logAndEmit("getFriendsList called, nextPageToken=$nextPageToken")
        try {
            TapTapRelationLite.getFriendsList(
                nextPageToken = nextPageToken,
                callback = object : TapTapRelationRequestCallback() {
                    override fun onFriendsListResult(
                        friendsList: List<RelationLiteUserItem>,
                        nextPageToken: String
                    ) {
                        try {
                            val json = JSONObject()
                            val arr = org.json.JSONArray()
                            for (friend in friendsList) {
                                val user = friend.user
                                val obj = JSONObject().apply {
                                    put("openid", user?.openId ?: "")
                                    put("name", user?.name ?: "")
                                    put("avatar", user?.avatar ?: "")
                                    put("alias", user?.alias ?: "")
                                }
                                arr.put(obj)
                            }
                            json.put("friends", arr)
                            json.put("nextPageToken", nextPageToken)
                            logAndEmit("Friends list: count=${friendsList.size} nextPage=$nextPageToken")
                            safeEmit("on_friends_list", json.toString())
                        } catch (e: Exception) {
                            Log.e(TAG, "Error parsing friends list", e)
                            safeEmit("on_friends_list", "")
                        }
                    }
                }
            )
        } catch (e: Exception) {
            Log.e(TAG, "getFriendsList exception", e)
            logAndEmit("getFriendsList FAILED: ${e.javaClass.simpleName}: ${e.message}")
            safeEmit("on_friends_list", "")
        }
    }

    @UsedByGodot
    fun initAchievement() {
        // 成就模块已在 initSDK() 中通过 TapTapAchievementOptions 完成初始化
        // 此方法保留为 no-op，仅用于日志确认
        logAndEmit("initAchievement: already initialized via TapTapSdk.init()")
    }

    @UsedByGodot
    fun unlockAchievement(displayId: String) {
        logAndEmit("unlockAchievement called: id=$displayId")
        try {
            TapTapAchievement.unlock(displayId)
            logAndEmit("Achievement unlock OK: $displayId")
        } catch (e: Exception) {
            Log.e(TAG, "unlockAchievement failed", e)
            logAndEmit("unlockAchievement FAILED: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    @UsedByGodot
    fun showAchievementPage() {
        logAndEmit("showAchievementPage called")
        try {
            TapTapAchievement.showAchievements()
        } catch (e: Exception) {
            Log.e(TAG, "showAchievementPage failed", e)
            logAndEmit("showAchievementPage FAILED: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    @UsedByGodot
    fun setUser(userId: String) {
        logAndEmit("setUser called: userId=$userId")
        try {
            // 按官方文档「设置账号 ID」使用 v4 的 TapTapEvent.setUserId，
            // 该接口会同步上报 user_login 账号登录事件并注册账号(users 表)。
            // 旧路径 TapDB.getInstance().setUserId() 只改本地 user_id 缓存，不会注册账号。
            TapTapEvent.setUserId(userId, null)
            logAndEmit("TapTapEvent setUserId OK: $userId")
        } catch (e: Exception) {
            Log.e(TAG, "TapTapEvent setUserId failed", e)
            logAndEmit("TapTapEvent setUser FAILED: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    @UsedByGodot
    fun clearUser() {
        logAndEmit("clearUser called")
        try {
            // 官方文档「清除账号 ID」：TapTapEvent.clearUser()
            TapTapEvent.clearUser()
            logAndEmit("TapTapEvent clearUser OK")
        } catch (e: Exception) {
            Log.e(TAG, "TapTapEvent clearUser failed", e)
            logAndEmit("TapTapEvent clearUser FAILED: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    @UsedByGodot
    fun trackEvent(eventName: String, propertiesJson: String) {
        logAndEmit("trackEvent called: name=$eventName props=$propertiesJson")
        try {
            val props = if (propertiesJson.isEmpty()) JSONObject() else JSONObject(propertiesJson)
            TapTapEvent.logEvent(eventName, props)
            logAndEmit("trackEvent OK: $eventName")
        } catch (e: Exception) {
            Log.e(TAG, "trackEvent failed", e)
            logAndEmit("trackEvent FAILED: ${e.javaClass.simpleName}: ${e.message}")
        }
    }
}
