package com.clonex.engine.client

import android.content.Context
import android.content.pm.ActivityInfo
import java.util.concurrent.ConcurrentHashMap

/** Klon etkinliginin temasi saydam/yuzen mi? Evetse saydam stub etkinlik secilir. */
object ThemeProbe {
    private val cache = ConcurrentHashMap<String, Boolean>()

    fun isTranslucent(ctx: Context, info: ActivityInfo): Boolean {
        val key = "${info.packageName}/${info.name}/${info.applicationInfo.sourceDir}"
        return cache.getOrPut(key) { probe(ctx, info) }
    }

    private fun probe(ctx: Context, info: ActivityInfo): Boolean = try {
        val res = ctx.packageManager.getResourcesForApplication(info.applicationInfo)
        val theme = res.newTheme()
        val themeRes = if (info.theme != 0) info.theme else info.applicationInfo.theme
        if (themeRes == 0) false else {
            theme.applyStyle(themeRes, true)
            val attrs = intArrayOf(android.R.attr.windowIsTranslucent, android.R.attr.windowIsFloating)
            val a = theme.obtainStyledAttributes(attrs)
            try { a.getBoolean(0, false) || a.getBoolean(1, false) } finally { a.recycle() }
        }
    } catch (_: Throwable) { false }
}
