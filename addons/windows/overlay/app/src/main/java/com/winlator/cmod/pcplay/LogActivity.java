package com.winlator.cmod.pcplay;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import android.widget.Button;

/**
 * Test builds only (declared in src/debug/AndroidManifest.xml): a home-screen
 * entry "Windows add-on log" that shows the last game's log even when the game is
 * stuck and never returns. Part of the PCPlay Windows add-on overlay.
 */
public final class LogActivity extends AppCompatActivity {
    /** Set when the game screen closed within seconds of starting. */
    static final String EXTRA_EARLY_EXIT_SECONDS = "pcplay.early_exit_seconds";

    private final Handler main = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        int pad = Math.round(16 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad * 2, pad, pad);

        TextView heading = new TextView(this);
        heading.setTextSize(20);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        heading.setText("Windows add-on log");
        root.addView(heading);
        int early = getIntent() == null ? -1 : getIntent().getIntExtra(EXTRA_EARLY_EXIT_SECONDS, -1);
        if (early >= 0) {
            TextView note = new TextView(this);
            note.setText("The game closed " + early + " s after it started. Tap \"Copy short log\" and send it to the developer.");
            note.setPadding(0, pad / 2, 0, pad / 2);
            root.addView(note);
        }

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        Button copyShort = new Button(this);
        copyShort.setText("Copy short log");
        copyShort.setEnabled(false);
        buttons.addView(copyShort);
        Button copy = new Button(this);
        copy.setText("Copy full log");
        copy.setEnabled(false);
        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gap.setMarginStart(pad);
        buttons.addView(copy, gap);
        root.addView(buttons, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView log = new TextView(this);
        log.setTypeface(Typeface.MONOSPACE);
        log.setTextSize(10);
        log.setTextIsSelectable(true);
        log.setText("Reading log…");
        ScrollView scroll = new ScrollView(this);
        scroll.addView(log);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        new Thread(() -> {
            String text = Diagnostics.collect(this);
            String shortText = Diagnostics.collectShort(this);
            main.post(() -> {
                log.setText(text);
                copyShort.setEnabled(true);
                copyShort.setOnClickListener(v -> {
                    ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(ClipData.newPlainText("Windows add-on short log", shortText));
                    copyShort.setText("Copied");
                });
                copy.setEnabled(true);
                copy.setOnClickListener(v -> {
                    ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(ClipData.newPlainText("Windows add-on log", text));
                    copy.setText("Copied");
                });
            });
        }, "pcplay-log").start();
    }
}
