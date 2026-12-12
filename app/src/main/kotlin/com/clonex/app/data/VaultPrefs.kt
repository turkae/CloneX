package com.clonex.app.data

import android.content.Context
import com.clonex.app.util.PinHasher

/** Kasa kilidi ayarlari. PIN yalnizca tuzlu PBKDF2 ozeti olarak saklanir. */
class VaultPrefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("vault", Context.MODE_PRIVATE)

    val hasPin: Boolean get() = sp.contains("pin_hash")
    var lockApp: Boolean
        get() = sp.getBoolean("lock_app", false) && hasPin
        set(v) { sp.edit().putBoolean("lock_app", v).apply() }
    var useBiometric: Boolean
        get() = sp.getBoolean("biometric", true)
        set(v) { sp.edit().putBoolean("biometric", v).apply() }

    fun setPin(pin: String) {
        val salt = PinHasher.newSalt()
        sp.edit().putString("pin_salt", salt).putString("pin_hash", PinHasher.hash(pin, salt)).apply()
    }

    fun clearPin() { sp.edit().remove("pin_salt").remove("pin_hash").putBoolean("lock_app", false).apply() }

    fun verify(pin: String): Boolean {
        val salt = sp.getString("pin_salt", null) ?: return false
        val h = sp.getString("pin_hash", null) ?: return false
        return PinHasher.verify(pin, salt, h)
    }
}
