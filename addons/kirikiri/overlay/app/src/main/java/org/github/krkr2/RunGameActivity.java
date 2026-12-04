package org.github.krkr2;

import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Entry point for the PCPlay launcher (add-on contract version 1).
 *
 * 1. Checks that PCPlay sent the request.
 * 2. Brings the add-on's private copy of the game up to date.
 * 3. Starts krkr2's GameActivity on that copy.
 *
 * Part of the PCPlay KiriKiri add-on overlay.
 */
public final class RunGameActivity extends AppCompatActivity {
    private static final String TAG = "PCPlayKiriKiri";
    /** Only one game is prepared at a time. */
    private static final AtomicBoolean BUSY = new AtomicBoolean(false);

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private volatile boolean ownsBusy;

    private TextView status;
    private LinearProgressIndicator bar;
    private MaterialButton button;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        buildUi();

        final Uri folder;
        try {
            folder = PcPlayCaller.verify(this);
        } catch (PcPlayCaller.Rejected rejected) {
            showError(rejected.getMessage());
            return;
        }
        if (!BUSY.compareAndSet(false, true)) {
            showError("The add-on is already preparing a game. Wait for it to finish.");
            return;
        }
        ownsBusy = true;
        // Keep the screen on while copying: phones pause apps whose screen
        // turned off, which stalls a long copy halfway.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        Intent intent = getIntent();
        String title = clean(intent.getStringExtra(PcPlayCaller.EXTRA_GAME_TITLE), 80);
        String gameId = intent.getStringExtra(PcPlayCaller.EXTRA_GAME_ID);
        if (gameId == null || gameId.isEmpty()) {
            gameId = folder.toString();
        }
        setTitle(title.isEmpty() ? getString(R.string.pcplay_addon_name) : title);
        ((TextView) findViewById(android.R.id.title)).setText(title.isEmpty() ? "KiriKiri game" : title);

        final File target = GameMirror.folderFor(this, gameId);
        worker.execute(() -> prepare(folder, target));
    }

    private void prepare(Uri folder, File target) {
        try {
            GameMirror mirror = new GameMirror(this, folder, cancelled);
            File game = mirror.sync(target, new GameMirror.Progress() {
                private long lastPost;

                @Override
                public void onScan(int files) {
                    post("Checking game files… " + files, -1);
                }

                @Override
                public void onCopy(long copied, long total, String name) {
                    long now = android.os.SystemClock.elapsedRealtime();
                    if (total <= 0 || (copied < total && now - lastPost < 250)) {
                        return; // at most four screen updates a second
                    }
                    lastPost = now;
                    int percent = (int) Math.min(100, copied * 100 / total);
                    post("Copying game files (first launch or after an update). Keep this screen open.\n"
                            + GameMirror.readable(copied) + " of " + GameMirror.readable(total)
                            + " · " + percent + "%", percent);
                }
            });
            String[] argv = {"--game", game.getPath()};
            try {
                EngineSettings.checkLaunch(argv);
            } catch (RuntimeException notAGame) {
                fail("The KiriKiri engine cannot start this folder. "
                        + clean(notAGame.getMessage(), 200));
                return;
            }
            main.post(() -> {
                if (isFinishing() || cancelled.get()) {
                    return;
                }
                startActivity(new Intent(this, GameActivity.class)
                        .putExtra(GameActivity.EXTRA_ARGUMENTS, argv));
                finish();
            });
        } catch (GameMirror.MirrorException userFacing) {
            fail(userFacing.getMessage());
        } catch (Exception unexpected) {
            // Details go to the phone's log only; the screen shows a plain message.
            Log.w(TAG, "Preparing the game failed: " + unexpected.getClass().getSimpleName());
            fail("The game could not be prepared. Check the phone's free space and try again.");
        } finally {
            release();
        }
    }

    @Override
    protected void onDestroy() {
        cancelled.set(true);
        worker.shutdownNow();
        super.onDestroy();
    }

    private void release() {
        if (ownsBusy) {
            ownsBusy = false;
            BUSY.set(false);
        }
    }

    // ------------------------------------------------------------------ UI

    private void buildUi() {
        int pad = dp(24);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        TextView heading = new TextView(this);
        heading.setId(android.R.id.title);
        heading.setTextSize(22);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        heading.setText("KiriKiri game");
        root.addView(heading);

        status = new TextView(this);
        status.setTextSize(16);
        status.setPadding(0, dp(12), 0, dp(12));
        status.setText("Getting the game ready…");
        root.addView(status);

        bar = new LinearProgressIndicator(this);
        bar.setIndeterminate(true);
        root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        button = new MaterialButton(this);
        button.setText(android.R.string.cancel);
        button.setOnClickListener(v -> {
            cancelled.set(true);
            finish();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(16);
        root.addView(button, lp);

        setContentView(root);
    }

    private void post(String text, int percent) {
        main.post(() -> {
            status.setText(text);
            if (percent < 0) {
                bar.setIndeterminate(true);
            } else {
                bar.setIndeterminate(false);
                bar.setProgressCompat(percent, true);
            }
        });
    }

    private void fail(String message) {
        main.post(() -> showError(message));
    }

    private void showError(String message) {
        status.setText(message);
        bar.setVisibility(android.view.View.GONE);
        button.setText(android.R.string.ok);
        button.setOnClickListener(v -> finish());
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /** Removes control characters and limits length before showing outside text. */
    static String clean(String raw, int max) {
        if (raw == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length() && sb.length() < max; i++) {
            char c = raw.charAt(i);
            if (c < 0x20 || c == 0x7F || (c >= '‪' && c <= '‮') || (c >= '⁦' && c <= '⁩')) {
                continue;
            }
            sb.append(c);
        }
        return sb.toString().trim();
    }
}
