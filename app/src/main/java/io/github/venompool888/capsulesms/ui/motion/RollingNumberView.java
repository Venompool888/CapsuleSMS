package io.github.venompool888.capsulesms.ui.motion;

import android.content.Context;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Per-digit independent vertical rolling numeric display driven by {@link Motion} springs.
 *
 * <p>When the numeric value increases, changed digits roll upward (old exits up, new enters from
 * bottom). When decreasing, changed digits roll downward (old exits down, new enters from top).
 * Unchanged digits and non-digit characters remain stationary. Under reduced motion, updates
 * snap immediately with zero animation.
 */
public final class RollingNumberView extends LinearLayout {
    private float textSizeSp = 14f;
    private int textColor = 0xFF000000;
    private Typeface typeface = Typeface.DEFAULT;
    private int typefaceStyle = Typeface.NORMAL;
    private boolean includeFontPadding = false;

    private String currentText = "";
    private double currentNumericValue = 0d;
    private boolean hasValue = false;
    private final List<Slot> slots = new ArrayList<>();

    public RollingNumberView(Context context) {
        super(context);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setClipChildren(true);
        setClipToPadding(true);
    }

    public void setTextSizeSp(float sp) {
        this.textSizeSp = sp;
        applyStyleToExisting();
    }

    public void setTextColor(int color) {
        this.textColor = color;
        applyStyleToExisting();
    }

    public void setTypeface(Typeface tf, int style) {
        this.typeface = tf != null ? tf : Typeface.DEFAULT;
        this.typefaceStyle = style;
        applyStyleToExisting();
    }

    public void setIncludeFontPadding(boolean include) {
        this.includeFontPadding = include;
        applyStyleToExisting();
    }

    public String getText() {
        return currentText;
    }

    public double getNumericValue() {
        return currentNumericValue;
    }

    /** Sets the initial displayed value without animation. */
    public void setInitialValue(double numericValue, String formattedText) {
        setValue(numericValue, formattedText, false);
    }

    /** Updates the displayed value, rolling only changed digit slots vertically. */
    public void setValue(double numericValue, String formattedText, boolean animate) {
        String nextText = formattedText == null ? "" : formattedText;
        if (hasValue && nextText.equals(currentText) && Double.compare(numericValue, currentNumericValue) == 0) {
            return;
        }
        String prevText = currentText;
        double prevNumeric = currentNumericValue;
        boolean wasInitialized = hasValue;

        currentText = nextText;
        currentNumericValue = numericValue;
        hasValue = true;

        boolean shouldAnimate = animate && wasInitialized && !Motion.isReducedMotion(getContext());
        if (!shouldAnimate) {
            rebuildStatic(nextText);
            return;
        }

        // Direction: +1 => increasing (rolls UP: incoming enters from +H, outgoing exits to -H)
        //            -1 => decreasing (rolls DOWN: incoming enters from -H, outgoing exits to +H)
        int direction = numericValue >= prevNumeric ? 1 : -1;

        if (sameSlotStructure(prevText, nextText)) {
            for (int i = 0; i < nextText.length(); i++) {
                char oldCh = prevText.charAt(i);
                char newCh = nextText.charAt(i);
                Slot slot = slots.get(i);
                if (oldCh == newCh) continue;
                if (slot.isDigit) {
                    slot.rollTo(String.valueOf(newCh), direction);
                } else {
                    slot.setStatic(String.valueOf(newCh));
                }
            }
            return;
        }

        // Character count or template changed (e.g. 9 -> 10, 10 -> 9, 99 -> 99+):
        // align digits from the right so unchanged low-order digits stay steady while
        // changed or newly added digit positions roll in cleanly.
        List<Character> prevDigits = extractDigits(prevText);
        List<Character> nextDigits = extractDigits(nextText);
        int digitOffset = nextDigits.size() - prevDigits.size();

        rebuildStatic(nextText);
        int digitIndex = 0;
        for (int i = 0; i < nextText.length(); i++) {
            char ch = nextText.charAt(i);
            Slot slot = slots.get(i);
            if (!slot.isDigit) continue;
            int prevIdx = digitIndex - digitOffset;
            Character prevDigit = (prevIdx >= 0 && prevIdx < prevDigits.size())
                    ? prevDigits.get(prevIdx) : null;
            if (prevDigit == null || prevDigit != ch) {
                String fromChar = prevDigit == null ? "" : String.valueOf(prevDigit);
                slot.rollFromTo(fromChar, String.valueOf(ch), direction);
            }
            digitIndex++;
        }
    }

    private static boolean sameSlotStructure(String a, String b) {
        if (a.length() != b.length()) return false;
        for (int i = 0; i < a.length(); i++) {
            if (Character.isDigit(a.charAt(i)) != Character.isDigit(b.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static List<Character> extractDigits(String text) {
        List<Character> digits = new ArrayList<>();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isDigit(c)) digits.add(c);
        }
        return digits;
    }

    private void rebuildStatic(String text) {
        for (Slot slot : slots) {
            slot.cancel();
        }
        slots.clear();
        removeAllViews();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            Slot slot = new Slot(getContext(), Character.isDigit(c), i);
            slot.applyStyle(textSizeSp, textColor, typeface, typefaceStyle, includeFontPadding);
            slot.setStatic(String.valueOf(c));
            slots.add(slot);
            addView(slot.container, new LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    private void applyStyleToExisting() {
        for (Slot slot : slots) {
            slot.applyStyle(textSizeSp, textColor, typeface, typefaceStyle, includeFontPadding);
        }
    }

    private static final class Slot {
        final FrameLayout container;
        final TextView primary;
        final TextView secondary;
        final boolean isDigit;
        final String animKey;

        Slot(Context context, boolean isDigit, int index) {
            this.isDigit = isDigit;
            this.animKey = "digit_" + index;
            this.container = new FrameLayout(context);
            this.container.setClipChildren(true);
            this.container.setClipToPadding(true);

            this.primary = createTextView(context);
            this.secondary = createTextView(context);
            this.secondary.setVisibility(View.INVISIBLE);

            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER);
            container.addView(secondary, params);
            container.addView(primary, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER));
        }

        private static TextView createTextView(Context context) {
            TextView tv = new TextView(context);
            tv.setSingleLine(true);
            tv.setGravity(Gravity.CENTER);
            tv.setFontFeatureSettings("tnum");
            return tv;
        }

        void applyStyle(float sp, int color, Typeface tf, int style, boolean includePad) {
            for (TextView tv : new TextView[] {primary, secondary}) {
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
                tv.setTextColor(color);
                tv.setTypeface(tf, style);
                tv.setIncludeFontPadding(includePad);
            }
        }

        void setStatic(String text) {
            cancel();
            primary.setText(text);
            primary.setTranslationY(0f);
            primary.setAlpha(1f);
            secondary.setText("");
            secondary.setTranslationY(0f);
            secondary.setAlpha(0f);
            secondary.setVisibility(View.INVISIBLE);
        }

        void rollTo(String nextChar, int direction) {
            String prev = primary.getText() == null ? "" : primary.getText().toString();
            rollFromTo(prev, nextChar, direction);
        }

        void rollFromTo(String prevChar, String nextChar, int direction) {
            cancel();
            secondary.setText(prevChar);
            secondary.setVisibility(prevChar.isEmpty() ? View.INVISIBLE : View.VISIBLE);
            secondary.setTranslationY(0f);
            secondary.setAlpha(1f);

            primary.setText(nextChar);
            float fallbackHeight = Math.max(16f, primary.getTextSize() * 1.15f);
            float height = primary.getHeight() > 0 ? primary.getHeight() : fallbackHeight;

            primary.setTranslationY(direction * height);
            primary.setAlpha(0f);

            Motion.springValue(
                    container,
                    animKey,
                    0f,
                    1f,
                    0f,
                    Motion.Tier.SNAPPY,
                    0.002f,
                    p -> {
                        float h = primary.getHeight() > 0 ? primary.getHeight() : fallbackHeight;
                        primary.setTranslationY(direction * h * (1f - p));
                        primary.setAlpha(Math.max(0f, Math.min(1f, p * 1.35f)));
                        if (!prevChar.isEmpty()) {
                            secondary.setTranslationY(-direction * h * p);
                            secondary.setAlpha(Math.max(0f, Math.min(1f, 1f - p * 1.35f)));
                        }
                    },
                    () -> {
                        primary.setTranslationY(0f);
                        primary.setAlpha(1f);
                        secondary.setVisibility(View.INVISIBLE);
                        secondary.setTranslationY(0f);
                        secondary.setAlpha(0f);
                    });
        }

        void cancel() {
            Motion.cancel(container, animKey);
        }
    }
}
