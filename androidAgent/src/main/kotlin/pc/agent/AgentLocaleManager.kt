package pc.agent

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * 應用程式語言三態設定。
 */
enum class AppLanguageMode(val code: String) {
    SYSTEM("system"),
    ZH_TW("zh-TW"),
    EN("en"),
    ;

    companion object {
        fun fromCode(raw: String?): AppLanguageMode = when (raw?.trim()?.lowercase(Locale.ROOT)) {
            "zh-tw", "zh_tw", "zh" -> ZH_TW
            "en" -> EN
            else -> SYSTEM
        }
    }
}

/**
 * Android 端語言熱切換管理器：
 * - API 33+：透過 [LocaleManager.setApplicationLocales] 與系統個別 App 語言雙向同步。
 * - API 29–32：於 `attachBaseContext` 以 [Context.createConfigurationContext] 覆寫語系，
 *   並於切換時透過 `decorView.post { recreate() }` 平滑重建 Activity。
 * - 切回 [AppLanguageMode.SYSTEM] 時清除語系覆寫。
 */
object AgentLocaleManager {

    private const val PREF_FILE = "pc_locale_mirror"
    private const val KEY_MODE = "language_mode"

    fun resolveLocale(
        mode: AppLanguageMode,
        systemLocale: Locale = resolveSystemLocale(),
    ): Locale = when (mode) {
        AppLanguageMode.ZH_TW -> Locale.forLanguageTag("zh-TW")
        AppLanguageMode.EN -> Locale.ENGLISH
        AppLanguageMode.SYSTEM -> systemLocale
    }

    fun resolveSystemLocale(): Locale = runCatching {
        val list = Resources.getSystem().configuration.locales
        if (!list.isEmpty) list.get(0) else Locale.getDefault()
    }.getOrDefault(Locale.getDefault())

    fun readMirrorMode(context: Context): AppLanguageMode {
        val raw = runCatching {
            context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE).getString(KEY_MODE, null)
        }.getOrNull()
        return AppLanguageMode.fromCode(raw)
    }

    fun writeMirrorMode(context: Context, mode: AppLanguageMode) {
        runCatching {
            context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_MODE, mode.code)
                .apply()
        }
    }

    fun syncFromSystemIfSupported(context: Context): AppLanguageMode {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val lm = runCatching { context.getSystemService(LocaleManager::class.java) }.getOrNull()
            val locales = runCatching { lm?.applicationLocales }.getOrNull()
            if (locales != null) {
                val detected = if (locales.isEmpty) {
                    AppLanguageMode.SYSTEM
                } else {
                    val tag = locales.get(0)?.toLanguageTag()?.lowercase(Locale.ROOT).orEmpty()
                    if (tag.startsWith("zh")) AppLanguageMode.ZH_TW else AppLanguageMode.EN
                }
                writeMirrorMode(context, detected)
                return detected
            }
        }
        return readMirrorMode(context)
    }

    fun wrapBaseContext(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return base
        }
        val mode = readMirrorMode(base)
        if (mode == AppLanguageMode.SYSTEM) {
            return base
        }
        val target = resolveLocale(mode)
        Locale.setDefault(target)
        val config = Configuration(base.resources.configuration)
        config.setLocales(LocaleList(target))
        return base.createConfigurationContext(config)
    }

    fun applyLanguage(activity: Activity, mode: AppLanguageMode) {
        val appCtx = activity.applicationContext
        val previous = syncFromSystemIfSupported(appCtx)
        writeMirrorMode(appCtx, mode)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val lm = runCatching { appCtx.getSystemService(LocaleManager::class.java) }.getOrNull()
            if (lm != null) {
                lm.applicationLocales = if (mode == AppLanguageMode.SYSTEM) {
                    LocaleList.getEmptyLocaleList()
                } else {
                    LocaleList.forLanguageTags(mode.code)
                }
                return
            }
        }

        Locale.setDefault(resolveLocale(mode))
        if (previous != mode) {
            activity.window?.decorView?.post {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    activity.recreate()
                }
            }
        }
    }
}
