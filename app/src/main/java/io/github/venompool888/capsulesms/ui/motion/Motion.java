package io.github.venompool888.capsulesms.ui.motion;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.provider.Settings;
import android.view.Choreographer;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Unified physics-based spring motion system for CapsuleSMS.
 *
 * <p>All animations across the app reference one of three centralized spring tiers matching the
 * Compose / AndroidX physics constants:
 * <ul>
 *   <li>{@link Tier#SNAPPY}: small controls, switches, press feedback (damping=0.75, stiffness=1500)</li>
 *   <li>{@link Tier#SMOOTH}: cards, screen transitions, header wave, swipe settle (damping=0.80, stiffness=400)</li>
 *   <li>{@link Tier#BOUNCY}: new content entrances, OTP pop-in, alerts (damping=0.50, stiffness=200)</li>
 * </ul>
 *
 * <p>Color-only transitions may use {@link #COLOR_TWEEN_MS} (200ms). When system reduced motion
 * ("Remove animations" / {@code ANIMATOR_DURATION_SCALE == 0f}) is active, every animation degrades
 * immediately to its target state.
 */
public final class Motion {
    public static final float PRESS_SCALE = 0.96f;
    public static final long COLOR_TWEEN_MS = 200L;

    private static final float MAX_FRAME_DT_SEC = 0.064f;
    private static final float PIXEL_VALUE_THRESHOLD = 0.5f;
    private static final float NORMALIZED_VALUE_THRESHOLD = 0.001f;

    public enum Tier {
        /** Small controls (switches, button press, toggles). */
        SNAPPY(0.75f, 1500f),
        /** Cards, panels, screen transitions, swipe settle. */
        SMOOTH(0.80f, 400f),
        /** New content entrance, OTP card pop-in, alerts. */
        BOUNCY(0.50f, 200f);

        public final float dampingRatio;
        public final float stiffness;

        Tier(float dampingRatio, float stiffness) {
            this.dampingRatio = dampingRatio;
            this.stiffness = stiffness;
        }
    }

    /** Pure-JVM analytical damped harmonic oscillator state. */
    public static final class SpringState {
        public float value;
        public float velocity;
        public boolean settled;

        public SpringState(float value, float velocity, boolean settled) {
            this.value = value;
            this.velocity = velocity;
            this.settled = settled;
        }
    }

    /**
     * Exact closed-form solver for {@code x'' + 2*zeta*w0*x' + w0^2*(x - target) = 0}.
     * Unconditionally stable for arbitrary {@code dtSeconds > 0} and preserves initial velocity.
     */
    public static final class SpringSolver {
        private SpringSolver() {}

        public static SpringState step(
                float currentValue,
                float targetValue,
                float currentVelocity,
                float dtSeconds,
                Tier tier,
                float valueThreshold) {
            return step(currentValue, targetValue, currentVelocity, dtSeconds,
                    tier.dampingRatio, tier.stiffness, valueThreshold);
        }

        public static SpringState step(
                float currentValue,
                float targetValue,
                float currentVelocity,
                float dtSeconds,
                float dampingRatio,
                float stiffness,
                float valueThreshold) {
            if (dtSeconds <= 0f) {
                return new SpringState(currentValue, currentVelocity, false);
            }
            double displacement = currentValue - targetValue;
            double velocity = currentVelocity;
            double w0 = Math.sqrt(Math.max(1e-6, stiffness));
            double zeta = Math.max(0.01, dampingRatio);
            double t = dtSeconds;

            double nextDisp;
            double nextVel;

            if (zeta < 1.0 - 1e-6) {
                // Underdamped
                double wd = w0 * Math.sqrt(1.0 - zeta * zeta);
                double alpha = zeta * w0;
                double decay = Math.exp(-alpha * t);
                double a = displacement;
                double b = (alpha * displacement + velocity) / wd;
                double cos = Math.cos(wd * t);
                double sin = Math.sin(wd * t);
                nextDisp = decay * (a * cos + b * sin);
                nextVel = decay * ((-alpha * a + wd * b) * cos + (-alpha * b - wd * a) * sin);
            } else if (zeta > 1.0 + 1e-6) {
                // Overdamped
                double s = Math.sqrt(zeta * zeta - 1.0);
                double r1 = w0 * (-zeta + s);
                double r2 = w0 * (-zeta - s);
                double c2 = (r1 * displacement - velocity) / (r1 - r2);
                double c1 = displacement - c2;
                double e1 = Math.exp(r1 * t);
                double e2 = Math.exp(r2 * t);
                nextDisp = c1 * e1 + c2 * e2;
                nextVel = c1 * r1 * e1 + c2 * r2 * e2;
            } else {
                // Critically damped
                double decay = Math.exp(-w0 * t);
                double c1 = displacement;
                double c2 = velocity + w0 * displacement;
                nextDisp = decay * (c1 + c2 * t);
                nextVel = decay * (c2 - w0 * (c1 + c2 * t));
            }

            float threshold = Math.max(1e-5f, valueThreshold);
            // Velocity threshold scales naturally with value threshold and natural frequency.
            double velocityThreshold = threshold * Math.max(20.0, w0 * 1.5);
            if (Math.abs(nextDisp) <= threshold && Math.abs(nextVel) <= velocityThreshold) {
                return new SpringState(targetValue, 0f, true);
            }
            return new SpringState((float) (targetValue + nextDisp), (float) nextVel, false);
        }
    }

    public interface FloatConsumer {
        void accept(float value);
    }

    public interface IntConsumer {
        void accept(int value);
    }

    public static final class SpringHandle implements Choreographer.FrameCallback {
        private final View owner;
        private final String key;
        private float value;
        private float target;
        private float velocity;
        private Tier tier;
        private float threshold;
        private FloatConsumer onUpdate;
        private Runnable onEnd;
        private long lastFrameNanos;
        private boolean running;

        SpringHandle(
                View owner,
                String key,
                float startValue,
                float targetValue,
                float initialVelocity,
                Tier tier,
                float threshold,
                FloatConsumer onUpdate,
                Runnable onEnd) {
            this.owner = owner;
            this.key = key;
            this.value = startValue;
            this.target = targetValue;
            this.velocity = initialVelocity;
            this.tier = tier;
            this.threshold = threshold;
            this.onUpdate = onUpdate;
            this.onEnd = onEnd;
        }

        void start() {
            if (running) return;
            running = true;
            lastFrameNanos = 0L;
            Choreographer.getInstance().postFrameCallback(this);
        }

        void retarget(
                float newTarget,
                Float overrideVelocity,
                Tier newTier,
                float newThreshold,
                FloatConsumer newOnUpdate,
                Runnable newOnEnd) {
            this.target = newTarget;
            if (overrideVelocity != null) {
                this.velocity = overrideVelocity;
            }
            this.tier = newTier;
            this.threshold = newThreshold;
            this.onUpdate = newOnUpdate;
            this.onEnd = newOnEnd;
            if (!running) {
                start();
            }
        }

        public float currentValue() {
            return value;
        }

        public float currentVelocity() {
            return velocity;
        }

        public void cancel() {
            if (!running) return;
            running = false;
            Choreographer.getInstance().removeFrameCallback(this);
            removeHandle(owner, key, this);
        }

        @Override public void doFrame(long frameTimeNanos) {
            if (!running) return;
            Context ctx = owner != null ? owner.getContext() : null;
            if (isReducedMotion(ctx)) {
                finishImmediately();
                return;
            }
            if (lastFrameNanos == 0L) {
                lastFrameNanos = frameTimeNanos;
                Choreographer.getInstance().postFrameCallback(this);
                return;
            }
            float dt = Math.min(MAX_FRAME_DT_SEC,
                    Math.max(0.001f, (frameTimeNanos - lastFrameNanos) * 1e-9f));
            lastFrameNanos = frameTimeNanos;

            SpringState next = SpringSolver.step(value, target, velocity, dt, tier, threshold);
            value = next.value;
            velocity = next.velocity;
            if (onUpdate != null) onUpdate.accept(value);

            if (next.settled) {
                running = false;
                removeHandle(owner, key, this);
                Runnable end = onEnd;
                onEnd = null;
                if (end != null) end.run();
            } else {
                Choreographer.getInstance().postFrameCallback(this);
            }
        }

        void finishImmediately() {
            running = false;
            Choreographer.getInstance().removeFrameCallback(this);
            removeHandle(owner, key, this);
            value = target;
            velocity = 0f;
            if (onUpdate != null) onUpdate.accept(value);
            Runnable end = onEnd;
            onEnd = null;
            if (end != null) end.run();
        }
    }

    private static final WeakHashMap<View, Map<String, SpringHandle>> ACTIVE_SPRINGS =
            new WeakHashMap<>();
    private static final WeakHashMap<View, Map<String, ValueAnimator>> ACTIVE_COLORS =
            new WeakHashMap<>();
    private static final WeakHashMap<View, Boolean> DETACH_OBSERVED = new WeakHashMap<>();

    private Motion() {}

    /**
     * Checks system reduced-motion settings reactively: returns true when
     * {@code Settings.Global.ANIMATOR_DURATION_SCALE == 0f} or
     * {@link ValueAnimator#areAnimatorsEnabled()} is false.
     */
    public static boolean isReducedMotion(Context context) {
        if (!ValueAnimator.areAnimatorsEnabled()) return true;
        if (context == null) return false;
        try {
            float scale = Settings.Global.getFloat(
                    context.getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE,
                    1f);
            return scale == 0f;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    public static boolean isEnabled(Context context) {
        return !isReducedMotion(context);
    }

    public static boolean isEnabled() {
        return !isReducedMotion(null);
    }

    private static void ensureDetachCleanup(View owner) {
        if (owner == null || DETACH_OBSERVED.containsKey(owner)) return;
        DETACH_OBSERVED.put(owner, Boolean.TRUE);
        owner.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {}
            @Override public void onViewDetachedFromWindow(View v) {
                cancelAll(v);
            }
        });
    }

    private static void removeHandle(View owner, String key, SpringHandle handle) {
        if (owner == null) return;
        Map<String, SpringHandle> map = ACTIVE_SPRINGS.get(owner);
        if (map != null && map.get(key) == handle) {
            map.remove(key);
        }
    }

    public static void cancel(View owner, String key) {
        if (owner == null) return;
        Map<String, SpringHandle> springs = ACTIVE_SPRINGS.get(owner);
        if (springs != null) {
            SpringHandle handle = springs.remove(key);
            if (handle != null) handle.cancel();
        }
        Map<String, ValueAnimator> colors = ACTIVE_COLORS.get(owner);
        if (colors != null) {
            ValueAnimator anim = colors.remove(key);
            if (anim != null) anim.cancel();
        }
    }

    public static void cancelAll(View owner) {
        if (owner == null) return;
        Map<String, SpringHandle> springs = ACTIVE_SPRINGS.remove(owner);
        if (springs != null) {
            for (SpringHandle handle : springs.values()) {
                handle.running = false;
                Choreographer.getInstance().removeFrameCallback(handle);
            }
            springs.clear();
        }
        Map<String, ValueAnimator> colors = ACTIVE_COLORS.remove(owner);
        if (colors != null) {
            for (ValueAnimator anim : colors.values()) {
                anim.cancel();
            }
            colors.clear();
        }
    }

    /**
     * Starts or seamlessly retargets a physics spring bound to {@code (owner, key)}.
     * When {@code overrideVelocity} is null and a spring is already running for {@code key},
     * the existing value and velocity are preserved for smooth mid-flight retargeting.
     */
    public static SpringHandle springValue(
            View owner,
            String key,
            float startValue,
            float targetValue,
            Float overrideVelocity,
            Tier tier,
            float threshold,
            FloatConsumer onUpdate,
            Runnable onEnd) {
        Context ctx = owner != null ? owner.getContext() : null;
        if (isReducedMotion(ctx)) {
            cancel(owner, key);
            if (onUpdate != null) onUpdate.accept(targetValue);
            if (onEnd != null) onEnd.run();
            return null;
        }
        if (owner != null) {
            ensureDetachCleanup(owner);
            Map<String, SpringHandle> map = ACTIVE_SPRINGS.get(owner);
            if (map == null) {
                map = new HashMap<>();
                ACTIVE_SPRINGS.put(owner, map);
            }
            SpringHandle existing = map.get(key);
            if (existing != null && existing.running) {
                existing.retarget(targetValue, overrideVelocity, tier, threshold, onUpdate, onEnd);
                return existing;
            }
            float initVel = overrideVelocity != null ? overrideVelocity : 0f;
            SpringHandle handle = new SpringHandle(
                    owner, key, startValue, targetValue, initVel, tier, threshold, onUpdate, onEnd);
            map.put(key, handle);
            handle.start();
            return handle;
        }
        float initVel = overrideVelocity != null ? overrideVelocity : 0f;
        SpringHandle detached = new SpringHandle(
                null, key, startValue, targetValue, initVel, tier, threshold, onUpdate, onEnd);
        detached.start();
        return detached;
    }

    /** Standalone spring not bound to a View (e.g. a Drawable). Caller cancels if replaced. */
    public static SpringHandle springDetached(
            Context context,
            float startValue,
            float targetValue,
            float initialVelocity,
            Tier tier,
            float threshold,
            FloatConsumer onUpdate,
            Runnable onEnd) {
        if (isReducedMotion(context)) {
            if (onUpdate != null) onUpdate.accept(targetValue);
            if (onEnd != null) onEnd.run();
            return null;
        }
        SpringHandle handle = new SpringHandle(
                null, "detached", startValue, targetValue, initialVelocity,
                tier, threshold, onUpdate, onEnd);
        handle.start();
        return handle;
    }

    public static void springScale(View view, float targetScale, Tier tier) {
        springScale(view, targetScale, tier, null, null);
    }

    public static void springScale(
            View view, float targetScale, Tier tier, Float initialVelocity, Runnable onEnd) {
        if (view == null) return;
        springValue(view, "scale", view.getScaleX(), targetScale, initialVelocity, tier,
                NORMALIZED_VALUE_THRESHOLD, s -> {
                    view.setScaleX(s);
                    view.setScaleY(s);
                }, onEnd);
    }

    public static void springAlpha(View view, float targetAlpha, Tier tier, Runnable onEnd) {
        if (view == null) return;
        springValue(view, "alpha", view.getAlpha(), targetAlpha, null, tier,
                NORMALIZED_VALUE_THRESHOLD, a -> view.setAlpha(Math.max(0f, Math.min(1f, a))),
                onEnd);
    }

    public static void springTranslationX(
            View view, float targetPx, Tier tier, Float initialVelocityPxPerSec, Runnable onEnd) {
        if (view == null) return;
        springValue(view, "tx", view.getTranslationX(), targetPx, initialVelocityPxPerSec, tier,
                PIXEL_VALUE_THRESHOLD, view::setTranslationX, onEnd);
    }

    public static void springTranslationY(
            View view, float targetPx, Tier tier, Float initialVelocityPxPerSec, Runnable onEnd) {
        if (view == null) return;
        springValue(view, "ty", view.getTranslationY(), targetPx, initialVelocityPxPerSec, tier,
                PIXEL_VALUE_THRESHOLD, view::setTranslationY, onEnd);
    }

    /**
     * Attaches unified tactile press feedback: scales to {@link #PRESS_SCALE} (0.96f) on press
     * and springs back to 1.0f with {@link Tier#SNAPPY} on release/cancel.
     */
    @SuppressLint("ClickableViewAccessibility")
    public static void attachPressScale(View view) {
        if (view == null) return;
        view.setOnTouchListener((v, event) -> {
            handlePressScaleEvent(v, event);
            return false;
        });
    }

    /** Reusable press-scale handler for views that combine touch listeners (e.g. swipe rows). */
    public static void handlePressScaleEvent(View v, MotionEvent event) {
        if (v == null || !v.isEnabled()) return;
        if (isReducedMotion(v.getContext())) {
            if (v.getScaleX() != 1f || v.getScaleY() != 1f) {
                v.setScaleX(1f);
                v.setScaleY(1f);
            }
            return;
        }
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            springScale(v, PRESS_SCALE, Tier.SNAPPY);
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            springScale(v, 1f, Tier.SNAPPY);
        }
    }

    /** Subtle restrained spring pulse (e.g., send confirmation, selection toggle, OTP copy). */
    public static void pulse(View view, Tier tier) {
        if (view == null || isReducedMotion(view.getContext())) return;
        float startScale = tier == Tier.BOUNCY ? 0.94f : 0.96f;
        float impulseVel = tier == Tier.BOUNCY ? 1.8f : 1.4f;
        view.setScaleX(startScale);
        view.setScaleY(startScale);
        springScale(view, 1f, tier, impulseVel, null);
    }

    /**
     * Restrained pop-in entrance using {@link Tier#BOUNCY} (for new OTP cards, badges, banners).
     */
    public static void popIn(View view, float startScale, float startOffsetYPx) {
        if (view == null) return;
        if (isReducedMotion(view.getContext())) {
            view.setAlpha(1f);
            view.setScaleX(1f);
            view.setScaleY(1f);
            view.setTranslationY(0f);
            return;
        }
        view.setAlpha(0f);
        view.setScaleX(startScale);
        view.setScaleY(startScale);
        view.setTranslationY(startOffsetYPx);
        springAlpha(view, 1f, Tier.SMOOTH, null);
        springScale(view, 1f, Tier.BOUNCY, 0.6f, null);
        if (startOffsetYPx != 0f) {
            springTranslationY(view, 0f, Tier.BOUNCY, 0f, null);
        }
    }

    /**
     * Allowed color transition exception: 200ms ARGB tween, snapping immediately under reduced motion.
     */
    public static ValueAnimator animateColor(
            View owner, String key, int fromColor, int toColor, IntConsumer onUpdate) {
        if (fromColor == toColor) {
            if (onUpdate != null) onUpdate.accept(toColor);
            return null;
        }
        Context ctx = owner != null ? owner.getContext() : null;
        if (isReducedMotion(ctx)) {
            cancel(owner, key);
            if (onUpdate != null) onUpdate.accept(toColor);
            return null;
        }
        if (owner != null) {
            ensureDetachCleanup(owner);
            Map<String, ValueAnimator> map = ACTIVE_COLORS.get(owner);
            if (map == null) {
                map = new HashMap<>();
                ACTIVE_COLORS.put(owner, map);
            }
            ValueAnimator prev = map.remove(key);
            if (prev != null) prev.cancel();
            ValueAnimator anim = ValueAnimator.ofArgb(fromColor, toColor);
            anim.setDuration(COLOR_TWEEN_MS);
            anim.addUpdateListener(a -> {
                if (onUpdate != null) onUpdate.accept((Integer) a.getAnimatedValue());
            });
            map.put(key, anim);
            anim.start();
            return anim;
        }
        ValueAnimator anim = ValueAnimator.ofArgb(fromColor, toColor);
        anim.setDuration(COLOR_TWEEN_MS);
        anim.addUpdateListener(a -> {
            if (onUpdate != null) onUpdate.accept((Integer) a.getAnimatedValue());
        });
        anim.start();
        return anim;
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
