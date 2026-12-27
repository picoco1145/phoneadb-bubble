package kr.hc.phoneadb;

import android.app.Activity;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import kr.hc.phoneadb.core.PhoneState;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Signature;

/** 지문 창을 띄우는 투명한 화면. 지문이 맞아야만 서명이 만들어지고, 서명이 있어야만 허용을 보낸다. */
public final class ConfirmActivity extends Activity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final CancellationSignal cancel = new CancellationSignal();
    private PhoneState.Confirm confirm;
    private long until;
    private boolean asked;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        BubbleService s = BubbleService.me;
        PhoneState.Confirm c = s == null || s.state == null ? null : s.state.confirm;
        if (saved != null || c == null || !c.id.equals(getIntent().getStringExtra("id"))) {
            finish();
            return;
        }
        confirm = c;
        until = SystemClock.elapsedRealtime() + c.left * 1000L;
        ui.postDelayed(() -> end("시간이 지나 허용하지 않았습니다."), c.left * 1000L);
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (!focus || asked || confirm == null || isFinishing()) return;
        asked = true;
        if (BubbleService.me != null) BubbleService.me.hide(true);
        ask();
    }

    @Override protected void onStop() {
        super.onStop();
        end(null);
    }

    @Override protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        if (asked && BubbleService.me != null) BubbleService.me.hide(false);
        super.onDestroy();
    }

    private void end(String say) {
        if (isFinishing()) return;
        if (say != null && BubbleService.me != null) BubbleService.me.toast(say);
        finish();
        cancel.cancel();
    }

    private void ask() {
        Signature signer;
        try {
            signer = Keys.signer(this);
        } catch (Keys.Blocked e) {
            if (BubbleService.me != null) BubbleService.me.keyBroken(e.getMessage());
            end(e.getMessage());
            return;
        }
        BiometricPrompt.Builder b = new BiometricPrompt.Builder(this)
                .setTitle("허용하려면 지문을 대세요")
                .setSubtitle(confirm.riskKo)
                .setDescription(confirm.what)
                .setNegativeButton("취소", getMainExecutor(), (d, w) -> end(null));
        if (Build.VERSION.SDK_INT >= 30) b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG);
        b.build().authenticate(new BiometricPrompt.CryptoObject(signer), cancel, getMainExecutor(),
                new BiometricPrompt.AuthenticationCallback() {
                    @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) { sign(r.getCryptoObject()); }

                    @Override public void onAuthenticationError(int code, CharSequence why) {
                        boolean quiet = code == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED
                                || code == BiometricPrompt.BIOMETRIC_ERROR_CANCELED;
                        end(quiet ? null : why.toString());
                    }
                });
    }

    private void sign(BiometricPrompt.CryptoObject got) {
        BubbleService s = BubbleService.me;
        if (isFinishing() || s == null) return;
        if (SystemClock.elapsedRealtime() >= until) {
            end("시간이 지나 허용하지 않았습니다.");
            return;
        }
        try {
            Signature signer = got.getSignature();
            signer.update(s.allowText(confirm).getBytes(StandardCharsets.UTF_8));
            s.allow(confirm, signer.sign());
            end(null);
        } catch (GeneralSecurityException e) {
            end("서명을 만들지 못해 허용하지 않았습니다.");
        }
    }
}
