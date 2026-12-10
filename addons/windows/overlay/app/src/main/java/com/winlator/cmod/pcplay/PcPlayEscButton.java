package com.winlator.cmod.pcplay;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.winlator.cmod.xserver.XKeycode;
import com.winlator.cmod.xserver.XServer;

/**
 * PCPlay: an on-screen ESC key for games that use ESC (or right click) to
 * open their menu or hide the text box.
 *
 * The button sits in the black bar beside the game picture when the screen
 * is wider than the game (16:9 games on a 20:9 phone), so it never covers
 * the game. If there is no bar wide enough, it shrinks to a small, faint
 * button in the top-right corner. Part of the PCPlay Windows add-on overlay;
 * shown on Winlator's game screen only for games PCPlay started.
 */
public final class PcPlayEscButton {
    private static final float GAME_ASPECT = 16f / 9f;

    private PcPlayEscButton() {}

    public static void attach(ViewGroup root, XServer xServer) {
        if (root == null || xServer == null) return;
        final TextView button = key(root, "ESC", "Escape key");
        button.setOnClickListener(v -> sendEscape(xServer));
        // Under ESC: the phone keyboard, for typing (names, license keys).
        final TextView keyboard = key(root, "\u2328", "Show keyboard");
        keyboard.setOnClickListener(v -> {
            if (root.getContext() instanceof androidx.appcompat.app.AppCompatActivity) {
                com.winlator.cmod.core.AppUtils.showKeyboard(
                        (androidx.appcompat.app.AppCompatActivity) root.getContext());
            }
        });

        root.addView(button, new ViewGroup.LayoutParams(1, 1));
        root.addView(keyboard, new ViewGroup.LayoutParams(1, 1));
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            place(root, button, 0);
            place(root, keyboard, 1);
        });
        root.post(() -> {
            place(root, button, 0);
            place(root, keyboard, 1);
        });
    }

    private static TextView key(ViewGroup root, String text, String description) {
        TextView button = new TextView(root.getContext());
        button.setText(text);
        button.setTextColor(Color.WHITE);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        button.setGravity(Gravity.CENTER);
        button.setContentDescription(description);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x80202020);
        bg.setCornerRadius(dp(root, 10));
        bg.setStroke((int) dp(root, 1), 0x88FFFFFF);
        button.setBackground(bg);
        button.setClickable(true);
        button.setFocusable(false);
        return button;
    }

    /** [row] 0 is the top button; each next row sits below the one before. */
    private static void place(ViewGroup root, TextView button, int row) {
        int w = root.getWidth(), h = root.getHeight();
        if (w <= 0 || h <= 0) return;
        float bar = (w - h * GAME_ASPECT) / 2f;   // black bar width on each side
        int min = (int) dp(root, 44);
        int size;
        int x;
        int y = (int) dp(root, 8);
        if (bar >= min) {
            size = (int) Math.min(bar - dp(root, 8), dp(root, 64));
            x = w - (int) ((bar + size) / 2f);    // centred in the right bar
            button.setAlpha(0.9f);
        } else {
            size = min;
            x = w - size - (int) dp(root, 8);     // corner fallback
            button.setAlpha(0.45f);
        }
        ViewGroup.LayoutParams lp = button.getLayoutParams();
        if (lp.width != size || lp.height != size) {
            lp.width = size;
            lp.height = size;
            button.setLayoutParams(lp);
        }
        button.setX(x);
        button.setY(y + row * (size + dp(root, 8)));
        button.bringToFront();
    }

    private static void sendEscape(XServer xServer) {
        try {
            xServer.injectKeyPress(XKeycode.KEY_ESC);
            xServer.injectKeyRelease(XKeycode.KEY_ESC);
        } catch (RuntimeException ignored) {
            // Wine is not ready yet; nothing to do.
        }
    }

    private static float dp(View v, float value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                v.getResources().getDisplayMetrics());
    }
}
