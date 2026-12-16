package com.mohammed.video;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.exoplayer.ExoPlayer;

@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public class PlayerActivity extends Activity {
  private static final int AUTO_HIDE_MS = 3000;
  private static final int SKIP_MS = 10000;
  private final java.util.ArrayList<PlayerButton> buttons = new java.util.ArrayList<>();
  private final Handler handler = new Handler(Looper.getMainLooper());
  private SurfaceView video;
  private ExoPlayer player;
  private FrameLayout root, viewport, chrome;
  private LinearLayout top, bottom, transport;
  private PlayerButton play, unlock;
  private TextView elapsed, total, feedback;
  private SeekBar seek;
  private View surfaceTouch;
  private Uri uri;
  private String name;
  private int position, videoWidth, videoHeight;
  private float speed = 1;
  private boolean prepared, foreground, ended, dragging, menuOpen, locked, crop, fingerDown;
  private boolean wantsPlay = true, controlsVisible = true, vault;
  private long lastSavedAt;

  private final Runnable hideControls = () -> setControlsVisible(false);
  private final Runnable clearFeedback = () -> feedback.setVisibility(View.GONE);
  private final Runnable tick =
      new Runnable() {
        @Override
        public void run() {
          if (!foreground) return;
          updateControls();
          if (isPlaying() && android.os.SystemClock.uptimeMillis() - lastSavedAt >= 5000)
            savePosition();
          handler.postDelayed(this, 250);
        }
      };

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    uri = getIntent().getData();
    if (uri == null) {
      finish();
      return;
    }
    vault = getIntent().getBooleanExtra("vault", false);
    if (vault) {
      if (!Vault.unlocked) {
        finish();
        return;
      }
      VaultActivity.hideFromRecents(this);
    }
    name = getIntent().getStringExtra("name");
    if (name == null || name.trim().isEmpty()) name = "الفيديو";
    position =
        saved == null
            ? getSharedPreferences("playback", MODE_PRIVATE).getInt(uri.toString(), 0)
            : saved.getInt("position");
    if (saved != null) {
      wantsPlay = saved.getBoolean("playing");
      speed = saved.getFloat("rate", 1);
      crop = saved.getBoolean("crop");
      locked = saved.getBoolean("locked");
    }
    // The window decor must exist before touching the insets controller (crashes on Android 17).
    getWindow().getDecorView();
    buildScreen();
    configureWindow();
    setVolumeControlStream(AudioManager.STREAM_MUSIC);
    player = new ExoPlayer.Builder(this).build();
    player.setAudioAttributes(
        new AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build(),
        true);
    player.setHandleAudioBecomingNoisy(true);
    player.setVideoSurfaceView(video);
    player.addListener(
        new Player.Listener() {
          @Override
          public void onVideoSizeChanged(VideoSize size) {
            if (size.width <= 0 || size.height <= 0) return;
            videoWidth = Math.round(size.width * size.pixelWidthHeightRatio);
            videoHeight = size.height;
            layoutVideo();
          }

          @Override
          public void onPlaybackStateChanged(int state) {
            if (state == Player.STATE_READY && !prepared) {
              prepared = true;
              int duration = duration();
              seek.setMax(duration);
              seek.setEnabled(duration > 0);
              if (wantsPlay && foreground) startPlayback();
              updateControls();
              scheduleHide();
            } else if (state == Player.STATE_ENDED) {
              ended = true;
              wantsPlay = false;
              position = 0;
              player.setPlayWhenReady(false);
              getSharedPreferences("playback", MODE_PRIVATE).edit().remove(uri.toString()).apply();
              getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
              updateControls();
              setControlsVisible(true);
            }
          }

          @Override
          public void onIsPlayingChanged(boolean playing) {
            updateControls();
          }

          @Override
          public void onPlayerError(PlaybackException error) {
            prepared = false;
            wantsPlay = false;
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            if (isFinishing() || isDestroyed()) return;
            showDialog(
                new AlertDialog.Builder(PlayerActivity.this)
                    .setTitle("تعذّر تشغيل الفيديو")
                    .setMessage("تحقّق من توفر الملف ودعم ترميزه على جهازك.\n" + error.getErrorCodeName())
                    .setPositiveButton("رجوع", (d, w) -> finish()));
          }
        });
    player.setMediaItem(MediaItem.fromUri(uri), Math.max(0, position));
    player.setPlaybackSpeed(speed);
    player.prepare();
  }

  private int duration() {
    if (player == null) return 0;
    long d = player.getDuration();
    return d == C.TIME_UNSET || d <= 0 ? 0 : (int) Math.min(Integer.MAX_VALUE, d);
  }

  private int current() {
    return player == null ? 0 : (int) Math.max(0, Math.min(Integer.MAX_VALUE, player.getCurrentPosition()));
  }

  private void configureWindow() {
    getWindow().setStatusBarColor(Color.TRANSPARENT);
    getWindow().setNavigationBarColor(Color.TRANSPARENT);
    getWindow().setNavigationBarContrastEnforced(false);
    WindowManager.LayoutParams params = getWindow().getAttributes();
    params.layoutInDisplayCutoutMode =
        Build.VERSION.SDK_INT >= 30
            ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
    getWindow().setAttributes(params);
    if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
    enterFullscreen();
  }

  private void enterFullscreen() {
    if (Build.VERSION.SDK_INT >= 30) {
      WindowInsetsController controller = getWindow().getDecorView().getWindowInsetsController();
      if (controller != null) {
        controller.setSystemBarsBehavior(
            WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        controller.hide(WindowInsets.Type.systemBars());
      }
    } else {
      getWindow()
          .getDecorView()
          .setSystemUiVisibility(
              View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                  | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                  | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                  | View.SYSTEM_UI_FLAG_FULLSCREEN
                  | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                  | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }
  }

  private void buildScreen() {
    root = new FrameLayout(this);
    root.setBackgroundColor(Color.BLACK);
    root.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
    viewport = new FrameLayout(this);
    viewport.setClipChildren(true);
    root.addView(viewport, frame(-1, -1, Gravity.CENTER));
    video = new SurfaceView(this);
    video.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    viewport.addView(video, frame(-1, -1, Gravity.CENTER));
    viewport.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> layoutVideo());

    surfaceTouch = new View(this);
    surfaceTouch.setContentDescription("إظهار أو إخفاء أدوات المشغّل");
    surfaceTouch.setFocusable(true);
    surfaceTouch.setOnClickListener(v -> setControlsVisible(!controlsVisible));
    surfaceTouch.setOnTouchListener(new PlayerGestures());
    root.addView(surfaceTouch, frame(-1, -1, Gravity.CENTER));

    chrome = new FrameLayout(this);
    root.addView(chrome, frame(-1, -1, Gravity.CENTER));
    top = Ui.row(this);
    top.setPadding(dp(12), dp(6), dp(12), dp(20));
    top.setBackground(scrim(true));
    top.addView(button("back", "رجوع", this::finish), row(48, 48));
    TextView title = Ui.text(this, name, 16, Color.WHITE);
    title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    title.setSingleLine();
    title.setEllipsize(TextUtils.TruncateAt.END);
    title.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
    title.setPadding(dp(10), 0, dp(10), 0);
    top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
    top.addView(button("more", "خيارات المشغّل", this::showOptions), row(48, 48));
    chrome.addView(top, frame(-1, -2, Gravity.TOP));

    transport = Ui.row(this);
    transport.setGravity(Gravity.CENTER);
    transport.addView(button("rewind", "رجوع ١٠ ثوانٍ", () -> seekBy(-SKIP_MS)), row(56, 56));
    play = button("pause", "إيقاف مؤقت", this::togglePlayback);
    LinearLayout.LayoutParams playBounds = row(68, 68);
    playBounds.setMargins(dp(16), 0, dp(16), 0);
    transport.addView(play, playBounds);
    transport.addView(button("forward", "تقديم ١٠ ثوانٍ", () -> seekBy(SKIP_MS)), row(56, 56));
    chrome.addView(transport, frame(-2, -2, Gravity.CENTER));

    bottom = Ui.row(this);
    bottom.setPadding(dp(12), dp(22), dp(12), dp(8));
    bottom.setBackground(scrim(false));
    elapsed = timestamp();
    total = timestamp();
    total.setTextColor(0xffb8c4d6);
    bottom.addView(elapsed, row(-2, -2));
    seek = new SeekBar(this);
    seek.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
    seek.setContentDescription("موضع التشغيل");
    seek.setProgressTintList(ColorStateList.valueOf(Ui.ACCENT));
    seek.setProgressBackgroundTintList(ColorStateList.valueOf(0x88ffffff));
    seek.setThumbTintList(ColorStateList.valueOf(Ui.ACCENT));
    seek.setEnabled(false);
    seek.setOnSeekBarChangeListener(
        new SeekBar.OnSeekBarChangeListener() {
          @Override
          public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
            if (!fromUser) return;
            elapsed.setText(Ui.time(value));
            if (!dragging) seekTo(value);
          }

          @Override
          public void onStartTrackingTouch(SeekBar bar) {
            dragging = true;
            handler.removeCallbacks(hideControls);
          }

          @Override
          public void onStopTrackingTouch(SeekBar bar) {
            dragging = false;
            seekTo(bar.getProgress());
            scheduleHide();
          }
        });
    bottom.addView(seek, new LinearLayout.LayoutParams(0, dp(48), 1));
    bottom.addView(total, row(-2, -2));
    PlayerButton rotate = button("rotate", "تدوير الشاشة", this::rotate);
    LinearLayout.LayoutParams rotateBounds = row(48, 48);
    rotateBounds.leftMargin = dp(5);
    bottom.addView(rotate, rotateBounds);
    chrome.addView(bottom, frame(-1, -2, Gravity.BOTTOM));

    unlock = button("unlock", "فك قفل اللمس", () -> setLocked(false));
    FrameLayout.LayoutParams unlockBounds = frame(dp(58), dp(58), Gravity.BOTTOM | Gravity.LEFT);
    unlockBounds.setMargins(dp(18), 0, 0, dp(18));
    chrome.addView(unlock, unlockBounds);

    feedback = Ui.text(this, "", 14, Color.WHITE);
    feedback.setGravity(Gravity.CENTER);
    feedback.setPadding(dp(16), dp(11), dp(16), dp(11));
    feedback.setBackground(Ui.shape(0xd90d1420, dp(20)));
    feedback.setVisibility(View.GONE);
    FrameLayout.LayoutParams feedbackBounds =
        frame(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.TOP);
    feedbackBounds.topMargin = dp(66);
    chrome.setClipChildren(false);
    root.addView(feedback, feedbackBounds);

    root.setOnApplyWindowInsetsListener(
        (v, insets) -> {
          if (Build.VERSION.SDK_INT >= 30) {
            Insets safe = insets.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout());
            chrome.setPadding(safe.left, safe.top, safe.right, safe.bottom);
          } else if (insets.getDisplayCutout() != null) {
            android.view.DisplayCutout cutout = insets.getDisplayCutout();
            chrome.setPadding(
                cutout.getSafeInsetLeft(),
                cutout.getSafeInsetTop(),
                cutout.getSafeInsetRight(),
                cutout.getSafeInsetBottom());
          }
          return insets;
        });
    surfaceTouch.setAccessibilityDelegate(
        new View.AccessibilityDelegate() {
          @Override
          public void onInitializeAccessibilityNodeInfo(
              View view, android.view.accessibility.AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(view, info);
            if (!locked) {
              info.addAction(
                  new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                      R.id.player_toggle_playback, isPlaying() ? "إيقاف مؤقت" : "تشغيل"));
            }
          }

          @Override
          public boolean performAccessibilityAction(View view, int action, Bundle args) {
            if (action == R.id.player_toggle_playback && !locked) {
              togglePlayback();
              return true;
            }
            return super.performAccessibilityAction(view, action, args);
          }
        });
    setContentView(root);
    setControlsVisible(true);
  }

  private int dp(int n) {
    return Ui.dp(this, n);
  }

  private LinearLayout.LayoutParams row(int w, int h) {
    return new LinearLayout.LayoutParams(w < 0 ? w : dp(w), h < 0 ? h : dp(h));
  }

  private FrameLayout.LayoutParams frame(int w, int h, int gravity) {
    return new FrameLayout.LayoutParams(w, h, gravity);
  }

  private GradientDrawable scrim(boolean topEdge) {
    int dark = option("contrast", false) ? 0xe9000000 : 0xbc000000;
    return new GradientDrawable(
        topEdge ? GradientDrawable.Orientation.TOP_BOTTOM : GradientDrawable.Orientation.BOTTOM_TOP,
        new int[] {dark, 0x00000000});
  }

  private TextView timestamp() {
    TextView view = Ui.text(this, "0:00", 12, Color.WHITE);
    view.setSingleLine(true);
    view.setTextDirection(View.TEXT_DIRECTION_LTR);
    view.setFontFeatureSettings("tnum");
    return view;
  }

  private PlayerButton button(String icon, String description, Runnable action) {
    PlayerButton view = new PlayerButton(this, icon, description);
    buttons.add(view);
    view.setHighContrast(option("contrast", false));
    view.setOnClickListener(
        v -> {
          action.run();
          scheduleHide();
        });
    return view;
  }

  private void layoutVideo() {
    if (videoWidth <= 0
        || videoHeight <= 0
        || viewport.getWidth() <= 0
        || viewport.getHeight() <= 0) return;
    int[] size =
        PlayerLayout.videoSize(
            viewport.getWidth(), viewport.getHeight(), videoWidth, videoHeight, crop);
    FrameLayout.LayoutParams bounds = (FrameLayout.LayoutParams) video.getLayoutParams();
    if (bounds.width != size[0] || bounds.height != size[1]) {
      bounds.width = size[0];
      bounds.height = size[1];
      video.setLayoutParams(bounds);
    }
  }

  private void setControlsVisible(boolean show) {
    controlsVisible = show;
    handler.removeCallbacks(hideControls);
    chrome.animate().cancel();
    if (show) {
      chrome.setVisibility(View.VISIBLE);
      chrome.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
      top.setVisibility(locked ? View.GONE : View.VISIBLE);
      bottom.setVisibility(locked ? View.GONE : View.VISIBLE);
      transport.setVisibility(locked ? View.GONE : View.VISIBLE);
      unlock.setVisibility(locked ? View.VISIBLE : View.GONE);
      chrome.animate().alpha(1).setDuration(140).withEndAction(null).start();
      scheduleHide();
    } else {
      chrome.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
      chrome
          .animate()
          .alpha(0)
          .setDuration(160)
          .withEndAction(
              () -> {
                if (!controlsVisible) chrome.setVisibility(View.GONE);
              })
          .start();
    }
  }

  private boolean option(String key, boolean fallback) {
    return getSharedPreferences("player_options", MODE_PRIVATE).getBoolean(key, fallback);
  }

  private void scheduleHide() {
    handler.removeCallbacks(hideControls);
    if (!foreground
        || !controlsVisible
        || dragging
        || fingerDown
        || menuOpen
        || option("keep_controls", false)) return;
    AccessibilityManager manager = getSystemService(AccessibilityManager.class);
    if (manager != null && manager.isTouchExplorationEnabled()) return;
    if (!root.isInTouchMode() && chrome.hasFocus()) return;
    int delay =
        manager == null
            ? AUTO_HIDE_MS
            : manager.getRecommendedTimeoutMillis(
                AUTO_HIDE_MS,
                AccessibilityManager.FLAG_CONTENT_CONTROLS
                    | AccessibilityManager.FLAG_CONTENT_TEXT
                    | AccessibilityManager.FLAG_CONTENT_ICONS);
    handler.postDelayed(hideControls, delay);
  }

  @Override
  public boolean dispatchTouchEvent(MotionEvent event) {
    switch (event.getActionMasked()) {
      case MotionEvent.ACTION_DOWN -> {
        fingerDown = true;
        handler.removeCallbacks(hideControls);
      }
      case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> fingerDown = false;
      default -> {}
    }
    boolean handled = super.dispatchTouchEvent(event);
    if (!fingerDown) scheduleHide();
    return handled;
  }

  private void showOptions() {
    String[] items = {
      "حرق الترجمة SRT",
      "سرعة التشغيل · " + speed + "×",
      crop ? "احتواء الصورة كاملة" : "ملء الشاشة بالقص",
      "قفل اللمس",
      "تسهيل الاستخدام"
    };
    showDialog(
        new AlertDialog.Builder(this)
            .setTitle("خيارات المشغّل")
            .setItems(
                vault ? java.util.Arrays.copyOfRange(items, 1, items.length) : items,
                (d, index) -> {
                  // Burning reads and writes gallery files, so it is left out of the private folder.
                  switch (vault ? index + 1 : index) {
                    case 0 -> openBurn();
                    case 1 -> showSpeed();
                    case 2 -> {
                      crop = !crop;
                      layoutVideo();
                      showFeedback(crop ? "ملء الشاشة" : "احتواء الصورة");
                    }
                    case 3 -> setLocked(true);
                    case 4 -> showAccessibility();
                    default -> {}
                  }
                }));
  }

  private void showSpeed() {
    float[] choices = {.5f, .75f, 1, 1.25f, 1.5f, 2};
    int index = 2;
    for (int i = 0; i < choices.length; i++) if (choices[i] == speed) index = i;
    showDialog(
        new AlertDialog.Builder(this)
            .setTitle("سرعة التشغيل")
            .setSingleChoiceItems(
                new String[] {"0.5×", "0.75×", "1×", "1.25×", "1.5×", "2×"},
                index,
                (dialog, choice) -> {
                  speed = choices[choice];
                  if (isPlaying()) applySpeed();
                  dialog.dismiss();
                }));
  }

  private void showAccessibility() {
    String[] keys = {"keep_controls", "contrast", "gestures"};
    boolean[] checked = {option(keys[0], false), option(keys[1], false), option(keys[2], true)};
    showDialog(
        new AlertDialog.Builder(this)
            .setTitle("تسهيل الاستخدام")
            .setMultiChoiceItems(
                new String[] {
                  "إبقاء أدوات التحكم ظاهرة", "تباين أعلى للأدوات", "إيماءات السحب واللمس المزدوج"
                },
                checked,
                (d, index, value) -> {
                  getSharedPreferences("player_options", MODE_PRIVATE)
                      .edit()
                      .putBoolean(keys[index], value)
                      .apply();
                  top.setBackground(scrim(true));
                  bottom.setBackground(scrim(false));
                  if (index == 1) for (PlayerButton button : buttons) button.setHighContrast(value);
                })
            .setPositiveButton("تم", null));
  }

  private void showDialog(AlertDialog.Builder builder) {
    menuOpen = true;
    handler.removeCallbacks(hideControls);
    AlertDialog dialog = builder.create();
    dialog.setOnDismissListener(
        d -> {
          // A menu item can open another dialog before its own dismiss callback runs.
          root.post(
              () -> {
                menuOpen = activeDialog != null && activeDialog.isShowing();
                if (!menuOpen) {
                  enterFullscreen();
                  scheduleHide();
                }
              });
        });
    activeDialog = dialog;
    dialog.show();
  }

  private AlertDialog activeDialog;

  private void setLocked(boolean value) {
    locked = value;
    setControlsVisible(true);
    showFeedback(locked ? "اللمس مقفل" : "تم فك القفل");
  }

  private void openBurn() {
    savePosition();
    wantsPlay = false;
    if (player != null) player.setPlayWhenReady(false);
    startActivity(new Intent(this, BurnActivity.class).setData(uri).putExtra("name", name));
  }

  private void rotate() {
    boolean landscape =
        getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    setRequestedOrientation(
        landscape
            ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
  }

  private boolean isPlaying() {
    return prepared && player != null && player.isPlaying();
  }

  private void startPlayback() {
    if (player == null) return;
    player.setPlayWhenReady(true);
    applySpeed();
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
  }

  private void applySpeed() {
    if (player == null) return;
    player.setPlaybackSpeed(speed);
  }

  private void togglePlayback() {
    if (!prepared) return;
    if (isPlaying()) {
      wantsPlay = false;
      if (player != null) player.setPlayWhenReady(false);
      savePosition();
      getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    } else {
      if (ended) seekTo(0);
      wantsPlay = true;
      startPlayback();
    }
    updateControls();
    scheduleHide();
  }

  private void seekBy(int delta) {
    if (!prepared) return;
    seekTo((long) current() + delta);
    showFeedback(delta < 0 ? "رجوع ١٠ ثوانٍ" : "تقديم ١٠ ثوانٍ");
  }

  private void seekTo(long target) {
    if (!prepared || duration() <= 0) return;
    ended = false;
    position = PlayerLayout.clampPosition(target, duration());
    player.seekTo(position);
    seek.setProgress(position);
    elapsed.setText(Ui.time(position));
  }

  private void updateControls() {
    if (!prepared) return;
    boolean playing = player != null && player.getPlayWhenReady() && !ended;
    play.setIcon(playing ? "pause" : "play", playing ? "إيقاف مؤقت" : "تشغيل");
    if (!dragging) {
      int current = current();
      if (seek.getMax() != duration()) seek.setMax(duration());
      seek.setProgress(current);
      elapsed.setText(Ui.time(current));
      total.setText(Ui.time(duration()));
    }
  }

  private void showFeedback(String text) {
    feedback.setText(text);
    feedback.setVisibility(View.VISIBLE);
    handler.removeCallbacks(clearFeedback);
    handler.postDelayed(clearFeedback, 900);
  }

  private final class PlayerGestures implements View.OnTouchListener {
    private final AudioManager audio = getSystemService(AudioManager.class);
    private final int slop = ViewConfiguration.get(PlayerActivity.this).getScaledTouchSlop();
    private final GestureDetector taps =
        new GestureDetector(
            PlayerActivity.this,
            new GestureDetector.SimpleOnGestureListener() {
              @Override
              public boolean onDown(MotionEvent event) {
                return true;
              }

              @Override
              public boolean onSingleTapConfirmed(MotionEvent event) {
                return surfaceTouch.performClick();
              }

              @Override
              public boolean onDoubleTap(MotionEvent event) {
                if (locked || !option("gestures", true)) return surfaceTouch.performClick();
                float fraction = event.getX() / surfaceTouch.getWidth();
                if (fraction < .35f) seekBy(-SKIP_MS);
                else if (fraction > .65f) seekBy(SKIP_MS);
                else togglePlayback();
                return true;
              }
            });
    private float x, y, brightness;
    private int volume, initialPosition;
    private Mode mode = Mode.NONE;

    private enum Mode {
      NONE,
      SEEK,
      BRIGHTNESS,
      VOLUME
    }

    private int scrubPosition;

    PlayerGestures() {
      taps.setIsLongpressEnabled(false);
    }

    @Override
    public boolean onTouch(View view, MotionEvent event) {
      if (locked || !option("gestures", true)) return taps.onTouchEvent(event);
      switch (event.getActionMasked()) {
        case MotionEvent.ACTION_DOWN -> {
          mode = Mode.NONE;
          x = event.getX();
          y = event.getY();
          initialPosition = prepared ? current() : 0;
          volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
          brightness = getWindow().getAttributes().screenBrightness;
          if (brightness < 0) {
            brightness =
                android.provider.Settings.System.getInt(
                        getContentResolver(),
                        android.provider.Settings.System.SCREEN_BRIGHTNESS,
                        128)
                    / 255f;
          }
          return taps.onTouchEvent(event);
        }
        case MotionEvent.ACTION_MOVE -> {
          if (!prepared || event.getPointerCount() != 1) return taps.onTouchEvent(event);
          float dx = event.getX() - x, dy = event.getY() - y;
          if (mode == Mode.NONE && Math.max(Math.abs(dx), Math.abs(dy)) > slop) {
            mode =
                Math.abs(dx) > Math.abs(dy)
                    ? Mode.SEEK
                    : x < view.getWidth() / 2f ? Mode.BRIGHTNESS : Mode.VOLUME;
            MotionEvent cancel = MotionEvent.obtain(event);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            taps.onTouchEvent(cancel);
            cancel.recycle();
          }
          if (mode == Mode.SEEK) {
            int duration = duration();
            scrubPosition =
                PlayerLayout.clampPosition(
                    (long) initialPosition + Math.round(dx / view.getWidth() * Math.min(duration, 120000)),
                    duration);
            showFeedback(Ui.time(scrubPosition) + " / " + Ui.time(duration));
          } else if (mode == Mode.VOLUME) {
            int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int level =
                Math.max(0, Math.min(max, volume - Math.round(dy / view.getHeight() * max * 2)));
            if (level != audio.getStreamVolume(AudioManager.STREAM_MUSIC)) {
              try {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, level, 0);
              } catch (SecurityException ignored) {
                return true;
              }
            }
            showFeedback("الصوت " + Math.round(100f * level / Math.max(1, max)) + "٪");
          } else if (mode == Mode.BRIGHTNESS) {
            float level = Math.max(.02f, Math.min(1, brightness - dy / view.getHeight() * 2));
            WindowManager.LayoutParams attrs = getWindow().getAttributes();
            attrs.screenBrightness = level;
            getWindow().setAttributes(attrs);
            showFeedback("السطوع " + Math.round(100 * level) + "٪");
          } else return taps.onTouchEvent(event);
          return true;
        }
        case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
          if (mode == Mode.NONE) return taps.onTouchEvent(event);
          if (mode == Mode.SEEK && event.getActionMasked() == MotionEvent.ACTION_UP)
            seekTo(scrubPosition);
          mode = Mode.NONE;
          return true;
        }
        default -> {
          return true;
        }
      }
    }
  }

  @Override
  public boolean onKeyDown(int keyCode, KeyEvent event) {
    if (!locked && prepared)
      switch (keyCode) {
        case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> {
          if (event.getRepeatCount() == 0) togglePlayback();
          return true;
        }
        case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
          seekBy(SKIP_MS);
          return true;
        }
        case KeyEvent.KEYCODE_MEDIA_REWIND -> {
          seekBy(-SKIP_MS);
          return true;
        }
        default -> {}
      }
    return super.onKeyDown(keyCode, event);
  }

  private void savePosition() {
    if (!prepared || ended) return;
    position = current();
    lastSavedAt = android.os.SystemClock.uptimeMillis();
    android.content.SharedPreferences.Editor edit =
        getSharedPreferences("playback", MODE_PRIVATE).edit().putInt(uri.toString(), position);
    // Private videos never appear in the home screen's "continue watching" card.
    if (!vault) edit.putString("lastUri", uri.toString()).putString("lastName", name);
    edit.apply();
  }

  @Override
  protected void onStart() {
    super.onStart();
    if (vault && !Vault.unlocked) finish();
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (video == null) return;
    foreground = true;
    enterFullscreen();
    if (prepared && wantsPlay) startPlayback();
    handler.removeCallbacks(tick);
    handler.post(tick);
    scheduleHide();
  }

  @Override
  protected void onPause() {
    foreground = false;
    fingerDown = false;
    dragging = false;
    handler.removeCallbacks(tick);
    handler.removeCallbacks(hideControls);
    if (prepared) {
      savePosition();
      if (player != null) player.setPlayWhenReady(false);
    }
    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    super.onPause();
  }

  @Override
  public void onWindowFocusChanged(boolean hasFocus) {
    super.onWindowFocusChanged(hasFocus);
    if (hasFocus && !menuOpen) enterFullscreen();
  }

  @Override
  protected void onSaveInstanceState(Bundle out) {
    super.onSaveInstanceState(out);
    savePosition();
    out.putInt("position", position);
    out.putBoolean("playing", wantsPlay);
    out.putFloat("rate", speed);
    out.putBoolean("crop", crop);
    out.putBoolean("locked", locked);
  }

  @Override
  protected void onDestroy() {
    handler.removeCallbacksAndMessages(null);
    if (player != null) {
      player.release();
      player = null;
    }
    super.onDestroy();
  }
}
