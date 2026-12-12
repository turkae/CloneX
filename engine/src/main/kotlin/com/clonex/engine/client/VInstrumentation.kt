package com.clonex.engine.client

import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.PersistableBundle
import com.clonex.engine.intent.IntentRewriter
import com.clonex.engine.reflect.Refl
import java.lang.reflect.Modifier

/**
 * ActivityThread.mInstrumentation yerine gecer:
 *  - newApplication: klon Application'i olusmadan once ContextImpl paket adlarini ana pakete esler.
 *  - callActivityOnCreate: etkinlik baglamini duzeltir.
 *  - callActivityOnNewIntent: stub intent'i gercek klon intent'ine cevirir.
 */
class VInstrumentation(private val base: Instrumentation) : Instrumentation() {
    init {
        // Orijinal Instrumentation durumunu (mThread, mMessageQueue, ...) kopyala.
        for (f in Instrumentation::class.java.declaredFields) {
            if (Modifier.isStatic(f.modifiers)) continue
            try { f.isAccessible = true; f.set(this, f.get(base)) } catch (_: Throwable) {}
        }
    }

    override fun newApplication(cl: ClassLoader?, className: String?, context: Context?): Application {
        ContextFixer.fix(context)
        return base.newApplication(cl, className, context)
    }

    override fun callActivityOnCreate(activity: Activity, icicle: Bundle?) {
        ContextFixer.fix(activity)
        base.callActivityOnCreate(activity, icicle)
    }

    override fun callActivityOnCreate(activity: Activity, icicle: Bundle?, persistentState: PersistableBundle?) {
        ContextFixer.fix(activity)
        base.callActivityOnCreate(activity, icicle, persistentState)
    }

    override fun callActivityOnNewIntent(activity: Activity, intent: Intent?) {
        val real = IntentRewriter.unwrap(intent, VClient.classLoader)?.target?.also { it.setExtrasClassLoader(VClient.classLoader) }
        base.callActivityOnNewIntent(activity, real ?: intent)
    }

    companion object {
        fun install() {
            val at = ActivityThreadRef.current()
            val orig = Refl.get(at, ActivityThreadRef.clazz, "mInstrumentation") as? Instrumentation ?: return
            if (orig is VInstrumentation) return
            Refl.set(at, ActivityThreadRef.clazz, "mInstrumentation", VInstrumentation(orig))
        }
    }
}
