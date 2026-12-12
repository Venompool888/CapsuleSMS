package io.github.venompool888.capsulesms;

import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.View;

import io.github.venompool888.capsulesms.ui.motion.Motion;

/** Vector-precision drawables implementing the P2 Fluid Ribbon visual language. */
public final class FluidRibbonDrawables {
    private FluidRibbonDrawables() {}

    public static HeaderWaveDrawable rootHeaderWash(UiPalette palette, int waveBottomPx) {
        return new HeaderWaveDrawable(palette, waveBottomPx);
    }

    public static GradientDrawable gradientPill(int startColor, int endColor, float radiusPx) {
        GradientDrawable drawable = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[] {startColor, endColor});
        drawable.setCornerRadius(radiusPx);
        return drawable;
    }

    public static GradientDrawable gradientBubble(int startColor, int endColor, float[] radiiPx) {
        GradientDrawable drawable = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[] {startColor, endColor});
        drawable.setCornerRadii(radiiPx);
        return drawable;
    }

    public static GradientDrawable borderedCard(int fillColor, int strokeColor, float radiusPx, int strokePx) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fillColor);
        drawable.setCornerRadius(radiusPx);
        drawable.setStroke(Math.max(1, strokePx), strokeColor);
        return drawable;
    }

    public static GradientDrawable borderedBubble(int fillColor, int strokeColor, float[] radiiPx, int strokePx) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fillColor);
        drawable.setCornerRadii(radiiPx);
        drawable.setStroke(Math.max(1, strokePx), strokeColor);
        return drawable;
    }

    public static OtpRibbonDrawable otpRibbonCard(UiPalette palette, float radiusPx, int ribbonWidthPx, int strokePx) {
        return new OtpRibbonDrawable(palette, radiusPx, ribbonWidthPx, strokePx);
    }

    public static Drawable rippleWrap(Drawable content, float radiusPx, int rippleColor) {
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(radiusPx);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
    }

    public static Drawable rippleWrap(Drawable content, float[] radiiPx, int rippleColor) {
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadii(radiiPx);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
    }

    public static final class HeaderWaveDrawable extends Drawable {
        private final UiPalette palette;
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint wavePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path wavePath = new Path();
        private Motion.SpringHandle waveSpring;
        private int waveBottomPx;
        private int lastW = -1;
        private int lastBottom = -1;

        HeaderWaveDrawable(UiPalette palette, int waveBottomPx) {
            this.palette = palette;
            this.waveBottomPx = waveBottomPx;
            bgPaint.setColor(palette.background);
            wavePaint.setAlpha(palette.dark ? 54 : 36);
        }

        public void setWaveBottomPx(int waveBottomPx) {
            if (this.waveBottomPx == waveBottomPx) return;
            this.waveBottomPx = waveBottomPx;
            lastBottom = -1;
            invalidateSelf();
        }

        public void animateWaveBottomPx(View owner, int targetBottomPx) {
            if (waveBottomPx == targetBottomPx && waveSpring == null) return;
            if (owner != null) {
                waveSpring = Motion.springValue(
                        owner,
                        "header_wave",
                        waveBottomPx,
                        targetBottomPx,
                        null,
                        Motion.Tier.SMOOTH,
                        0.5f,
                        v -> setWaveBottomPx(Math.round(v)),
                        () -> {
                            setWaveBottomPx(targetBottomPx);
                            waveSpring = null;
                        });
                return;
            }
            float initialVel = 0f;
            if (waveSpring != null) {
                initialVel = waveSpring.currentVelocity();
                waveSpring.cancel();
                waveSpring = null;
            }
            waveSpring = Motion.springDetached(
                    null,
                    waveBottomPx,
                    targetBottomPx,
                    initialVel,
                    Motion.Tier.SMOOTH,
                    0.5f,
                    v -> setWaveBottomPx(Math.round(v)),
                    () -> {
                        setWaveBottomPx(targetBottomPx);
                        waveSpring = null;
                    });
        }

        @Override public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            if (bounds.isEmpty()) return;
            canvas.drawRect(bounds, bgPaint);

            int w = bounds.width();
            int h = Math.min(bounds.height(), Math.max(0, waveBottomPx));
            if (w <= 0 || h <= 0) return;

            if (w != lastW || h != lastBottom) {
                lastW = w;
                lastBottom = h;
                wavePaint.setShader(new LinearGradient(
                        0f, 0f, w, h * 0.65f,
                        new int[] {palette.ribbonStart, palette.ribbonMid, palette.ribbonEnd},
                        new float[] {0f, 0.52f, 1f},
                        Shader.TileMode.CLAMP));
                wavePaint.setAlpha(palette.dark ? 54 : 36);

                float edgeY = h * 0.78f;
                wavePath.reset();
                wavePath.moveTo(0f, 0f);
                wavePath.lineTo(w, 0f);
                wavePath.lineTo(w, edgeY);
                wavePath.cubicTo(
                        w * 0.74f, h * 1.05f,
                        w * 0.54f, h * 0.50f,
                        w * 0.28f, h * 0.86f);
                wavePath.cubicTo(
                        w * 0.14f, h * 1.02f,
                        w * 0.05f, h * 0.90f,
                        0f, edgeY);
                wavePath.close();
            }
            canvas.drawPath(wavePath, wavePaint);
        }

        @Override public void setAlpha(int alpha) {
            bgPaint.setAlpha(alpha);
            invalidateSelf();
        }

        @Override public void setColorFilter(ColorFilter colorFilter) {
            bgPaint.setColorFilter(colorFilter);
            wavePaint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }

    public static final class OtpRibbonDrawable extends Drawable {
        private final UiPalette palette;
        private final float radiusPx;
        private final int ribbonWidthPx;
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ribbonPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clipPath = new Path();
        private final RectF rectF = new RectF();
        private int lastH = -1;

        OtpRibbonDrawable(UiPalette palette, float radiusPx, int ribbonWidthPx, int strokePx) {
            this.palette = palette;
            this.radiusPx = radiusPx;
            this.ribbonWidthPx = ribbonWidthPx;
            fillPaint.setColor(palette.verificationSurface);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(Math.max(1, strokePx));
            strokePaint.setColor(palette.border);
        }

        public void setCopiedState(View owner, boolean copied) {
            int targetFill = copied ? palette.successSurface : palette.verificationSurface;
            int targetStroke = copied ? withAlpha(palette.success, 90) : palette.border;
            int currentFill = fillPaint.getColor();
            int currentStroke = strokePaint.getColor();
            Motion.animateColor(owner, "otp_fill", currentFill, targetFill, color -> {
                fillPaint.setColor(color);
                invalidateSelf();
            });
            Motion.animateColor(owner, "otp_stroke", currentStroke, targetStroke, color -> {
                strokePaint.setColor(color);
                invalidateSelf();
            });
        }

        private static int withAlpha(int color, int alpha) {
            return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
        }

        @Override public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            if (bounds.isEmpty()) return;
            rectF.set(bounds);
            float inset = strokePaint.getStrokeWidth() * 0.5f;

            clipPath.reset();
            clipPath.addRoundRect(rectF, radiusPx, radiusPx, Path.Direction.CW);

            if (bounds.height() != lastH) {
                lastH = bounds.height();
                ribbonPaint.setShader(new LinearGradient(
                        0f, 0f, 0f, Math.max(1f, bounds.height()),
                        new int[] {palette.ribbonStart, palette.ribbonMid, palette.ribbonEnd},
                        new float[] {0f, 0.5f, 1f},
                        Shader.TileMode.CLAMP));
            }

            int save = canvas.save();
            canvas.clipPath(clipPath);
            canvas.drawRect(rectF, fillPaint);
            canvas.drawRect(rectF.left, rectF.top, rectF.left + ribbonWidthPx, rectF.bottom, ribbonPaint);
            canvas.restoreToCount(save);

            rectF.inset(inset, inset);
            canvas.drawRoundRect(rectF, radiusPx, radiusPx, strokePaint);
        }

        @Override public void setAlpha(int alpha) {
            fillPaint.setAlpha(alpha);
            ribbonPaint.setAlpha(alpha);
            invalidateSelf();
        }

        @Override public void setColorFilter(ColorFilter colorFilter) {
            fillPaint.setColorFilter(colorFilter);
            ribbonPaint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
