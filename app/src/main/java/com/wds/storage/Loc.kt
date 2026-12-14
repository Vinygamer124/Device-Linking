package com.wds.storage

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.annotation.StringRes
import java.util.Locale

/**
 * In-app language. English is the default; Vietnamese is the other shipped language.
 *
 * All user-visible text goes through [t], which reads from a Context configured with the chosen language, so it works
 * the same in Compose screens, services, notifications and widgets. On Android 13+ the choice is also mirrored into the
 * system's per-app language setting (and read back from it), so the manifest strings (accessibility label, widget names)
 * follow too.
 */
object Loc {
    const val EN = "en"
    const val VI = "vi"
    val LANGUAGES = listOf(EN, VI)

    private const val PREFS = "wds_lang"
    private const val KEY = "tag"

    @Volatile private var app: Context? = null
    @Volatile private var lang: String = EN
    @Volatile private var localized: Context? = null

    /** Call as early as possible (Application.attachBaseContext) so any code that runs afterwards can use [t]. */
    fun init(c: Context) {
        val a = c.applicationContext ?: c
        app = a
        lang = normalize(prefs(a).getString(KEY, null))
        localized = null
    }

    /** The language currently in use: [EN] or [VI]. */
    fun language(): String = lang

    /** Switch language. On Android 12 and older the caller must recreate its activity ([needsManualRecreate]). */
    fun set(c: Context, tag: String) {
        val n = normalize(tag)
        if (n == lang) return
        lang = n
        localized = null
        prefs(c).edit().putString(KEY, n).apply()
        if (Build.VERSION.SDK_INT >= 33) {
            runCatching { c.getSystemService(LocaleManager::class.java)?.applicationLocales = LocaleList.forLanguageTags(n) }
        }
    }

    fun needsManualRecreate(): Boolean = Build.VERSION.SDK_INT < 33

    /**
     * Android 13+: if the person picked a language in the system's "App languages" screen, adopt it; if none is set yet,
     * publish ours (English by default) so the system and the app agree.
     */
    fun syncSystem() {
        if (Build.VERSION.SDK_INT < 33) return
        val a = app ?: return
        runCatching {
            val lm = a.getSystemService(LocaleManager::class.java) ?: return
            val sys = lm.applicationLocales
            if (sys.isEmpty) {
                lm.applicationLocales = LocaleList.forLanguageTags(lang)
            } else {
                val tag = normalize(sys[0].language)
                if (tag != lang) {
                    lang = tag
                    localized = null
                    prefs(a).edit().putString(KEY, tag).apply()
                }
            }
        }
    }

    /** Look up a string in the chosen language, formatting it with [args] when given. */
    fun t(@StringRes id: Int, vararg args: Any?): String {
        val c = context() ?: return "#$id"
        return if (args.isEmpty()) c.getString(id) else c.getString(id, *args)
    }

    private fun context(): Context? {
        localized?.let { return it }
        val a = app ?: return null
        val cfg = Configuration(a.resources.configuration)
        cfg.setLocale(Locale.forLanguageTag(lang))
        return a.createConfigurationContext(cfg).also { localized = it }
    }

    private fun normalize(tag: String?): String = if (tag != null && tag.startsWith(VI)) VI else EN

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
