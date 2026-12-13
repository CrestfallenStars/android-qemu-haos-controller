package com.haos.ctl

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
import java.util.Locale

class HaosApp : Application() {
    override fun onCreate() {
        super.onCreate()
        appContextOrNull = applicationContext
        RootShell.init(this)
        AppCompatDelegate.setDefaultNightMode(UiPrefs.nightMode(this))
    }

    companion object {
        @Volatile
        var appContextOrNull: Context? = null
            private set

        /** Resolves user-selected locale or returns null when following system language. */
        fun overrideLocale(context: Context): Locale? = when (UiPrefs.language(context)) {
            UiPrefs.LANG_EN -> Locale.ENGLISH
            UiPrefs.LANG_ZH -> Locale.SIMPLIFIED_CHINESE
            else -> null
        }

        /** Wraps [base] with the selected app locale (if overridden) and optional fontScale. */
        fun wrapContext(base: Context, applyFontScale: Boolean = true): Context {
            val locale = overrideLocale(base)
            val customScale = applyFontScale && !UiPrefs.followSystemFontScale(base)
            if (locale == null && !customScale) return base
            val config = Configuration(base.resources.configuration)
            if (locale != null) {
                config.setLocale(locale)
                config.setLocales(LocaleList(locale))
            }
            if (customScale) {
                config.fontScale = UiPrefs.fontScale(base)
            }
            return base.createConfigurationContext(config)
        }

        /** Returns an application context synced to the active app locale. */
        fun localizedAppContext(): Context? {
            val base = appContextOrNull ?: return null
            return wrapContext(base, applyFontScale = false)
        }

        /**
         * Resolves a localized string resource on Android and falls back cleanly to [fallback]
         * when invoked from pure JVM unit tests where Application is not initialized.
         */
        fun str(@StringRes resId: Int, fallback: String, vararg args: Any): String {
            val ctx = localizedAppContext()
            if (ctx != null) {
                return try {
                    if (args.isEmpty()) ctx.getString(resId) else ctx.getString(resId, *args)
                } catch (_: Throwable) {
                    formatFallback(fallback, *args)
                }
            }
            return formatFallback(fallback, *args)
        }

        private fun formatFallback(fallback: String, vararg args: Any): String =
            if (args.isEmpty()) fallback else try {
                String.format(Locale.US, fallback, *args)
            } catch (_: Throwable) {
                fallback
            }
    }
}
