package oolong.client

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.annotation.Keep
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.Composer
import androidx.compose.runtime.tooling.ComposeStackTraceMode
import androidx.core.content.edit
import androidx.core.content.pm.PackageInfoCompat
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import com.github.gzuliyujiang.oaid.DeviceID
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import oolong.client.arch.ApplicationScope
import oolong.client.data.emoticon.EmoticonManager
import oolong.client.data.history.Incognito
import oolong.client.data.identity.ClientUtils
import oolong.client.data.identity.OAIDGetter
import oolong.client.data.legacy.LegacyImport
import oolong.client.data.offline.OfflineFiles
import oolong.client.data.settings.AppIconUtil
import oolong.client.data.storage.AppStorage
import oolong.client.diagnostics.CrashLogs
import oolong.client.diagnostics.RequestRecorder
import oolong.client.media.image.newAppImageLoader
import oolong.client.ui.appwidget.WidgetPreviews
import oolong.client.ui.appwidget.WidgetUpdates
import oolong.client.ui.designsystem.VoicePlayback
import oolong.client.ui.designsystem.theme.ThemeUtil
import oolong.client.util.packageInfo
import javax.inject.Inject
import androidx.work.Configuration as WorkConfiguration

@HiltAndroidApp
class App : Application(), SingletonImageLoader.Factory, WorkConfiguration.Provider {
    @Inject
    @ApplicationScope
    lateinit var appScope: CoroutineScope

    override val workManagerConfiguration: WorkConfiguration
        get() = WorkConfiguration.Builder().build()

    @RequiresApi(api = 28)
    private fun setWebViewPath() {
        val processName = getProcessName()
        if (applicationContext.packageName != processName) { // 判断不等于默认进程名称
            WebView.setDataDirectorySuffix(processName)
        }
    }

    override fun attachBaseContext(base: Context) {
        // First, so that a crash anywhere after it is kept, from content providers on
        CrashLogs.install(base) { LegacyImport.crashed(base) }
        // Before content providers, Hilt and anything else opens a database or preferences file
        LegacyImport.applyStaged(base)
        super.attachBaseContext(base)
    }

    override fun onCreate() {
        INSTANCE = this
        super.onCreate()
        LegacyImport.settle(this)
        if (BuildConfig.DEBUG) RequestRecorder.attach(this)
        // A crash while composing carries where in the UI it happened: by group key in release
        // builds, which the mapping file turns back into functions and costs nothing until a crash,
        // and from source information in debug builds, which are not minified. Crashes in measure
        // and layout get it from source information only; StuckLayout covers the one seen there
        Composer.setDiagnosticStackTraceMode(
            if (BuildConfig.DEBUG) ComposeStackTraceMode.SourceInformation else ComposeStackTraceMode.GroupKeys,
        )
        Incognito.follow(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            setWebViewPath()
        }
        // Before ClientUtils, whose sync request reads the install times set here
        Config.init(this, appScope)
        ClientUtils.init(this)
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        registerActivityLifecycleCallbacks(ThemeAndVoiceCallbacks)
        EmoticonManager.attach(this)
        appScope.launch(Dispatchers.IO) {
            EmoticonManager.init(this@App)
            OfflineFiles.warmUp(this@App)
        }
        // Defer non-critical background housekeeping past first-frame rendering so cold start
        // doesn't contend on CPU cores, Binder IPCs, or Hilt/Room initialization.
        appScope.launch(Dispatchers.IO) {
            delay(STARTUP_DEFER_MILLIS)
            AppIconUtil.setIcon(this@App)
            AppStorage.sweep(this@App)
            WidgetPreviews.publishOnce(this@App, appScope)
            WidgetUpdates.follow(this@App, appScope)
        }
    }

    /**
     * Works the theme out again as each activity starts or comes back, as the system may have
     * turned dark or light meanwhile, and stops a voice when an activity is left.
     */
    private object ThemeAndVoiceCallbacks : ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = ThemeUtil.refresh()

        override fun onActivityResumed(activity: Activity) = ThemeUtil.refresh()

        override fun onActivityStopped(activity: Activity) = VoicePlayback.stop()

        override fun onActivityStarted(activity: Activity) {}

        override fun onActivityPaused(activity: Activity) {}

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

        override fun onActivityDestroyed(activity: Activity) {}
    }

    // 解决魅族 Flyme 系统夜间模式强制反色
    @Keep
    fun mzNightModeUseOf(): Int = 2

    object Config {
        @Volatile
        var inited: Boolean = false

        @Volatile
        var isOAIDSupported: Boolean = false

        @Volatile
        var statusCode: Int = -200

        @Volatile
        var oaid: String = ""

        @Volatile
        var encodedOAID: String = ""

        @Volatile
        var isTrackLimited: Boolean = false

        @Volatile
        var userAgent: String? = null

        @Volatile
        var appFirstInstallTime: Long = 0L

        @Volatile
        var appLastUpdateTime: Long = 0L

        fun init(context: Context, scope: CoroutineScope? = null) {
            if (!inited) {
                val info = context.packageInfo
                appFirstInstallTime = info.firstInstallTime
                appLastUpdateTime = info.lastUpdateTime
                inited = true
                val appContext = context.applicationContext
                val load = {
                    val supported = DeviceID.supportedOAID(appContext)
                    isOAIDSupported = supported
                    if (supported) {
                        DeviceID.getOAID(appContext, OAIDGetter)
                    } else {
                        statusCode = -200
                        isTrackLimited = false
                    }
                    userAgent = loadWebViewUserAgent(appContext)
                }
                if (scope != null) {
                    scope.launch(Dispatchers.IO) { load() }
                } else {
                    load()
                }
            }
        }

        /**
         * WebView's default user agent. Asking WebView for it loads and starts Chromium, the
         * slowest part of startup, so it's cached until WebView or the system is updated, which
         * is all the user agent is made of.
         */
        private fun loadWebViewUserAgent(context: Context): String {
            val webViewPackage =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WebView.getCurrentWebViewPackage()
                else null
            if (webViewPackage == null) return WebSettings.getDefaultUserAgent(context)
            val cacheKey = listOf(
                webViewPackage.packageName,
                PackageInfoCompat.getLongVersionCode(webViewPackage),
                Build.FINGERPRINT
            ).joinToString("|")
            val prefs = context.getSharedPreferences("webview_user_agent", Context.MODE_PRIVATE)
            val cached = prefs.getString("user_agent", null)
            if (cached != null && prefs.getString("cache_key", null) == cacheKey) return cached
            return WebSettings.getDefaultUserAgent(context).also {
                prefs.edit {
                    putString("cache_key", cacheKey)
                    putString("user_agent", it)
                }
            }
        }
    }

    companion object {
        const val TAG = "App"
        internal const val STARTUP_DEFER_MILLIS = 1_500L

        private val packageName: String
            get() = INSTANCE.packageName

        /**
         * The app, for old code that reaches for it from anywhere. New code takes what it needs
         * instead: injected (`@ApplicationContext`), from `LocalContext`, or as a parameter.
         */
        @JvmStatic
        lateinit var INSTANCE: App
            private set

        val isInitialized: Boolean
            get() = this::INSTANCE.isInitialized

        val isSystemNight: Boolean
            get() = nightMode == Configuration.UI_MODE_NIGHT_YES

        private val nightMode: Int
            get() = INSTANCE.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader = newAppImageLoader(context)
}
