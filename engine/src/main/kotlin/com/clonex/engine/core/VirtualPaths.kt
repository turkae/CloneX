package com.clonex.engine.core

import java.io.File

/**
 * Sanal alan dizin yerlesimi (saf Kotlin).
 *
 *   <hostData>/virtual/apps/<pkg>/{base.apk, split_N.apk, lib/<abi>/lib.so}      <- paylasilan kod
 *   <hostData>/virtual/space_<slot>/<pkg>/data/...                              <- /data/data/<pkg>
 *   <hostData>/virtual/space_<slot>/<pkg>/sdcard/{data,obb,media}/...           <- /sdcard/Android/{data,obb,media}/<pkg>
 */
class VirtualPaths(val hostDataDir: File) {
    val root: File = File(hostDataDir, "virtual")
    val appsDir: File = File(root, "apps")
    val stateDir: File = File(root, "state")

    fun appDir(pkg: String) = File(appsDir, pkg)
    fun baseApk(pkg: String) = File(appDir(pkg), "base.apk")
    fun libDir(pkg: String, abi: String) = File(File(appDir(pkg), "lib"), abi)
    fun appMeta(pkg: String) = File(appDir(pkg), "meta.properties")

    fun spaceDir(slot: Int) = File(root, "space_$slot")
    fun guestBase(slot: Int, pkg: String) = File(spaceDir(slot), pkg)
    fun guestData(slot: Int, pkg: String) = File(guestBase(slot, pkg), "data")
    fun guestExternal(slot: Int, pkg: String) = File(guestBase(slot, pkg), "sdcard")

    val instancesFile: File get() = File(stateDir, "instances.tsv")
    val processTableFile: File get() = File(stateDir, "proc.tbl")
    val processLockFile: File get() = File(stateDir, "proc.lock")
    /** "Kullanıcı açtı" işareti: yoksa klon arka plandan (alarm/push/job/yayın) kendiliğinden başlatılamaz. */
    val armedDir: File get() = File(stateDir, "armed")
    fun armedFile(pkg: String, slot: Int) = File(armedDir, "${slot}_$pkg")
    fun settingsFile(slot: Int, pkg: String) = File(guestBase(slot, pkg), "clone_settings.properties")

    /** Bir klonun tum standart alt dizinlerini olusturur (sistemin normalde yaptigi isi yapar). */
    fun prepareGuestDirs(slot: Int, pkg: String) {
        val d = guestData(slot, pkg)
        listOf("files", "cache", "code_cache", "databases", "shared_prefs", "no_backup", "app_webview", "app_textures")
            .forEach { File(d, it).mkdirs() }
        // GPU surucusu / HWUI sader shader onbellegini code_cache altinda acar: alt dizinleri onceden olustur.
        listOf("code_cache/com.android.skia", "code_cache/com.android.opengl_shader_cache").forEach { File(d, it).mkdirs() }
        val e = guestExternal(slot, pkg)
        listOf("data/files", "data/cache", "obb", "media").forEach { File(e, it).mkdirs() }
    }
}
