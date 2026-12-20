package com.termux.app;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ListView;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;

/**
 * Reusable Graphite Emerald dialog surface.
 *
 * FluxDialog is used for branded full-screen/sheet windows; FluxDialog.Builder replaces
 * framework/AppCompat AlertDialog.Builder at internal UI call sites. Mandatory OS dialogs
 * (permissions, biometrics, system pickers, package installer) are intentionally untouched.
 */
public final class FluxDialog extends Dialog {
    public FluxDialog(Context context) {
        super(context);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
    }

    public FluxDialog(Context context, int themeResId) {
        super(context, themeResId);
    }

    public static class Builder {
        private final Context context;
        private final AlertDialog.Builder delegate;

        public Builder(Context context) {
            this.context = context;
            delegate = new AlertDialog.Builder(context, styleFor(context));
        }

        /** Kept for source compatibility with callers that passed an old explicit dialog theme. */
        public Builder(Context context, int ignoredTheme) {
            this(context);
        }

        private static int styleFor(Context context) {
            boolean dark = (context.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_NO;
            return dark ? com.termux.R.style.FluxShell_Dialog : com.termux.R.style.FluxShell_Dialog_Light;
        }

        public Builder setTitle(CharSequence title) { delegate.setTitle(title); return this; }
        public Builder setTitle(int titleId) { delegate.setTitle(titleId); return this; }
        public Builder setIcon(int iconResId) { delegate.setIcon(iconResId); return this; }
        public Builder setMessage(CharSequence message) { delegate.setMessage(message); return this; }
        public Builder setMessage(int messageId) { delegate.setMessage(messageId); return this; }
        public Builder setView(View view) {
            if (view instanceof android.widget.ScrollView) {
                delegate.setView(view);
            } else {
                android.widget.ScrollView scroll = new android.widget.ScrollView(context);
                scroll.setFillViewport(false);
                scroll.addView(view, new android.view.ViewGroup.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
                delegate.setView(scroll);
            }
            return this;
        }
        public Builder setView(int layoutResId) { delegate.setView(layoutResId); return this; }
        public Builder setCustomTitle(View titleView) { delegate.setCustomTitle(titleView); return this; }
        public Builder setItems(CharSequence[] items, android.content.DialogInterface.OnClickListener listener) { delegate.setItems(items, listener); return this; }
        public Builder setItems(int itemsId, android.content.DialogInterface.OnClickListener listener) { delegate.setItems(itemsId, listener); return this; }
        public Builder setSingleChoiceItems(CharSequence[] items, int checkedItem, android.content.DialogInterface.OnClickListener listener) { delegate.setSingleChoiceItems(items, checkedItem, listener); return this; }
        public Builder setSingleChoiceItems(int itemsId, int checkedItem, android.content.DialogInterface.OnClickListener listener) { delegate.setSingleChoiceItems(itemsId, checkedItem, listener); return this; }
        public Builder setMultiChoiceItems(CharSequence[] items, boolean[] checkedItems, android.content.DialogInterface.OnMultiChoiceClickListener listener) { delegate.setMultiChoiceItems(items, checkedItems, listener); return this; }
        public Builder setAdapter(android.widget.ListAdapter adapter, android.content.DialogInterface.OnClickListener listener) { delegate.setAdapter(adapter, listener); return this; }
        public Builder setPositiveButton(CharSequence text, android.content.DialogInterface.OnClickListener listener) { delegate.setPositiveButton(text, listener); return this; }
        public Builder setPositiveButton(int textId, android.content.DialogInterface.OnClickListener listener) { delegate.setPositiveButton(textId, listener); return this; }
        public Builder setNegativeButton(CharSequence text, android.content.DialogInterface.OnClickListener listener) { delegate.setNegativeButton(text, listener); return this; }
        public Builder setNegativeButton(int textId, android.content.DialogInterface.OnClickListener listener) { delegate.setNegativeButton(textId, listener); return this; }
        public Builder setNeutralButton(CharSequence text, android.content.DialogInterface.OnClickListener listener) { delegate.setNeutralButton(text, listener); return this; }
        public Builder setNeutralButton(int textId, android.content.DialogInterface.OnClickListener listener) { delegate.setNeutralButton(textId, listener); return this; }
        public Builder setCancelable(boolean cancelable) { delegate.setCancelable(cancelable); return this; }
        public Builder setOnCancelListener(android.content.DialogInterface.OnCancelListener listener) { delegate.setOnCancelListener(listener); return this; }
        public Builder setOnDismissListener(android.content.DialogInterface.OnDismissListener listener) { delegate.setOnDismissListener(listener); return this; }
        public Builder setOnKeyListener(android.content.DialogInterface.OnKeyListener listener) { delegate.setOnKeyListener(listener); return this; }
        public Builder setOnItemSelectedListener(android.widget.AdapterView.OnItemSelectedListener listener) { delegate.setOnItemSelectedListener(listener); return this; }

        public AlertDialog create() {
            AlertDialog dialog = delegate.create();
            style(dialog);
            return dialog;
        }

        public AlertDialog show() {
            AlertDialog dialog = create();
            dialog.show();
            style(dialog);
            final Window window = dialog.getWindow();
            if (window != null) {
                final View decor = window.getDecorView();
                decor.post(() -> {
                    int screenH = context.getResources().getDisplayMetrics().heightPixels;
                    int maxH = Math.max(dp(context, 240), screenH - dp(context, 64));
                    if (decor.getHeight() > maxH) {
                        int width = Math.max(dp(context, 280), Math.min(screenH > 0 ? context.getResources().getDisplayMetrics().widthPixels - dp(context, 32) : dp(context, 500), dp(context, 500)));
                        window.setLayout(width, maxH);
                    }
                });
            }
            return dialog;
        }
    }

    static int dp(Context c, int value) {
        return Math.round(value * c.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable shape(int color, int radiusDp, int strokeColor, Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(c, radiusDp));
        if (strokeColor != 0) d.setStroke(Math.max(1, dp(c, 1)), strokeColor);
        return d;
    }

    public static void style(AlertDialog dialog) {
        if (dialog == null) return;
        Context c = dialog.getContext();
        boolean dark = (c.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_NO;
        FluxDesignTokens.Palette p = FluxDesignTokens.palette(dark);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(shape(p.surface, 20, p.border, c));
            int width = Math.max(dp(c, 280), Math.min(c.getResources().getDisplayMetrics().widthPixels - dp(c, 32), dp(c, 500)));
            w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
        }
        TextView title = dialog.findViewById(androidx.appcompat.R.id.alertTitle);
        if (title != null) {
            title.setTextColor(p.text);
            title.setTextSize(18);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            title.setPadding(0, 0, 0, dp(c, 2));
        }
        TextView message = dialog.findViewById(android.R.id.message);
        if (message != null) {
            message.setTextColor(dark ? p.text : p.text);
            message.setTextSize(14);
            message.setLineSpacing(dp(c, 3), 1f);
        }
        ListView list = dialog.getListView();
        if (list != null) {
            list.setBackgroundColor(p.surface);
            list.setDivider(new ColorDrawable(p.border));
            list.setDividerHeight(dp(c, 1));
            list.setPadding(dp(c, 8), dp(c, 4), dp(c, 8), dp(c, 4));
            list.setClipToPadding(false);
        }
        View custom = dialog.findViewById(androidx.appcompat.R.id.custom);
        if (custom != null) {
            custom.setBackgroundColor(p.surface);
            if (custom instanceof android.view.ViewGroup) {
                android.view.ViewGroup group = (android.view.ViewGroup) custom;
                for (int i = 0; i < group.getChildCount(); i++) {
                    View child = group.getChildAt(i);
                    if (child instanceof android.widget.ScrollView) child.setBackgroundColor(p.surface);
                    styleCustomView(c, child, p, dark);
                }
            }
        }
        View messageScroll = dialog.findViewById(androidx.appcompat.R.id.scrollView);
        if (messageScroll != null) messageScroll.setBackgroundColor(p.surface);
        int[] ids = {AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL};
        for (int id : ids) {
            Button button = dialog.getButton(id);
            if (button == null || button.getVisibility() != View.VISIBLE) continue;
            boolean positive = id == AlertDialog.BUTTON_POSITIVE;
            String caption = button.getText() == null ? "" : button.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
            boolean danger = positive && (caption.contains("удал") || caption.contains("delete") || caption.contains("remove")
                    || caption.contains("отозв") || caption.contains("revoke") || caption.contains("сброс") || caption.contains("reset")
                    || caption.contains("выйти") || caption.contains("sign out") || caption.contains("очист") || caption.contains("clear"));
            int background = positive ? (danger ? p.error : p.primary) : p.elevated;
            int foreground = positive ? FluxSftpUi.onColor(background) : p.text;
            button.setAllCaps(false);
            button.setLetterSpacing(0f);
            button.setTextSize(14);
            button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            button.setMinHeight(dp(c, 48));
            button.setMinimumHeight(dp(c, 48));
            button.setPadding(dp(c, 14), dp(c, 6), dp(c, 14), dp(c, 6));
            button.setBackgroundTintList(null);
            button.setTextColor(foreground);
            button.setBackground(new RippleDrawable(ColorStateList.valueOf(dark ? 0x3334D9A0 : 0x33166A4E),
                    shape(background, 12, positive ? 0 : p.border, c), shape(0, 12, 0, c)));
            if (button.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) button.getLayoutParams();
                lp.setMarginStart(Math.max(lp.getMarginStart(), dp(c, 6)));
                button.setLayoutParams(lp);
            }
        }
    }

    /** Compact branded form container used by dialog custom views. */
    public static android.widget.LinearLayout form(Context c) {
        boolean dark = (c.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_NO;
        FluxDesignTokens.Palette p = FluxDesignTokens.palette(dark);
        android.widget.LinearLayout v = new android.widget.LinearLayout(c);
        v.setOrientation(android.widget.LinearLayout.VERTICAL);
        v.setPadding(dp(c, 18), dp(c, 8), dp(c, 18), dp(c, 12));
        v.setBackgroundColor(p.surface);
        return v;
    }
    private static void styleCustomView(Context c, View v, FluxDesignTokens.Palette p, boolean dark) {
        if (v == null) return;
        if (v instanceof android.widget.EditText) {
            android.widget.EditText edit = (android.widget.EditText) v;
            if (!(edit instanceof android.widget.AutoCompleteTextView)) {
                edit.setTextColor(p.text);
                edit.setHintTextColor(p.muted);
                if (edit.getTextSize() > dp(c, 18)) edit.setTextSize(14);
                edit.setBackground(FluxSftpUi.shapeStroke(c, p.elevated, 10, 0xFF2A3535));
                edit.setPadding(dp(c, 12), dp(c, 8), dp(c, 12), dp(c, 8));
                edit.setMinHeight(dp(c, 48));
                edit.setMinimumHeight(dp(c, 48));
            }
        } else if (v instanceof android.widget.Spinner) {
            android.widget.Spinner spinner = (android.widget.Spinner) v;
            spinner.setBackground(FluxSftpUi.dropdown(c));
            spinner.setBackgroundTintList(null);
            spinner.setPadding(dp(c, 12), 0, dp(c, 42), 0);
            spinner.setMinimumHeight(dp(c, 48));
            spinner.setPopupBackgroundDrawable(FluxSftpUi.shapeStroke(c, p.elevated, 12, 0xFF2A3535));
        } else if (v instanceof android.widget.CheckBox || v instanceof android.widget.RadioButton) {
            android.widget.CompoundButton check = (android.widget.CompoundButton) v;
            check.setTextColor(p.text);
            check.setButtonTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{p.primary, p.muted}));
            check.setMinHeight(dp(c, 48));
        } else if (v instanceof androidx.appcompat.widget.SwitchCompat) {
            androidx.appcompat.widget.SwitchCompat sw = (androidx.appcompat.widget.SwitchCompat) v;
            sw.setTextColor(p.text);
            sw.setThumbTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{p.onPrimary, p.surface}));
            sw.setTrackTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{p.primary, p.border}));
        } else if (v instanceof android.widget.Button) {
            FluxSftpUi.styleButton(c, (TextView) v, FluxSftpUi.BTN_SECONDARY, false);
            ((TextView) v).setAllCaps(false);
        }
        if (v instanceof android.view.ViewGroup && !(v instanceof android.widget.AdapterView)) {
            android.view.ViewGroup group = (android.view.ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) styleCustomView(c, group.getChildAt(i), p, dark);
        }
    }

}
