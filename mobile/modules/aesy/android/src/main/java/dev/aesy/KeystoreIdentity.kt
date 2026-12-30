package dev.aesy

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Calendar
import java.util.Date
import javax.security.auth.x500.X500Principal

object KeystoreIdentity {
    private const val STORE = "AndroidKeyStore"
    private const val ALIAS = "aesy_identity_ec"
    private const val PREFS = "aesy_identity"
    private const val KEY_ID = "device_id"

    fun loadOrCreate(context: Context): IdentityMaterial {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val existingId = prefs.getString(KEY_ID, null)
        val id = if (existingId != null && existingId.length == 32 && existingId.all { it in '0'..'9' || it in 'a'..'f' }) {
            existingId
        } else {
            randomHexId().also { prefs.edit().putString(KEY_ID, it).commit() }
        }

        val ks = KeyStore.getInstance(STORE).apply { load(null) }
        val entry = ks.getEntry(ALIAS, null) as? KeyStore.PrivateKeyEntry
        val (privateKey, cert) = if (entry != null && entry.certificate is X509Certificate && extractCn(entry.certificate as X509Certificate) == id) {
            entry.privateKey to (entry.certificate as X509Certificate)
        } else {
            if (ks.containsAlias(ALIAS)) ks.deleteEntry(ALIAS)
            generate(id)
        }

        val given = Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
        val name = (given?.takeIf { it.isNotBlank() } ?: Build.MODEL?.takeIf { it.isNotBlank() })?.take(32) ?: "Android"
        val kind = if (isTablet(context)) "tablet" else "phone"
        return IdentityMaterial(id, name, kind, privateKey, cert)
    }

    private fun generate(id: String): Pair<PrivateKey, X509Certificate> {
        val notBefore = Calendar.getInstance().apply { add(Calendar.YEAR, -1) }.time
        val notAfter = Calendar.getInstance().apply { add(Calendar.YEAR, 10) }.time
        val serial = BigInteger(128, SecureRandom()).abs().max(BigInteger.ONE)
        val subject = X500Principal("CN=$id, OU=KDE Connect, O=KDE")

        // Conscrypt puede pedir NONE o SHA-2 según la suite negociada en TLS 1.2/1.3.
        val spec = KeyGenParameterSpec.Builder(
            ALIAS,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY,
        )
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(
                KeyProperties.DIGEST_NONE,
                KeyProperties.DIGEST_SHA256,
                KeyProperties.DIGEST_SHA384,
                KeyProperties.DIGEST_SHA512,
            )
            .setCertificateSubject(subject)
            .setCertificateSerialNumber(serial)
            .setCertificateNotBefore(notBefore)
            .setCertificateNotAfter(notAfter)
            .build()

        val kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, STORE)
        kpg.initialize(spec)
        kpg.generateKeyPair()

        val ks = KeyStore.getInstance(STORE).apply { load(null) }
        val entry = ks.getEntry(ALIAS, null) as KeyStore.PrivateKeyEntry
        return entry.privateKey to (entry.certificate as X509Certificate)
    }

    private fun isTablet(context: Context): Boolean {
        val smallestWidth = context.resources.configuration.smallestScreenWidthDp
        return smallestWidth >= 600
    }
}
