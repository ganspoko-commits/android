package dev.base

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.android.apksig.ApkSigner
import java.io.File
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.Date

object GameSigner {
    @Synchronized
    fun build(context:Context,root:File,spec:GameSpec,files:List<GameFile>,out:File) {
        val stage = File.createTempFile("unsigned-", ".zip",context.cacheDir)
        try {
            spec.pack(root,files,stage) { context.assets.open("player/$it") }
            val alias = "game." + spec.id
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (!store.containsAlias(alias)) {
                val params = KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                    .setKeySize(2048).setDigests(KeyProperties.DIGEST_SHA256)
                    .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                    .setCertificateNotAfter(Date(4102444800000L)).build()
                KeyPairGenerator.getInstance("RSA","AndroidKeyStore").apply {
                    initialize(params)
                    generateKeyPair()
                }
            }
            val key = store.getKey(alias,null) as PrivateKey
            val cert = store.getCertificate(alias) as X509Certificate
            val signer = ApkSigner.SignerConfig.Builder("GAME",key,listOf(cert)).build()
            ApkSigner.Builder(listOf(signer)).setInputApk(stage).setOutputApk(out)
                .setMinSdkVersion(26).setV1SigningEnabled(false).setV2SigningEnabled(true)
                .setV3SigningEnabled(false).setV4SigningEnabled(false).build().sign()
            @Suppress("DEPRECATION")
            val info = context.packageManager.getPackageArchiveInfo(out.path,android.content.pm.PackageManager.GET_SIGNATURES)
            @Suppress("DEPRECATION")
            check(info?.packageName == spec.id && info.versionCode == spec.version &&
                info.signatures?.singleOrNull()?.toByteArray()?.contentEquals(cert.encoded) == true) {
                "Android не подтвердил подпись или версию APK"
            }
        } catch (e:Exception) {
            out.delete()
            throw e
        } finally { stage.delete() }
    }
}
