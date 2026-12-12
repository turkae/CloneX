package com.clonex.engine.stub

import android.content.pm.ActivityInfo

/** Manifest'te tanimli stub bilesen adlari. tools/gen_stubs.py ayni adlari uretir. */
object StubNames {
    const val PKG = "com.clonex.engine.stub"
    const val POOL = 8

    enum class ActivityMode(val suffix: String) {
        STANDARD("Standard"), SINGLE_TOP("SingleTop"), SINGLE_TASK("SingleTask"),
        SINGLE_INSTANCE("SingleInstance"), TRANSLUCENT("Translucent");

        companion object {
            fun of(launchMode: Int, translucent: Boolean): ActivityMode = when {
                translucent -> TRANSLUCENT
                launchMode == ActivityInfo.LAUNCH_SINGLE_TOP -> SINGLE_TOP
                launchMode == ActivityInfo.LAUNCH_SINGLE_TASK -> SINGLE_TASK
                launchMode == ActivityInfo.LAUNCH_SINGLE_INSTANCE -> SINGLE_INSTANCE
                else -> STANDARD
            }
        }
    }

    fun activity(index: Int, mode: ActivityMode) = "$PKG.StubActivityP$index${mode.suffix}"
    fun service(index: Int) = "$PKG.StubServiceP$index"
    fun jobService(index: Int) = "$PKG.StubJobServiceP$index"
    fun receiver(index: Int) = "$PKG.StubReceiverP$index"
    fun provider(index: Int) = "$PKG.StubProviderP$index"
    fun providerAuthority(hostPkg: String, index: Int) = "$hostPkg.vstub.p$index"

    /** "com.clonex.app:v3" -> 3 ; ana surec veya baska surec icin null. */
    fun processIndex(processName: String, hostPkg: String): Int? {
        val prefix = "$hostPkg:v"
        if (!processName.startsWith(prefix)) return null
        return processName.substring(prefix.length).toIntOrNull()?.takeIf { it in 0 until POOL }
    }

    fun isStubClass(name: String) = name.startsWith("$PKG.Stub")
}
