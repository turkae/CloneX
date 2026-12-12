package com.clonex.app.util

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import com.clonex.engine.VirtualCore

/** Kamuflaj: klonun gorunen adi ve simgesi (kasada ve ana ekran kisayolunda). */
object Camouflage {
    data class Preset(val key: String, val label: String, val color: Int, val glyph: String)

    val presets = listOf(
        Preset("calc", "Hesap Makinesi", Color.parseColor("#FF9500"), "÷"),
        Preset("notes", "Notlar", Color.parseColor("#F5C400"), "✎"),
        Preset("weather", "Hava Durumu", Color.parseColor("#2F80ED"), "☀"),
        Preset("clock", "Saat", Color.parseColor("#2B2F3A"), "◔"),
        Preset("files", "Dosyalar", Color.parseColor("#34A853"), "▤"),
    )

    fun preset(key: String) = presets.firstOrNull { it.key == key }

    fun label(name: String, key: String) = preset(key)?.label ?: name

    fun draw(p: Preset, size: Int = 192): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = p.color }
        c.drawRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), size * 0.22f, size * 0.22f, paint)
        paint.color = Color.WHITE
        paint.textSize = size * 0.55f
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textAlign = Paint.Align.CENTER
        c.drawText(p.glyph, size / 2f, size / 2f - (paint.descent() + paint.ascent()) / 2f, paint)
        return bmp
    }
}

/** Uygulama simgeleri (orijinal kurulu degilse sanal depodaki APK'dan). */
object IconStore {
    private val cache = LruCache<String, Bitmap>(64)

    fun get(ctx: Context, pkg: String, camouflage: String = ""): Bitmap {
        val key = "$pkg|$camouflage"
        cache.get(key)?.let { return it }
        val bmp = Camouflage.preset(camouflage)?.let { Camouflage.draw(it) } ?: appIcon(ctx, pkg)
        cache.put(key, bmp)
        return bmp
    }

    private fun appIcon(ctx: Context, pkg: String): Bitmap {
        val pm = ctx.packageManager
        val d: Drawable? = try { pm.getApplicationIcon(pkg) } catch (_: PackageManager.NameNotFoundException) {
            try {
                val apk = VirtualCore.paths.baseApk(pkg).path
                pm.getPackageArchiveInfo(apk, 0)?.applicationInfo?.also { it.sourceDir = apk; it.publicSourceDir = apk }?.loadIcon(pm)
            } catch (_: Throwable) { null }
        }
        return toBitmap(d ?: pm.defaultActivityIcon)
    }

    private fun toBitmap(d: Drawable, size: Int = 192): Bitmap {
        if (d is BitmapDrawable && d.bitmap != null && d.bitmap.width >= size) return d.bitmap
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        d.setBounds(0, 0, size, size)
        d.draw(c)
        return bmp
    }

    fun invalidate(pkg: String) { cache.snapshot().keys.filter { it.startsWith("$pkg|") }.forEach { cache.remove(it) } }
}
