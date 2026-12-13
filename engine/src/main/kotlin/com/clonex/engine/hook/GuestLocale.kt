package com.clonex.engine.hook

import android.content.res.Configuration
import android.os.Handler
import android.os.LocaleList
import android.os.Looper
import com.clonex.engine.VirtualCore
import com.clonex.engine.client.VClient
import com.clonex.engine.reflect.Refl
import java.io.File
import java.util.Locale

/**
 * Uygulama-basina dil (LocaleManager) klonda: sistem servisine gitseydi ANA uygulamanin dilini degistirirdi ve klon
 * eski dilde kalirdi. Burada klon+yuva basina dosyada saklanir ve sureç yapilandirmasina uygulanir.
 */
object GuestLocale {
    private fun file(): File? {
        val pkg = VClient.pkg ?: return null
        return File(VirtualCore.paths.stateDir, "locale_${VClient.slot}_$pkg")
    }

    fun load(): LocaleList? = try {
        val t = file()?.takeIf { it.exists() }?.readText()?.trim()
        if (t.isNullOrEmpty()) null else LocaleList.forLanguageTags(t)
    } catch (_: Throwable) { null }

    fun save(list: LocaleList?) {
        try {
            val f = file() ?: return
            f.parentFile?.mkdirs()
            val tags = list?.toLanguageTags().orEmpty()
            if (tags.isEmpty()) f.delete() else f.writeText(tags)
        } catch (_: Throwable) {}
    }

    /** Kayitli dili surecin yapilandirmasina uygular (ana is parcacigina gonderir; zaten ana ise hemen). */
    fun apply(list: LocaleList? = load()) {
        if (list == null || list.isEmpty) return
        val run = Runnable {
            try {
                val at = Refl.call(null, Refl.clazz("android.app.ActivityThread")!!, "currentActivityThread") ?: return@Runnable
                val cur = Refl.call(at, "getConfiguration") as? Configuration ?: return@Runnable
                if (cur.locales.toLanguageTags() == list.toLanguageTags()) return@Runnable
                Locale.setDefault(list[0])
                val cfg = Configuration(cur)
                cfg.setLocales(list)
                Refl.call(at, "handleConfigurationChanged", cfg)
            } catch (_: Throwable) {}
        }
        if (Looper.myLooper() == Looper.getMainLooper()) run.run() else Handler(Looper.getMainLooper()).post(run)
    }
}
