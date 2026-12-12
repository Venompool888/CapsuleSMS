package io.github.venompool888.capsulesms;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;

/** Shared motion curves, reduced-motion checks, press springs, and haptic cues for CapsuleSMS. */
public final class UiMotion {
    public static final Interpolator EMPHASIZED_DECEL = new PathInterpolator(0.05f, 0.7f, 0.1f, 1.0f);
    public static final Interpolator EMPHASIZED_ACCEL = new PathInterpolator(0.3f, 0.0f, 0.8f, 0.15f);
    public static final Interpolator STANDARD_DECEL = new PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f);

    public static final long DURATION_QUICK = 90L;
    public static final long DURATION_STANDARD = 130L;
    public static final long DURATION_EMPHASIZED = 170L;

    private UiMotion() {}

    public static boolean isEnabled() {
        return ValueAnimator.areAnimatorsEnabled();
    }

    @SuppressLint("ClickableViewAccessibility")
    public static void attachPressScale(View view, float pressedScale) {
        if (view == null) return;
        final float clamped = Math.max(pressedScale, 0.975f);
        view.setOnTouchListener((v, event) -> {
            if (!v.isEnabled() || !isEnabled()) return false;
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                v.animate().cancel();
                v.animate()
                        .scaleX(clamped)
                        .scaleY(clamped)
                        .setDuration(65L)
                        .setInterpolator(STANDARD_DECEL)
                        .start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                v.animate().cancel();
                v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(110L)
                        .setInterpolator(STANDARD_DECEL)
                        .start();
            }
            return false;
        });
    }

    public static void pulsePop(View view, float peakScale) {
        if (view == null || !isEnabled()) return;
        float clamped = Math.min(peakScale, 1.02f);
        view.animate().cancel();
        view.animate()
                .scaleX(clamped)
                .scaleY(clamped)
                .setDuration(70L)
                .setInterpolator(STANDARD_DECEL)
                .withEndAction(() -> view.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(90L)
                        .setInterpolator(STANDARD_DECEL)
                        .start())
                .start();
    }

    public static void performTick(View view) {
        if (view != null) {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
    }

    public static void performConfirm(View view) {
        if (view != null) {
            view.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
        }
    }
}
