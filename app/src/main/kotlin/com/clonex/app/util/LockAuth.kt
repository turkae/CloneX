package com.clonex.app.util

import android.app.AlertDialog
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.clonex.app.data.VaultPrefs

/** Parmak izi / yuz (androidx.biometric) ve PIN ile kimlik dogrulama. */
object LockAuth {
    private const val AUTHENTICATORS = BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.BIOMETRIC_WEAK

    fun biometricAvailable(a: FragmentActivity) =
        BiometricManager.from(a).canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS

    fun authenticate(a: FragmentActivity, prefs: VaultPrefs, title: String, onSuccess: () -> Unit, onCancel: () -> Unit = {}) {
        if (!prefs.hasPin) { onSuccess(); return }
        if (prefs.useBiometric && biometricAvailable(a)) {
            val prompt = BiometricPrompt(a, ContextCompat.getMainExecutor(a), object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onSuccess()
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON) askPin(a, prefs, title, onSuccess, onCancel) else onCancel()
                }
            })
            prompt.authenticate(
                BiometricPrompt.PromptInfo.Builder().setTitle(title).setSubtitle("Parmak izi veya yüz ile doğrula")
                    .setAllowedAuthenticators(AUTHENTICATORS).setNegativeButtonText("PIN kullan").build(),
            )
        } else askPin(a, prefs, title, onSuccess, onCancel)
    }

    private fun askPin(a: FragmentActivity, prefs: VaultPrefs, title: String, onSuccess: () -> Unit, onCancel: () -> Unit) {
        val input = EditText(a).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = "PIN"
        }
        AlertDialog.Builder(a).setTitle(title).setView(input)
            .setPositiveButton("Aç") { _, _ ->
                if (prefs.verify(input.text.toString())) onSuccess() else {
                    Toast.makeText(a, "Yanlış PIN", Toast.LENGTH_SHORT).show(); onCancel()
                }
            }
            .setNegativeButton("İptal") { _, _ -> onCancel() }
            .setOnCancelListener { onCancel() }
            .show()
    }
}
