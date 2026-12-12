package io.github.venompool888.capsulesms.ui.motion;

import android.annotation.SuppressLint;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewParent;

/**
 * Horizontal left-swipe-to-delete gesture controller with {@link VelocityTracker} inertia.
 *
 * <p>Integrates cleanly with clickable/long-clickable rows inside {@code ListView}:
 * <ul>
 *   <li>Preserves native vertical scrolling (only locks parent interception on clear horizontal left drag).</li>
 *   <li>Combines with unified {@code 0.96f} {@link Motion.Tier#SNAPPY} press scale when tapping.</li>
 *   <li>Applies restrained rubber-band resistance past the delete threshold.</li>
 *   <li>On release, drives {@code translationX} with {@link Motion.Tier#SMOOTH} preserving the
 *       gesture's exact release {@code initialVelocity} (never instant snap-back).</li>
 * </ul>
 */
public final class SwipeToDeleteTouchHelper implements View.OnTouchListener {
    public interface SwipeCallback {
        /**
         * Called when the user completes a left swipe past threshold or with sufficient fling velocity.
         *
         * @param resetRow invoke if the user cancels deletion to smoothly spring the row back to rest
         */
        void onSwipeToDelete(Runnable resetRow);
    }

    private final View card;
    private final View revealBackdrop;
    private final View revealContent;
    private final SwipeCallback callback;
    private final int touchSlop;
    private final float triggerPx;
    private final float maxDragPx;
    private final float flingVelocityThresholdPxPerSec;

    private VelocityTracker velocityTracker;
    private float downRawX;
    private float downRawY;
    private float startTranslationX;
    private boolean dragging;
    private boolean thresholdCrossed;

    private SwipeToDeleteTouchHelper(
            View card,
            View revealBackdrop,
            View revealContent,
            SwipeCallback callback) {
        this.card = card;
        this.revealBackdrop = revealBackdrop;
        this.revealContent = revealContent;
        this.callback = callback;
        float density = card.getResources().getDisplayMetrics().density;
        this.touchSlop = ViewConfiguration.get(card.getContext()).getScaledTouchSlop();
        this.triggerPx = 88f * density;
        this.maxDragPx = 148f * density;
        this.flingVelocityThresholdPxPerSec = 520f * density;
    }

    @SuppressLint("ClickableViewAccessibility")
    public static SwipeToDeleteTouchHelper attach(
            View card,
            View revealBackdrop,
            View revealContent,
            SwipeCallback callback) {
        SwipeToDeleteTouchHelper helper = new SwipeToDeleteTouchHelper(
                card, revealBackdrop, revealContent, callback);
        card.setOnTouchListener(helper);
        return helper;
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouch(View v, MotionEvent event) {
        int action = event.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                Motion.cancel(card, "tx");
                downRawX = event.getRawX();
                downRawY = event.getRawY();
                startTranslationX = card.getTranslationX();
                dragging = false;
                thresholdCrossed = false;
                recycleTracker();
                velocityTracker = VelocityTracker.obtain();
                trackRaw(event);
                Motion.handlePressScaleEvent(card, event);
                return false;
            }
            case MotionEvent.ACTION_MOVE: {
                trackRaw(event);
                float dx = event.getRawX() - downRawX;
                float dy = event.getRawY() - downRawY;
                if (!dragging) {
                    if (dx < -touchSlop && Math.abs(dx) > Math.abs(dy) * 1.25f) {
                        dragging = true;
                        ViewParent parent = card.getParent();
                        if (parent != null) parent.requestDisallowInterceptTouchEvent(true);
                        card.cancelLongPress();
                        card.setPressed(false);
                        Motion.springScale(card, 1f, Motion.Tier.SNAPPY);
                    } else {
                        return false;
                    }
                }
                float rawOffset = startTranslationX + (dx + touchSlop);
                float clamped = applyResistance(rawOffset);
                card.setTranslationX(clamped);
                updateBackdrop(clamped);
                boolean pastTrigger = clamped <= -triggerPx;
                if (pastTrigger && !thresholdCrossed) {
                    thresholdCrossed = true;
                    Motion.performTick(card);
                } else if (!pastTrigger && thresholdCrossed) {
                    thresholdCrossed = false;
                }
                return true;
            }
            case MotionEvent.ACTION_UP: {
                if (!dragging) {
                    Motion.handlePressScaleEvent(card, event);
                    recycleTracker();
                    return false;
                }
                trackRaw(event);
                float vx = computeVelocityX();
                recycleTracker();
                dragging = false;
                finishDrag(vx);
                return true;
            }
            case MotionEvent.ACTION_CANCEL: {
                float vx = computeVelocityX();
                recycleTracker();
                Motion.handlePressScaleEvent(card, event);
                boolean wasDragging = dragging;
                dragging = false;
                if (wasDragging || card.getTranslationX() != 0f) {
                    springBack(vx);
                }
                return false;
            }
            default:
                return false;
        }
    }

    private void finishDrag(float releaseVelocityX) {
        float currentX = card.getTranslationX();
        boolean triggered = currentX <= -triggerPx
                || (currentX <= -triggerPx * 0.45f && releaseVelocityX <= -flingVelocityThresholdPxPerSec);
        if (triggered) {
            Motion.performConfirm(card);
            // Carry release velocity into a smooth settle at the revealed hold offset while confirming.
            Motion.springValue(
                    card,
                    "tx",
                    currentX,
                    -triggerPx,
                    releaseVelocityX,
                    Motion.Tier.SMOOTH,
                    0.5f,
                    tx -> {
                        card.setTranslationX(tx);
                        updateBackdrop(tx);
                    },
                    null);
            if (callback != null) {
                callback.onSwipeToDelete(() -> springBack(0f));
            }
        } else {
            springBack(releaseVelocityX);
        }
    }

    public void springBack(float initialVelocityX) {
        Motion.springValue(
                card,
                "tx",
                card.getTranslationX(),
                0f,
                initialVelocityX,
                Motion.Tier.SMOOTH,
                0.5f,
                tx -> {
                    card.setTranslationX(tx);
                    updateBackdrop(tx);
                },
                () -> {
                    card.setTranslationX(0f);
                    updateBackdrop(0f);
                });
    }

    private float applyResistance(float rawOffset) {
        if (rawOffset >= 0f) return 0f;
        float abs = -rawOffset;
        if (abs <= triggerPx) return rawOffset;
        float extra = abs - triggerPx;
        float maxExtra = maxDragPx - triggerPx;
        // Asymptotic rubber-band beyond trigger threshold
        float dampedExtra = (float) (maxExtra * (1.0 - Math.exp(-extra / (maxExtra * 1.4))));
        return -(triggerPx + dampedExtra);
    }

    private void updateBackdrop(float translationX) {
        if (revealBackdrop == null) return;
        float progress = Math.max(0f, Math.min(1f, -translationX / triggerPx));
        if (progress <= 0.01f) {
            revealBackdrop.setVisibility(View.INVISIBLE);
            revealBackdrop.setAlpha(0f);
            return;
        }
        revealBackdrop.setVisibility(View.VISIBLE);
        revealBackdrop.setAlpha(Math.min(1f, progress * 1.15f));
        if (revealContent != null) {
            float scale = 0.85f + 0.15f * progress;
            revealContent.setScaleX(scale);
            revealContent.setScaleY(scale);
        }
    }

    private void trackRaw(MotionEvent event) {
        if (velocityTracker == null) return;
        MotionEvent copy = MotionEvent.obtain(event);
        copy.setLocation(event.getRawX(), event.getRawY());
        velocityTracker.addMovement(copy);
        copy.recycle();
    }

    private float computeVelocityX() {
        if (velocityTracker == null) return 0f;
        velocityTracker.computeCurrentVelocity(1000);
        return velocityTracker.getXVelocity();
    }

    private void recycleTracker() {
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }
}
