package com.clonex.app.util

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.clonex.app.LaunchActivity
import com.clonex.app.data.CloneEntity

/** ShortcutManagerCompat ile klonu ana ekrana sabitler (kamuflaj aciksa gizli ad/simge ile). */
object Shortcuts {
    fun id(e: CloneEntity) = "clone_${e.pkg}_${e.slot}"

    private fun info(ctx: Context, e: CloneEntity): ShortcutInfoCompat {
        val intent = Intent(ctx, LaunchActivity::class.java).setAction(Intent.ACTION_VIEW)
            .putExtra(LaunchActivity.EXTRA_PKG, e.pkg).putExtra(LaunchActivity.EXTRA_SLOT, e.slot)
        val label = Camouflage.label(e.name, e.camouflage)
        return ShortcutInfoCompat.Builder(ctx, id(e))
            .setShortLabel(label).setLongLabel(label)
            .setIcon(IconCompat.createWithBitmap(IconStore.get(ctx, e.pkg, e.camouflage)))
            .setIntent(intent).build()
    }

    fun isSupported(ctx: Context) = ShortcutManagerCompat.isRequestPinShortcutSupported(ctx)

    /** Kullaniciya sabitleme istegini gosterir; destek yoksa false. */
    fun pin(ctx: Context, e: CloneEntity): Boolean =
        isSupported(ctx) && ShortcutManagerCompat.requestPinShortcut(ctx, info(ctx, e), null)

    /** Ad/kamuflaj degisince mevcut sabit kisayollari gunceller. */
    fun refresh(ctx: Context, e: CloneEntity) {
        try { ShortcutManagerCompat.updateShortcuts(ctx, listOf(info(ctx, e))) } catch (_: Throwable) {}
    }

    fun remove(ctx: Context, e: CloneEntity) {
        try { ShortcutManagerCompat.disableShortcuts(ctx, listOf(id(e)), "Klon silindi") } catch (_: Throwable) {}
    }
}
