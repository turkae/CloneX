package com.clonex.engine.pm

import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo

enum class ComponentKind { ACTIVITY, SERVICE, RECEIVER, PROVIDER }

class ParsedComponent(
    val name: String,
    val kind: ComponentKind,
    val filters: List<IntentFilter>,
    val targetActivity: String? = null,
)

/** Slottan bagimsiz, APK'dan ayristirilmis paket modeli. */
class VPackage(
    val packageName: String,
    /** PackageParser sonucu (getPackageArchiveInfo): bilesenler, izinler, imzalar. Degistirilmez; kopyalanarak kullanilir. */
    val archiveInfo: PackageInfo,
    val baseAppInfo: ApplicationInfo,
    val components: Map<ComponentKind, List<ParsedComponent>>,
    val launcherActivity: String?,
    /** split_1.apk, split_2.apk ... dosyalarinin manifest `split` adlari (ayni sira). */
    val splitNames: List<String?> = emptyList(),
    /** Manifestteki <uses-library> adlari. */
    val usesLibraries: List<String> = emptyList(),
) {
    fun component(kind: ComponentKind, name: String): ParsedComponent? = components[kind]?.firstOrNull { it.name == name }
}

/** Kurulu (sanal) uygulama meta verisi: meta.properties dosyasinda saklanir. */
data class VAppMeta(
    val pkg: String,
    val label: String,
    val versionName: String,
    val versionCode: Long,
    val abi: String,
    val installedAt: Long,
    val sizeBytes: Long,
    val splitCount: Int,
)
