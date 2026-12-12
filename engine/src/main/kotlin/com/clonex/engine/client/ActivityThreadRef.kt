package com.clonex.engine.client

import com.clonex.engine.reflect.Refl

/** android.app.ActivityThread erisim yardimcisi. */
object ActivityThreadRef {
    val clazz: Class<*> by lazy { Class.forName("android.app.ActivityThread") }

    fun current(): Any = Refl.call(null, clazz, "currentActivityThread")
        ?: throw IllegalStateException("ActivityThread yok")

    val compatDefault: Any? by lazy {
        Refl.getStatic(Class.forName("android.content.res.CompatibilityInfo"), "DEFAULT_COMPATIBILITY_INFO")
    }
}
