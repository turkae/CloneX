package com.clonex.engine.core

import java.io.File
import java.security.SecureRandom
import java.util.Properties

/** Klon bazli gizlilik / kimlik kalkani ayarlari. Dosyada tutulur; her surec okuyabilir. */
data class CloneSettings(
    val spoofAndroidId: Boolean = false,
    val androidId: String = "",              // bos ise ve spoofAndroidId aciksa ilk kullanimda rastgele uretilir
    val spoofDevice: Boolean = false,
    val deviceBrand: String = "samsung",
    val deviceModel: String = "SM-S918B",
    val deviceManufacturer: String = "samsung",
    val deviceName: String = "dm3q",
    val notificationMode: NotificationMode = NotificationMode.SHOW,
    val label: String = "",                  // bildirimlerde gosterilen klon adi
) {
    enum class NotificationMode { SHOW, SILENT, HIDE }

    fun toProperties(): Properties = Properties().apply {
        setProperty("spoofAndroidId", spoofAndroidId.toString())
        setProperty("androidId", androidId)
        setProperty("spoofDevice", spoofDevice.toString())
        setProperty("deviceBrand", deviceBrand)
        setProperty("deviceModel", deviceModel)
        setProperty("deviceManufacturer", deviceManufacturer)
        setProperty("deviceName", deviceName)
        setProperty("notificationMode", notificationMode.name)
        setProperty("label", label)
    }

    companion object {
        private val rnd = SecureRandom()

        fun randomAndroidId(): String {
            val b = ByteArray(8); rnd.nextBytes(b)
            return b.joinToString("") { "%02x".format(it) }
        }

        fun fromProperties(p: Properties): CloneSettings {
            val d = CloneSettings()
            return CloneSettings(
                spoofAndroidId = p.getProperty("spoofAndroidId", "false").toBoolean(),
                androidId = p.getProperty("androidId", ""),
                spoofDevice = p.getProperty("spoofDevice", "false").toBoolean(),
                deviceBrand = p.getProperty("deviceBrand", d.deviceBrand),
                deviceModel = p.getProperty("deviceModel", d.deviceModel),
                deviceManufacturer = p.getProperty("deviceManufacturer", d.deviceManufacturer),
                deviceName = p.getProperty("deviceName", d.deviceName),
                notificationMode = runCatching { NotificationMode.valueOf(p.getProperty("notificationMode", "SHOW")) }
                    .getOrDefault(NotificationMode.SHOW),
                label = p.getProperty("label", ""),
            )
        }

        fun load(file: File): CloneSettings {
            if (!file.exists()) return CloneSettings()
            return try {
                Properties().also { p -> file.inputStream().use { p.load(it) } }.let(::fromProperties)
            } catch (_: Exception) { CloneSettings() }
        }

        fun save(file: File, s: CloneSettings) {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.outputStream().use { s.toProperties().store(it, null) }
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
    }
}
