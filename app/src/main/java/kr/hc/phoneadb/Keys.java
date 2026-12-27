package kr.hc.phoneadb;

import android.app.KeyguardManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.biometrics.BiometricManager;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyPermanentlyInvalidatedException;
import android.security.keystore.KeyProperties;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.ProviderException;
import java.security.Signature;
import java.security.UnrecoverableKeyException;
import java.security.spec.ECGenParameterSpec;

/** 지문으로만 열리는 서명 열쇠. 개인 열쇠는 기기 밖으로 나가지 않는다. */
final class Keys {
    private static final String STORE = "AndroidKeyStore", ALIAS = "allow", MADE = "keyMade";

    /** 허용할 수 없는 이유. 글은 사용자에게 그대로 보여 준다. */
    static final class Blocked extends Exception {
        private static final long serialVersionUID = 1L;

        Blocked(String why) { super(why); }
    }

    private Keys() { }

    /** 공개 열쇠(DER). 처음 한 번만 만들고, 무효가 되면 다시 만들지 않는다. */
    static synchronized byte[] publicKey(Context c) throws Blocked {
        needFinger(c);
        try {
            KeyStore ks = open();
            if (!ks.containsAlias(ALIAS)) {
                if (Ui.prefs(c).getBoolean(MADE, false)) throw changed();
                make();
                Ui.prefs(c).edit().putBoolean(MADE, true).commit();
            }
            signer(c);                              // 무효가 되었는지 확인한다
            return ks.getCertificate(ALIAS).getPublicKey().getEncoded();
        } catch (GeneralSecurityException | IOException | ProviderException | IllegalStateException e) {
            throw broken(e);
        }
    }

    /** 지문을 대야 쓸 수 있는 서명 도구 */
    static synchronized Signature signer(Context c) throws Blocked {
        needFinger(c);
        try {
            PrivateKey key = (PrivateKey) open().getKey(ALIAS, null);
            if (key == null) throw changed();
            Signature s = Signature.getInstance("SHA256withECDSA");
            s.initSign(key);
            return s;
        } catch (KeyPermanentlyInvalidatedException | UnrecoverableKeyException e) {
            throw changed();
        } catch (GeneralSecurityException | IOException | ProviderException | IllegalStateException e) {
            throw broken(e);
        }
    }

    private static Blocked changed() { return new Blocked("지문이 바뀌어 다시 등록해야 합니다."); }

    private static Blocked broken(Exception e) {
        return new Blocked("지문 열쇠를 쓸 수 없습니다(" + e.getClass().getSimpleName() + ").");
    }

    private static KeyStore open() throws GeneralSecurityException, IOException {
        KeyStore ks = KeyStore.getInstance(STORE);
        ks.load(null);
        return ks;
    }

    @SuppressWarnings("deprecation")
    private static void needFinger(Context c) throws Blocked {
        if (!c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)) {
            throw new Blocked("지문 센서가 없어 허용할 수 없습니다.");
        }
        if (!c.getSystemService(KeyguardManager.class).isDeviceSecure()) {
            throw new Blocked("화면 잠금(PIN 등)이 없어 지문 열쇠를 만들 수 없습니다.");
        }
        BiometricManager m = c.getSystemService(BiometricManager.class);
        int can = Build.VERSION.SDK_INT >= 30
                ? m.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) : m.canAuthenticate();
        if (can == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED) {
            throw new Blocked("등록된 지문이 없어 허용할 수 없습니다.");
        }
        if (can != BiometricManager.BIOMETRIC_SUCCESS) throw new Blocked("지금은 지문을 쓸 수 없습니다.");
    }

    @SuppressWarnings("deprecation")
    private static void make() throws GeneralSecurityException {
        KeyGenParameterSpec.Builder b = new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setUserAuthenticationRequired(true)
                .setInvalidatedByBiometricEnrollment(true);
        if (Build.VERSION.SDK_INT >= 30) {
            b.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG);
        } else {
            b.setUserAuthenticationValidityDurationSeconds(-1);
        }
        KeyPairGenerator g = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, STORE);
        g.initialize(b.build());
        g.generateKeyPair();
    }
}
