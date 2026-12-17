package com.vaultsemplice.safe;

import android.app.Activity;
import android.content.Context;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.CancellationSignal;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyPermanentlyInvalidatedException;
import android.security.keystore.KeyProperties;
import android.security.keystore.StrongBoxUnavailableException;

import java.security.KeyStore;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Keys that never leave this phone (Android Keystore, in the secure chip when there is one).
 *   vsafe-device: second lock of the PIN and pattern copies (no fingerprint needed);
 *   vsafe-bio:    usable only right after a strong fingerprint or face check, destroyed by Android
 *                 when a new fingerprint is added.
 */
final class Device implements Keyring.DeviceBinder {
    static final String DEVICE_ALIAS = "vsafe-device";
    static final String BIO_ALIAS = "vsafe-bio";
    private static final String STORE = "AndroidKeyStore";

    @Override
    public byte[] seal(byte[] data) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key(DEVICE_ALIAS, false));
        return VaultKdf.concat(c.getIV(), c.doFinal(data));
    }

    @Override
    public byte[] open(byte[] data) throws Exception {
        SecretKey k = existing(DEVICE_ALIAS);
        if (k == null) throw new IllegalStateException("no device key");
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, k, new GCMParameterSpec(128, Arrays.copyOf(data, 12)));
        return c.doFinal(data, 12, data.length - 12);
    }

    private static SecretKey existing(String alias) throws Exception {
        KeyStore ks = KeyStore.getInstance(STORE);
        ks.load(null);
        return (SecretKey) ks.getKey(alias, null);
    }

    private static SecretKey key(String alias, boolean bio) throws Exception {
        SecretKey k = existing(alias);
        if (k != null) return k;
        return generate(alias, bio);
    }

    private static SecretKey generate(String alias, boolean bio) throws Exception {
        try {
            return generate(alias, bio, true);
        } catch (StrongBoxUnavailableException e) {
            return generate(alias, bio, false);
        } catch (java.security.ProviderException e) {
            return generate(alias, bio, false);
        }
    }

    private static SecretKey generate(String alias, boolean bio, boolean strongBox) throws Exception {
        KeyGenParameterSpec.Builder b = new KeyGenParameterSpec.Builder(alias,
            KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true);
        if (strongBox) b.setIsStrongBoxBacked(true);
        if (bio) {
            b.setUserAuthenticationRequired(true)
                .setInvalidatedByBiometricEnrollment(true)
                .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG);
        }
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE);
        g.init(b.build());
        return g.generateKey();
    }

    static void delete(String alias) {
        try {
            KeyStore ks = KeyStore.getInstance(STORE);
            ks.load(null);
            ks.deleteEntry(alias);
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------------ biometrics

    /** 0 = usable, 1 = no fingerprint or face enrolled, 2 = no strong sensor. */
    static int bioState(Context ctx) {
        BiometricManager m = ctx.getSystemService(BiometricManager.class);
        if (m == null) return 2;
        int r = m.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG);
        if (r == BiometricManager.BIOMETRIC_SUCCESS) return 0;
        if (r == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED) return 1;
        return 2;
    }

    /** A cipher for a new biometric copy (a fresh key replaces the old one). */
    static Cipher bioEncryptCipher() throws Exception {
        delete(BIO_ALIAS);
        SecretKey k = generate(BIO_ALIAS, true);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, k);
        return c;
    }

    /** Null when the key is gone (a fingerprint was added or removed): the copy must be made again. */
    static Cipher bioDecryptCipher(byte[] iv) throws Exception {
        SecretKey k = existing(BIO_ALIAS);
        if (k == null) return null;
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        try {
            c.init(Cipher.DECRYPT_MODE, k, new GCMParameterSpec(128, iv));
        } catch (KeyPermanentlyInvalidatedException e) {
            delete(BIO_ALIAS);
            return null;
        }
        return c;
    }

    interface BioResult {
        void ok(Cipher cipher);

        /** cancelled = the person closed the prompt or chose another method. */
        void fail(String message, boolean cancelled);
    }

    static CancellationSignal prompt(Activity activity, String title, String subtitle, String cancelLabel, Cipher cipher, BioResult result) {
        CancellationSignal cancel = new CancellationSignal();
        BiometricPrompt prompt = new BiometricPrompt.Builder(activity)
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .setNegativeButton(cancelLabel, activity.getMainExecutor(), (d, w) -> result.fail(null, true))
            .setConfirmationRequired(false)
            .build();
        prompt.authenticate(new BiometricPrompt.CryptoObject(cipher), cancel, activity.getMainExecutor(),
            new BiometricPrompt.AuthenticationCallback() {
                @Override
                public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) {
                    result.ok(r.getCryptoObject().getCipher());
                }

                @Override
                public void onAuthenticationError(int code, CharSequence message) {
                    boolean cancelled = code == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED
                        || code == BiometricPrompt.BIOMETRIC_ERROR_CANCELED;
                    result.fail(message == null ? null : message.toString(), cancelled);
                }
            });
        return cancel;
    }
}
