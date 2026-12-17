package com.vaultsemplice.safe;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

/** Vault Semplice design system (same palette as the main app), with flat buttons. */
final class Ui {
    static final int G1 = Color.rgb(99, 102, 241);
    static final int G2 = Color.rgb(139, 92, 246);

    private final Context ctx;
    final boolean dark;

    final int bg;
    final int surface;
    final int text;
    final int muted;
    final int line;
    final int accent;
    final int accentSoft;
    final int field;
    final int ok;
    final int danger;
    final int dangerSoft;
    final int star;
    final int starSoft;

    Ui(Context ctx, boolean dark) {
        this.ctx = ctx;
        this.dark = dark;
        bg = dark ? Color.rgb(11, 13, 23) : Color.rgb(244, 245, 251);
        surface = dark ? Color.rgb(21, 24, 39) : Color.WHITE;
        text = dark ? Color.rgb(241, 245, 249) : Color.rgb(15, 23, 42);
        muted = dark ? Color.rgb(148, 163, 184) : Color.rgb(100, 116, 139);
        line = dark ? Color.rgb(37, 42, 61) : Color.rgb(230, 232, 242);
        accent = dark ? Color.rgb(129, 140, 248) : Color.rgb(91, 91, 240);
        accentSoft = dark ? Color.rgb(31, 35, 64) : Color.rgb(238, 240, 255);
        field = dark ? Color.rgb(27, 31, 51) : Color.rgb(241, 243, 250);
        ok = dark ? Color.rgb(74, 222, 128) : Color.rgb(22, 163, 74);
        danger = dark ? Color.rgb(248, 113, 113) : Color.rgb(220, 38, 38);
        dangerSoft = dark ? Color.rgb(46, 22, 26) : Color.rgb(254, 242, 242);
        star = Color.rgb(245, 158, 11);
        starSoft = dark ? Color.rgb(48, 38, 18) : Color.rgb(255, 247, 224);
    }

    int dp(float value) {
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
    }

    // ---------------------------------------------------------------- layout

    LinearLayout vertical() {
        LinearLayout layout = new LinearLayout(ctx);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    LinearLayout row() {
        LinearLayout layout = new LinearLayout(ctx);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    LinearLayout.LayoutParams section() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(0, 0, 0, dp(14));
        return params;
    }

    LinearLayout.LayoutParams top(float topDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(0, dp(topDp), 0, 0);
        return params;
    }

    LinearLayout.LayoutParams weight(float marginDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1f);
        params.setMargins(dp(marginDp), 0, dp(marginDp), 0);
        return params;
    }

    // ------------------------------------------------------------- drawables

    GradientDrawable shape(int fill, int stroke, float strokeDp, float radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        if (strokeDp > 0) drawable.setStroke(Math.max(1, dp(strokeDp)), stroke);
        drawable.setCornerRadius(dp(radiusDp));
        return drawable;
    }

    GradientDrawable gradient(float radiusDp) {
        GradientDrawable drawable = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[] { G1, G2 });
        drawable.setCornerRadius(dp(radiusDp));
        return drawable;
    }

    GradientDrawable gradientCircle() {
        GradientDrawable drawable = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[] { G1, G2 });
        drawable.setShape(GradientDrawable.OVAL);
        return drawable;
    }

    GradientDrawable circle(int fill) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.OVAL);
        drawable.setColor(fill);
        return drawable;
    }

    Drawable ripple(Drawable content, float radiusDp) {
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(dp(radiusDp));
        int rippleColor = Color.argb(dark ? 60 : 38, Color.red(accent), Color.green(accent), Color.blue(accent));
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
    }

    Drawable tinted(int resId, int color, float sizeDp) {
        Drawable drawable = ctx.getDrawable(resId).mutate();
        drawable.setTint(color);
        drawable.setBounds(0, 0, dp(sizeDp), dp(sizeDp));
        return drawable;
    }

    // ------------------------------------------------------------------ text

    TextView text(String value, int sp, int color, boolean bold) {
        TextView textView = new TextView(ctx);
        textView.setText(value);
        textView.setTextSize(sp);
        textView.setTextColor(color);
        textView.setLineSpacing(0f, 1.1f);
        if (bold) textView.setTypeface(Typeface.DEFAULT_BOLD);
        return textView;
    }

    TextView small(String value) {
        TextView small = text(value, 14, muted, false);
        small.setPadding(0, dp(4), 0, 0);
        return small;
    }

    TextView sectionLabel(String value) {
        TextView label = text(value.toUpperCase(), 12, muted, true);
        label.setLetterSpacing(0.08f);
        label.setPadding(dp(4), dp(8), 0, dp(10));
        return label;
    }

    LinearLayout titleBlock(String title, String subtitle) {
        LinearLayout block = vertical();
        block.setPadding(dp(2), dp(6), 0, dp(18));
        block.addView(text(title, 28, text, true));
        TextView sub = text(subtitle, 15, muted, false);
        sub.setPadding(0, dp(4), 0, 0);
        block.addView(sub);
        return block;
    }

    // ----------------------------------------------------------------- icons

    ImageView iconView(int resId, int color, float sizeDp) {
        ImageView view = new ImageView(ctx);
        view.setImageResource(resId);
        view.setColorFilter(color);
        view.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return view;
    }

    FrameLayout badge(int resId, float boxDp, int fill, int tint, float radiusDp) {
        FrameLayout box = new FrameLayout(ctx);
        box.setBackground(shape(fill, 0, 0, radiusDp));
        ImageView icon = new ImageView(ctx);
        icon.setImageResource(resId);
        icon.setColorFilter(tint);
        box.addView(icon, new FrameLayout.LayoutParams(dp(boxDp * 0.5f), dp(boxDp * 0.5f), Gravity.CENTER));
        box.setLayoutParams(new LinearLayout.LayoutParams(dp(boxDp), dp(boxDp)));
        return box;
    }

    TextView avatar(String letter, float sizeDp) {
        TextView view = text(letter, (int) (sizeDp * 0.42f), Color.WHITE, true);
        view.setGravity(Gravity.CENTER);
        view.setBackground(gradientCircle());
        view.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return view;
    }

    FrameLayout logo(float sizeDp) {
        FrameLayout box = new FrameLayout(ctx);
        box.setBackground(shape(Color.rgb(20, 22, 42), 0, 0, sizeDp * 0.28f));
        ImageView fg = new ImageView(ctx);
        fg.setImageResource(R.drawable.ic_launcher_fg);
        box.addView(fg, new FrameLayout.LayoutParams(-1, -1));
        box.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return box;
    }

    // ----------------------------------------------------------------- cards

    LinearLayout card() {
        LinearLayout card = vertical();
        card.setPadding(dp(18), dp(18), dp(18), dp(18));
        card.setBackground(shape(surface, line, dark ? 1 : 0.5f, 22));
        card.setElevation(dark ? 0 : dp(3));
        return card;
    }

    /** Whole-card tap target with icon, title, subtitle and chevron. */
    LinearLayout linkRow(int iconRes, String title, String subtitle, View.OnClickListener listener) {
        LinearLayout row = row();
        row.setPadding(dp(14), dp(14), dp(14), dp(14));
        row.setBackground(ripple(shape(surface, line, dark ? 1 : 0.5f, 20), 20));
        row.setElevation(dark ? 0 : dp(2));
        row.addView(badge(iconRes, 44, accentSoft, accent, 14));
        LinearLayout labels = vertical();
        labels.setPadding(dp(14), 0, dp(8), 0);
        labels.addView(text(title, 16, text, true));
        if (subtitle != null && !subtitle.isEmpty()) labels.addView(small(subtitle));
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(iconView(R.drawable.ic_chevron, muted, 22));
        row.setOnClickListener(listener);
        pressEffect(row);
        return row;
    }

    /** Settings row: title and hint on the left, a switch on the right. */
    LinearLayout switchRow(String title, String hint, boolean checked, android.widget.CompoundButton.OnCheckedChangeListener listener) {
        LinearLayout row = row();
        row.setPadding(0, dp(10), 0, dp(10));
        LinearLayout labels = vertical();
        labels.addView(text(title, 16, text, true));
        if (hint != null && !hint.isEmpty()) labels.addView(small(hint));
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1f));
        Switch toggle = new Switch(ctx);
        int[][] states = { { android.R.attr.state_checked }, {} };
        toggle.setThumbTintList(new ColorStateList(states, new int[] { Color.WHITE, dark ? Color.rgb(148, 163, 184) : Color.WHITE }));
        toggle.setTrackTintList(new ColorStateList(states, new int[] { accent, dark ? Color.rgb(51, 58, 82) : Color.rgb(203, 213, 225) }));
        toggle.setChecked(checked);
        toggle.setOnCheckedChangeListener(listener);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.setMargins(dp(12), 0, 0, 0);
        row.addView(toggle, params);
        return row;
    }

    View divider() {
        View view = new View(ctx);
        view.setBackgroundColor(line);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, Math.max(1, dp(0.5f)));
        params.setMargins(0, dp(6), 0, dp(6));
        view.setLayoutParams(params);
        return view;
    }

    // --------------------------------------------------------------- buttons

    private Button base(String label) {
        Button button = new Button(ctx);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(15f);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setMinHeight(dp(52));
        button.setMinimumHeight(dp(52));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setPadding(dp(18), dp(10), dp(18), dp(10));
        button.setStateListAnimator(null);
        button.setElevation(0);
        pressEffect(button);
        return button;
    }

    Button primary(String label) {
        Button button = base(label);
        button.setTextColor(Color.WHITE);
        button.setBackground(ripple(shape(accent, 0, 0, 16), 16));
        button.setElevation(dark ? 0 : dp(3));
        return button;
    }

    Button secondary(String label) {
        Button button = base(label);
        button.setTextColor(accent);
        button.setBackground(ripple(shape(accentSoft, 0, 0, 16), 16));
        return button;
    }

    Button outline(String label) {
        Button button = base(label);
        button.setTextColor(text);
        button.setBackground(ripple(shape(surface, line, 1, 16), 16));
        return button;
    }

    Button dangerButton(String label) {
        Button button = base(label);
        button.setTextColor(danger);
        button.setBackground(ripple(shape(dangerSoft, 0, 0, 16), 16));
        return button;
    }

    LinearLayout segmentBar() {
        LinearLayout bar = row();
        bar.setPadding(dp(4), dp(4), dp(4), dp(4));
        bar.setBackground(shape(field, 0, 0, 16));
        return bar;
    }

    Button segment(String label) {
        Button button = base(label);
        button.setMinHeight(dp(42));
        button.setMinimumHeight(dp(42));
        button.setPadding(dp(8), dp(6), dp(8), dp(6));
        button.setTextSize(14f);
        return button;
    }

    LinearLayout.LayoutParams segmentParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1f);
        params.setMargins(dp(2), 0, dp(2), 0);
        return params;
    }

    void styleSegment(Button button, boolean selected) {
        if (selected) {
            button.setBackground(ripple(shape(accent, 0, 0, 12), 12));
            button.setTextColor(dark ? Color.rgb(11, 13, 23) : Color.WHITE);
        } else {
            button.setBackground(ripple(shape(Color.TRANSPARENT, 0, 0, 12), 12));
            button.setTextColor(muted);
        }
    }

    /** A row of mutually exclusive options. Returns the buttons so callers can restyle them. */
    LinearLayout choiceBar(String[] labels, int selected, java.util.function.IntConsumer onSelect) {
        LinearLayout bar = segmentBar();
        Button[] buttons = new Button[labels.length];
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            Button button = segment(labels[i]);
            buttons[i] = button;
            styleSegment(button, i == selected);
            button.setOnClickListener(view -> {
                for (int j = 0; j < buttons.length; j++) styleSegment(buttons[j], j == index);
                onSelect.accept(index);
            });
            bar.addView(button, segmentParams());
        }
        return bar;
    }

    void pressEffect(View view) {
        view.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                v.animate().scaleX(0.97f).scaleY(0.97f).setDuration(90).start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                v.animate().scaleX(1f).scaleY(1f).setDuration(160).start();
            }
            return false;
        });
    }

    // ---------------------------------------------------------------- fields

    EditText field(String hint, boolean password, boolean multiline) {
        EditText input = new EditText(ctx);
        input.setHint(hint);
        input.setTextColor(text);
        input.setHintTextColor(muted);
        input.setTextSize(16f);
        input.setSingleLine(!multiline);
        input.setInputType(password
            ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
            : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setPadding(dp(16), dp(14), dp(16), dp(14));
        StateListDrawable background = new StateListDrawable();
        background.addState(new int[] { android.R.attr.state_focused }, shape(surface, accent, 2, 16));
        background.addState(new int[] {}, shape(this.field, line, 1, 16));
        input.setBackground(background);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(0, dp(12), 0, 0);
        input.setLayoutParams(params);
        if (multiline) {
            input.setMinLines(3);
            input.setGravity(Gravity.TOP);
        }
        if (password) attachPasswordToggle(input);
        return input;
    }

    private void attachPasswordToggle(EditText field) {
        final boolean[] visible = { false };
        field.setCompoundDrawablePadding(dp(8));
        field.setCompoundDrawablesRelative(null, null, tinted(R.drawable.ic_eye, muted, 22), null);
        field.setOnTouchListener((view, event) -> {
            if (event.getAction() != MotionEvent.ACTION_UP) return false;
            boolean rtl = field.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
            float x = event.getX();
            boolean hit = rtl
                ? x <= field.getPaddingLeft() + dp(36)
                : x >= field.getWidth() - field.getPaddingRight() - dp(36);
            if (!hit) return false;
            int selection = field.getSelectionEnd();
            visible[0] = !visible[0];
            field.setTransformationMethod(visible[0] ? null : PasswordTransformationMethod.getInstance());
            field.setCompoundDrawablesRelative(null, null, tinted(visible[0] ? R.drawable.ic_eye_off : R.drawable.ic_eye, muted, 22), null);
            field.setSelection(Math.max(0, Math.min(selection, field.length())));
            view.performClick();
            return true;
        });
    }

    /** Pill used for status and error messages. Hidden until it has text. */
    TextView status() {
        TextView view = text("", 14, accent, true);
        view.setPadding(dp(14), dp(10), dp(14), dp(10));
        view.setBackground(shape(accentSoft, 0, 0, 14));
        view.setVisibility(View.GONE);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(0, dp(14), 0, 0);
        view.setLayoutParams(params);
        return view;
    }

    void setStatus(TextView view, String value, boolean error) {
        if (view == null) return;
        boolean empty = value == null || value.trim().isEmpty();
        view.setText(empty ? "" : value);
        view.setTextColor(error ? danger : accent);
        view.setBackground(shape(error ? dangerSoft : accentSoft, 0, 0, 14));
        view.setVisibility(empty ? View.GONE : View.VISIBLE);
    }

    // ------------------------------------------------------------ animations

    void animateIn(View view) {
        view.setAlpha(0f);
        view.setTranslationY(dp(16));
        view.animate().alpha(1f).translationY(0f).setDuration(300)
            .setInterpolator(new DecelerateInterpolator()).start();
    }

    void animateChildren(LinearLayout parent) {
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            child.setAlpha(0f);
            child.setTranslationY(dp(18));
            child.animate().alpha(1f).translationY(0f)
                .setStartDelay(Math.min(i, 8) * 45L)
                .setDuration(320)
                .setInterpolator(new DecelerateInterpolator(1.6f))
                .start();
        }
    }
}
