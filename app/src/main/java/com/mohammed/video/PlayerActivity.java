package com.mohammed.video;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ActivityInfo;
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
import android.view.HapticFeedbackConstants;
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
import androidx.media3.exoplayer.SeekParameters;

@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public class PlayerActivity extends Activity {
  private static final int AUTO_HIDE_MS = 3000;
  private static final int SKIP_MS = 10000;
  private static final int SUBTITLE = 40;
  private static final String PIP_ACTION = "com.mohammed.video.FLOATING_BUTTON";

  /** The player in the floating window, so opening another video closes it. */
  private static java.lang.ref.WeakReference<PlayerActivity> floatingPlayer =
      new java.lang.ref.WeakReference<>(null);

  private final java.util.concurrent.ExecutorService io =
      java.util.concurrent.Executors.newSingleThreadExecutor();
  private CaptionView captions;
  private Sheet sheet;
  private View ask;
  private TextView title, loopStart, loopEnd;
  private LinearLayout loopBar;
  private PlayerButton previous, next;
  private final int[] pictureSize = {1, 1};
  private float zoom = 1, panX, panY;
  private int loopA = -1, loopB = -1;
  private boolean loopOn, saving, switching, askFirst, leaving;
  private boolean floating, started, openingOther, receiving;
  private final java.util.ArrayList<PlayerButton> buttons = new java.util.ArrayList<>();
  private final Handler handler = new Handler(Looper.getMainLooper());
  private SurfaceView video;
  private ExoPlayer player;
  private FrameLayout root, viewport, chrome;
  private LinearLayout top, bottom, transport;
  private PlayerButton play, unlock, rewind, forward;
  private TextView elapsed, total, feedback;
  private TimeBar seek;
  private PlayerFx fx;
  private View surfaceTouch, cover;
  private Uri uri;
  private String name;
  private int position, videoWidth, videoHeight;
  private float speed = 1;
  private boolean prepared, foreground, ended, dragging, menuOpen, locked, crop, fingerDown;
  private boolean wantsPlay = true, controlsVisible = true, vault;
  private boolean scrubbing, peeking, holding, resumeAfterScrub, seekPending, shownFirstFrame;
  private int scrubStart, scrubPosition, scrubShown;
  private long lastSavedAt, seekStarted;

  private final Runnable hideControls = () -> setControlsVisible(false);
  private final Runnable clearFeedback =
      () ->
          feedback
              .animate()
              .alpha(0)
              .setDuration(180)
              .withEndAction(() -> feedback.setVisibility(View.GONE));
  private final Runnable endPeek =
      () -> {
        peeking = false;
        layoutControls();
      };
  private final Runnable retryPreview =
      () -> {
        seekPending = false;
        previewFrame();
      };
  private final Runnable tick =
      new Runnable() {
        @Override
        public void run() {
          if (!foreground) return;
          updateControls();
          if (prepared && !scrubbing) {
            int at = current();
            captions.show(at);
            if (loopOn && loopB > 0 && at >= loopB && isPlaying()) seekTo(loopA);
          }
          if (isPlaying() && android.os.SystemClock.uptimeMillis() - lastSavedAt >= 5000)
            savePosition();
          // Often enough for the bar to move evenly while it is on screen.
          handler.postDelayed(this, isPlaying() && (controlsVisible || captions.active() || loopOn) ? 50 : 250);
        }
      };

  private void retick() {
    handler.removeCallbacks(tick);
    handler.post(tick);
  }

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    getWindow()
        .setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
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
    askFirst = saved == null && !getIntent().getBooleanExtra("resume", false);
    PlayerActivity other = floatingPlayer.get();
    if (other != null && other != this && !other.isFinishing()) other.finish();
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
          public void onRenderedFirstFrame() {
            if (!shownFirstFrame) {
              shownFirstFrame = true;
              switching = false;
              viewport
                  .animate()
                  .translationX(0)
                  .setDuration(300)
                  .setInterpolator(new android.view.animation.DecelerateInterpolator(2))
                  .withEndAction(null);
              cover.animate().alpha(0).setDuration(260).withEndAction(() -> cover.setVisibility(View.GONE));
            }
            // Also called after every seek: the picture has caught up with the finger.
            if (scrubbing) {
              seekPending = false;
              previewFrame();
            }
          }

          @Override
          public void onPlaybackStateChanged(int state) {
            if (state == Player.STATE_READY && !prepared) {
              prepared = true;
              switching = false;
              int duration = duration();
              seek.setMax(duration);
              seek.setEnabled(duration > 0);
              if (askFirst && position >= 5000 && position < duration - 3000) showAsk();
              else if (askFirst && position >= duration - 3000 && duration > 0) seekTo(0);
              askFirst = false;
              if (wantsPlay && foreground) startPlayback();
              updatePip();
              updateControls();
              scheduleHide();
            } else if (state == Player.STATE_ENDED && !scrubbing && loopOn && loopB > 0) {
              seekTo(loopA);
            } else if (state == Player.STATE_ENDED && !scrubbing) {
              ended = true;
              wantsPlay = false;
              position = 0;
              player.setPlayWhenReady(false);
              getSharedPreferences("playback", MODE_PRIVATE).edit().remove(uri.toString()).apply();
              getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
              updateControls();
              updatePip();
              setControlsVisible(true);
            }
          }

          @Override
          public void onIsPlayingChanged(boolean playing) {
            updateControls();
            updatePip();
          }

          @Override
          public void onPlayerError(PlaybackException error) {
            prepared = false;
            wantsPlay = false;
            switching = false;
            viewport.setTranslationX(0);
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
    loadSubtitles();
    updateQueueButtons();
    android.content.IntentFilter filter = new android.content.IntentFilter(PIP_ACTION);
    if (Build.VERSION.SDK_INT >= 33) registerReceiver(pipButtons, filter, RECEIVER_NOT_EXPORTED);
    else registerReceiver(pipButtons, filter);
    receiving = true;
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

    cover = new View(this);
    cover.setBackgroundColor(Color.BLACK);
    root.addView(cover, frame(-1, -1, Gravity.CENTER));

    surfaceTouch = new View(this);
    surfaceTouch.setContentDescription("إظهار أو إخفاء أدوات المشغّل");
    surfaceTouch.setFocusable(true);
    surfaceTouch.setOnClickListener(v -> setControlsVisible(!controlsVisible));
    surfaceTouch.setOnTouchListener(new PlayerGestures());
    root.addView(surfaceTouch, frame(-1, -1, Gravity.CENTER));

    captions = new CaptionView(this);
    root.addView(captions, frame(-1, -1, Gravity.CENTER));
    fx = new PlayerFx(this);
    root.addView(fx, frame(-1, -1, Gravity.CENTER));
    chrome = new FrameLayout(this);
    root.addView(chrome, frame(-1, -1, Gravity.CENTER));
    top = Ui.row(this);
    top.setPadding(dp(12), dp(6), dp(12), dp(20));
    top.setBackground(scrim(true));
    top.addView(button("back", "رجوع", this::leave), row(48, 48));
    title = Ui.text(this, name, 16, Color.WHITE);
    title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    title.setSingleLine();
    title.setEllipsize(TextUtils.TruncateAt.END);
    title.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
    title.setPadding(dp(10), 0, dp(10), 0);
    top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
    top.addView(button("camera", "حفظ لقطة", this::captureFrame), row(48, 48));
    top.addView(button("more", "خيارات المشغّل", this::showOptions), row(48, 48));
    chrome.addView(top, frame(-1, -2, Gravity.TOP));

    transport = Ui.row(this);
    transport.setGravity(Gravity.CENTER);
    previous = button("prev", "الفيديو السابق", () -> step(-1));
    next = button("next", "الفيديو التالي", () -> step(1));
    LinearLayout.LayoutParams beside = row(48, 48);
    beside.rightMargin = dp(6);
    transport.addView(previous, beside);
    rewind = button("rewind", "رجوع ١٠ ثوانٍ", () -> seekBy(-SKIP_MS));
    transport.addView(rewind, row(56, 56));
    play = button("pause", "إيقاف مؤقت", this::togglePlayback);
    LinearLayout.LayoutParams playBounds = row(68, 68);
    playBounds.setMargins(dp(16), 0, dp(16), 0);
    transport.addView(play, playBounds);
    forward = button("forward", "تقديم ١٠ ثوانٍ", () -> seekBy(SKIP_MS));
    transport.addView(forward, row(56, 56));
    beside = row(48, 48);
    beside.leftMargin = dp(6);
    transport.addView(next, beside);
    chrome.addView(transport, frame(-2, -2, Gravity.CENTER));

    bottom = Ui.column(this);
    bottom.setPadding(dp(12), dp(22), dp(12), dp(8));
    loopBar = Ui.row(this);
    loopBar.setGravity(Gravity.CENTER);
    loopBar.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
    loopStart = Ui.button(this, "", this::markLoopStart);
    loopEnd = Ui.button(this, "", this::markLoopEnd);
    for (TextView b : new TextView[] {loopStart, loopEnd}) {
      b.setBackground(Ui.shape(0xd9202632, dp(16)));
      LinearLayout.LayoutParams p = row(-2, 48);
      p.setMargins(dp(4), 0, dp(4), dp(4));
      loopBar.addView(b, p);
    }
    loopBar.addView(button("close", "إيقاف التكرار", () -> setLoop(false)), row(48, 48));
    loopBar.setVisibility(View.GONE);
    bottom.addView(loopBar, new LinearLayout.LayoutParams(-1, -2));
    LinearLayout line = Ui.row(this);
    bottom.addView(line, new LinearLayout.LayoutParams(-1, -2));
    bottom.setBackground(scrim(false));
    elapsed = timestamp();
    total = timestamp();
    total.setTextColor(0xffb8c4d6);
    line.addView(elapsed, row(-2, -2));
    seek = new TimeBar(this);
    seek.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
    seek.setContentDescription("موضع التشغيل");
    seek.setEnabled(false);
    seek.setOnSeekBarChangeListener(
        new SeekBar.OnSeekBarChangeListener() {
          @Override
          public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
            if (!fromUser) return;
            if (dragging) scrubTo(value);
            else seekTo(value);
          }

          @Override
          public void onStartTrackingTouch(SeekBar bar) {
            dragging = true;
            beginScrub();
          }

          @Override
          public void onStopTrackingTouch(SeekBar bar) {
            dragging = false;
            endScrub(true);
          }
        });
    line.addView(seek, new LinearLayout.LayoutParams(0, dp(48), 1));
    line.addView(total, row(-2, -2));
    PlayerButton rotate = button("rotate", "تدوير الشاشة", this::rotate);
    LinearLayout.LayoutParams rotateBounds = row(48, 48);
    rotateBounds.leftMargin = dp(5);
    line.addView(rotate, rotateBounds);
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
    for (View part : new View[] {top, transport, bottom, unlock}) part.setVisibility(View.GONE);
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
    pictureSize[0] = size[0];
    pictureSize[1] = size[1];
    setZoom(zoom, panX, panY);
    int shownHeight = Math.min(size[1], viewport.getHeight());
    fx.picture(Math.min(size[0], viewport.getWidth()), shownHeight);
    captions.picture((viewport.getHeight() + shownHeight) / 2f);
  }

  private void setControlsVisible(boolean show) {
    controlsVisible = show;
    handler.removeCallbacks(hideControls);
    layoutControls();
    if (show) scheduleHide();
  }

  /** While a swipe or a skip is shown, only the time bar stays: the rest would cover the picture. */
  private void layoutControls() {
    boolean free = !floating && !leaving && ask == null;
    boolean full = free && controlsVisible && !locked && !scrubbing && !peeking;
    boolean bar = free && !locked && (controlsVisible || scrubbing || peeking);
    glide(top, full, -dp(28), 1);
    glide(transport, full, 0, .86f);
    glide(bottom, bar, dp(28), 1);
    captions.lift(bar ? Math.max(dp(84), bottom.getHeight()) : floating ? 0 : dp(14));
    glide(unlock, free && locked && controlsVisible, dp(20), 1);
  }

  private void glide(View part, boolean show, int away, float shrink) {
    if (part.getTag() != null && (Boolean) part.getTag() == show) return;
    part.setTag(show);
    part.animate().cancel();
    if (show) {
      if (part.getVisibility() != View.VISIBLE) {
        part.setAlpha(0);
        part.setTranslationY(away);
        part.setScaleX(shrink);
        part.setScaleY(shrink);
        part.setVisibility(View.VISIBLE);
      }
      part.animate()
          .alpha(1)
          .translationY(0)
          .scaleX(1)
          .scaleY(1)
          .setDuration(220)
          .setInterpolator(new android.view.animation.DecelerateInterpolator(1.8f))
          .withEndAction(null);
    } else {
      part.animate()
          .alpha(0)
          .translationY(away)
          .scaleX(shrink)
          .scaleY(shrink)
          .setDuration(170)
          .setInterpolator(new android.view.animation.AccelerateInterpolator(1.4f))
          .withEndAction(() -> part.setVisibility(View.GONE));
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
        || scrubbing
        || fingerDown
        || menuOpen
        || sheet != null
        || ask != null
        || floating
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

  private Sheet openSheet(String title) {
    if (sheet != null) sheet.dismiss();
    handler.removeCallbacks(hideControls);
    sheet =
        new Sheet(
            this,
            title,
            () -> {
              sheet = null;
              scheduleHide();
            });
    return sheet;
  }

  private void showOptions() {
    Sheet s = openSheet("خيارات المشغّل");
    s.row("cc", "ترجمة SRT", captions.active() ? "ظاهرة" : null, this::showSubtitles);
    // Burning reads and writes gallery files, so it is left out of the private folder.
    if (!vault) s.row("burn", "حرق الترجمة في الفيديو", null, this::openBurn);
    s.row("compress", "ضغط الفيديو", null, this::openCompress);
    s.row("speed", "سرعة التشغيل", speed + "×", this::showSpeed);
    s.row(
        "fit",
        crop ? "احتواء الصورة كاملة" : "ملء الشاشة بالقص",
        null,
        () -> {
          crop = !crop;
          setZoom(1, 0, 0);
          layoutVideo();
          showFeedback(crop ? "ملء الشاشة" : "احتواء الصورة");
        });
    s.row("loop", "تكرار مقطع", loopOn ? "شغّال" : null, () -> setLoop(!loopOn));
    if (pipAllowed()) s.row("pip", "نافذة عائمة", null, this::enterPip);
    if (!vault) s.row("lock", "نقل للمجلد الآمن", null, this::moveToVault);
    s.row("unlock", "قفل اللمس", null, () -> setLocked(true));
    s.row("gear", "تسهيل الاستخدام", null, this::showAccessibility);
    s.show(root);
  }

  private void showSpeed() {
    float[] choices = {.5f, .75f, 1, 1.25f, 1.5f, 2};
    int index = 2;
    for (int i = 0; i < choices.length; i++) if (choices[i] == speed) index = i;
    Sheet s = openSheet("سرعة التشغيل");
    s.chips(
        new String[] {"0.5×", "0.75×", "1×", "1.25×", "1.5×", "2×"},
        index,
        false,
        choice -> {
          speed = choices[choice];
          applySpeed();
          showFeedback("السرعة " + speed + "×");
        });
    s.show(root);
  }

  // ---- Subtitles ----

  private void loadSubtitles() {
    captions.track(null, 0);
    captions.size(Subtitles.SIZES[Subtitles.size(this)]);
    java.io.File file = Subtitles.file(this, uri);
    if (file == null) return;
    Uri forVideo = uri;
    io.execute(
        () -> {
          try {
            SubtitleTrack track = Subtitles.load(file);
            handler.post(() -> showTrack(forVideo, track));
          } catch (Exception ignored) {
          }
        });
  }

  private void showTrack(Uri forVideo, SubtitleTrack track) {
    if (isDestroyed() || !forVideo.equals(uri)) return;
    captions.track(track, Subtitles.offset(this, uri));
    captions.show(current());
    retick();
  }

  private void showSubtitles() {
    Sheet s = openSheet("ترجمة SRT");
    boolean saved = Subtitles.file(this, uri) != null;
    s.row(
        "file",
        saved ? "اختيار ملف ثاني" : "اختيار ملف SRT",
        null,
        () -> {
          try {
            startActivityForResult(
                new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .setType("*/*")
                    .addCategory(Intent.CATEGORY_OPENABLE),
                SUBTITLE);
          } catch (android.content.ActivityNotFoundException e) {
            showFeedback("ما لقينا تطبيق ملفات");
          }
        });
    if (saved) {
      if (captions.active())
        s.row("close", "إخفاء الترجمة", null, () -> captions.track(null, 0));
      else s.row("cc", "إظهار الترجمة", null, this::loadSubtitles);
      TextView timing = s.note(timingText());
      int[] steps = {-500, -100, 100, 500};
      s.chips(
          new String[] {"−0.5", "−0.1", "+0.1", "+0.5"},
          -1,
          true,
          i -> {
            int value = Subtitles.offset(this, uri) + steps[i];
            Subtitles.offset(this, uri, value);
            captions.offset(value);
            captions.show(current());
            timing.setText(timingText());
          });
      s.note("حجم الخط");
      s.chips(
          new String[] {"صغير", "وسط", "كبير"},
          Subtitles.size(this),
          true,
          i -> {
            Subtitles.size(this, i);
            captions.size(Subtitles.SIZES[i]);
          });
      if (!vault) s.row("burn", "احرق هذي الترجمة في الفيديو", null, this::openBurn);
    }
    s.show(root);
  }

  private String timingText() {
    int ms = Subtitles.offset(this, uri);
    return "التوقيت: "
        + (ms == 0
            ? "مضبوط على الملف"
            : String.format(java.util.Locale.US, "%.1f", Math.abs(ms) / 1000f)
                + " ثانية "
                + (ms > 0 ? "تأخير" : "تقديم"));
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (request != SUBTITLE || result != RESULT_OK || data == null || data.getData() == null) return;
    Uri forVideo = uri, chosen = data.getData();
    io.execute(
        () -> {
          try {
            SubtitleTrack track = Subtitles.adopt(this, forVideo, chosen);
            handler.post(
                () -> {
                  showTrack(forVideo, track);
                  showFeedback("الترجمة جاهزة · " + track.cues.size() + " جملة");
                });
          } catch (Exception e) {
            String why = e.getMessage() == null ? "الملف مو SRT صالح" : e.getMessage();
            handler.post(() -> showFeedback("ما قدرنا نقرأ الترجمة: " + why));
          }
        });
  }

  // ---- Repeat a part ----

  private void setLoop(boolean on) {
    loopOn = on;
    loopA = loopB = -1;
    if (on) {
      loopA = current();
      setControlsVisible(true);
    }
    updateLoop();
  }

  private void updateLoop() {
    seek.loop(loopOn ? loopA : -1, loopOn ? loopB : -1);
    loopStart.setText("من " + Ui.time(Math.max(0, loopA)));
    loopEnd.setText(loopB < 0 ? "حدد النهاية هنا" : "إلى " + Ui.time(loopB));
    boolean shown = loopBar.getVisibility() == View.VISIBLE;
    if (shown != loopOn) {
      android.transition.TransitionManager.beginDelayedTransition(
          bottom, new android.transition.AutoTransition().setDuration(200));
      loopBar.setVisibility(loopOn ? View.VISIBLE : View.GONE);
      bottom.post(this::layoutControls);
    }
    retick();
    scheduleHide();
  }

  private void markLoopStart() {
    loopA = current();
    if (loopB >= 0 && loopB < loopA + 500) loopB = -1;
    updateLoop();
  }

  private void markLoopEnd() {
    if (current() < loopA + 500) {
      showFeedback("النهاية لازم تكون بعد البداية");
      return;
    }
    loopB = current();
    updateLoop();
    seekTo(loopA);
  }

  // ---- Save a frame ----

  private void captureFrame() {
    if (!prepared || saving) return;
    saving = true;
    fx.flash();
    surfaceTouch.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
    int at = current();
    Uri from = uri;
    String title = name.replaceAll("\\.[A-Za-z0-9]{2,4}$", "");
    boolean secret = vault;
    io.execute(
        () -> {
          String message;
          android.graphics.Bitmap small = null;
          try {
            android.graphics.Bitmap frame = Frames.grab(this, from, at);
            Frames.save(this, frame, title + " " + Ui.time(at).replace(':', '.'), secret);
            float s = Math.min(1, 720f / Math.max(frame.getWidth(), frame.getHeight()));
            small =
                android.graphics.Bitmap.createScaledBitmap(
                    frame,
                    Math.max(1, Math.round(frame.getWidth() * s)),
                    Math.max(1, Math.round(frame.getHeight() * s)),
                    true);
            message =
                (secret ? "انحفظت في المجلد الآمن" : "انحفظت في الاستديو")
                    + " · "
                    + frame.getWidth()
                    + "×"
                    + frame.getHeight();
          } catch (Exception | OutOfMemoryError e) {
            message = "ما قدرنا نحفظ اللقطة";
          }
          String text = message;
          android.graphics.Bitmap shot = small;
          handler.post(
              () -> {
                saving = false;
                if (isDestroyed()) return;
                if (shot != null) fx.shot(shot);
                showFeedback(text);
              });
        });
  }

  // ---- Private folder ----

  private void moveToVault() {
    savePosition();
    Intent move =
        new Intent(this, ImportActivity.class)
            .setAction(Intent.ACTION_SEND)
            .setType("video/*")
            .putExtra(Intent.EXTRA_STREAM, uri);
    startActivity(move);
    finish();
  }

  // ---- Next and previous ----

  private void step(int dir) {
    PlayQueue.Item item = PlayQueue.near(uri, dir);
    if (item == null || switching) return;
    savePosition();
    switching = true;
    if (ask != null) closeAsk();
    player.setPlayWhenReady(false);
    float away = root.getWidth() * .22f;
    cover.animate().cancel();
    cover.setVisibility(View.VISIBLE);
    cover.animate().alpha(1).setDuration(150).withEndAction(null);
    viewport
        .animate()
        .translationX(-dir * away)
        .setDuration(150)
        .setInterpolator(new android.view.animation.AccelerateInterpolator())
        .withEndAction(
            () -> {
              if (isDestroyed()) return;
              viewport.setTranslationX(dir * away);
              open(item.uri, item.name);
            });
    title.animate().alpha(0).setDuration(150);
  }

  /** Puts another video in this player and starts it as if it had just been tapped. */
  private void open(Uri next, String label) {
    uri = next;
    name = label;
    getIntent().setData(next).putExtra("name", label).putExtra("resume", false);
    getIntent().setSourceBounds(null);
    prepared = ended = shownFirstFrame = false;
    wantsPlay = true;
    askFirst = true;
    loopOn = false;
    loopA = loopB = -1;
    updateLoop();
    setZoom(1, 0, 0);
    title.setText(label);
    title.animate().alpha(1).setDuration(200);
    position = getSharedPreferences("playback", MODE_PRIVATE).getInt(uri.toString(), 0);
    seek.setProgress(0);
    player.setMediaItem(MediaItem.fromUri(uri), Math.max(0, position));
    player.prepare();
    loadSubtitles();
    updateQueueButtons();
  }

  private void updateQueueButtons() {
    boolean before = PlayQueue.near(uri, -1) != null, after = PlayQueue.near(uri, 1) != null;
    previous.setVisibility(before || after ? View.VISIBLE : View.GONE);
    next.setVisibility(before || after ? View.VISIBLE : View.GONE);
    previous.setEnabled(before);
    next.setEnabled(after);
  }

  // ---- Continue or start over ----

  private void showAsk() {
    wantsPlay = false;
    FrameLayout box = new FrameLayout(this);
    box.setClickable(true);
    box.setBackgroundColor(0x80000000);
    LinearLayout card = Ui.column(this);
    card.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
    card.setPadding(dp(20), dp(18), dp(20), dp(18));
    card.setBackground(Ui.shape(0xf215171c, dp(26)));
    TextView head = Ui.text(this, "وقفت عند " + Ui.time(position), 19, Ui.TEXT);
    Ui.bold(head);
    head.setGravity(Gravity.CENTER);
    card.addView(head, new LinearLayout.LayoutParams(-1, -2));
    Ui.Watched line = new Ui.Watched(this);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(4));
    lp.setMargins(0, dp(14), 0, dp(16));
    card.addView(line, lp);
    TextView go =
        Ui.button(
            this,
            "كمّل المشاهدة",
            () -> {
              closeAsk();
              wantsPlay = true;
              startPlayback();
            });
    go.setBackground(Ui.shape(Ui.ACCENT, dp(18)));
    go.setTextColor(Color.WHITE);
    card.addView(go, new LinearLayout.LayoutParams(-1, dp(50)));
    LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, dp(50));
    bp.topMargin = dp(10);
    card.addView(
        Ui.button(
            this,
            "من البداية",
            () -> {
              closeAsk();
              seekTo(0);
              wantsPlay = true;
              startPlayback();
            }),
        bp);
    int wide = Math.min(root.getWidth() - dp(48), dp(340));
    box.addView(card, frame(wide, -2, Gravity.CENTER));
    root.addView(box, frame(-1, -1, Gravity.CENTER));
    ask = box;
    layoutControls();
    box.setAlpha(0);
    box.animate().alpha(1).setDuration(200);
    card.setTranslationY(dp(70));
    card.setScaleX(.9f);
    card.setScaleY(.9f);
    card.animate()
        .translationY(0)
        .scaleX(1)
        .scaleY(1)
        .setDuration(420)
        .setInterpolator(new android.view.animation.OvershootInterpolator(1.5f));
    android.animation.ValueAnimator fill =
        android.animation.ValueAnimator.ofInt(0, Math.max(1001, position));
    fill.setDuration(650);
    fill.setInterpolator(new android.view.animation.DecelerateInterpolator(2));
    fill.addUpdateListener(v -> line.set((int) v.getAnimatedValue(), duration()));
    fill.start();
    go.requestFocus();
  }

  private void closeAsk() {
    View box = ask;
    if (box == null) return;
    ask = null;
    box.setClickable(false);
    box.animate().alpha(0).setDuration(170).withEndAction(() -> root.removeView(box));
    setControlsVisible(true);
  }

  // ---- Zoom ----

  private void setZoom(float value, float x, float y) {
    zoom = Math.max(1, Math.min(5, value));
    int[] size = pictureSize;
    float roomX = Math.max(0, (size[0] * zoom - viewport.getWidth()) / 2f);
    float roomY = Math.max(0, (size[1] * zoom - viewport.getHeight()) / 2f);
    panX = zoom == 1 ? 0 : Math.max(-roomX, Math.min(roomX, x));
    panY = zoom == 1 ? 0 : Math.max(-roomY, Math.min(roomY, y));
    video.setScaleX(zoom);
    video.setScaleY(zoom);
    video.setTranslationX(panX);
    video.setTranslationY(panY);
  }

  private void settleZoom() {
    if (zoom >= 1.06f || zoom == 1) return;
    setZoom(1, 0, 0);
  }

  // ---- Floating window ----

  private boolean pipAllowed() {
    return !vault
        && getPackageManager()
            .hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE);
  }

  private android.app.PictureInPictureParams pipParams() {
    int w = Math.max(1, videoWidth), h = Math.max(1, videoHeight);
    // Android accepts shapes between 1:2.39 and 2.39:1 only.
    double ratio = Math.max(.42, Math.min(2.38, w / (double) h));
    android.app.PictureInPictureParams.Builder b =
        new android.app.PictureInPictureParams.Builder()
            .setAspectRatio(new android.util.Rational((int) Math.round(ratio * 10000), 10000));
    android.graphics.Rect from = new android.graphics.Rect();
    if (zoom == 1 && video.getGlobalVisibleRect(from)) b.setSourceRectHint(from);
    boolean playing = wantsPlay && !ended;
    java.util.ArrayList<android.app.RemoteAction> actions = new java.util.ArrayList<>();
    actions.add(pipAction(1, R.drawable.pip_back, "رجوع ١٠ ثوانٍ"));
    actions.add(
        playing
            ? pipAction(2, R.drawable.pip_pause, "إيقاف مؤقت")
            : pipAction(2, R.drawable.pip_play, "تشغيل"));
    actions.add(pipAction(3, R.drawable.pip_ahead, "تقديم ١٠ ثوانٍ"));
    b.setActions(actions);
    if (Build.VERSION.SDK_INT >= 31)
      b.setAutoEnterEnabled(autoPip()).setSeamlessResizeEnabled(true);
    return b.build();
  }

  private android.app.RemoteAction pipAction(int what, int icon, String label) {
    return new android.app.RemoteAction(
        android.graphics.drawable.Icon.createWithResource(this, icon),
        label,
        label,
        android.app.PendingIntent.getBroadcast(
            this,
            what,
            new Intent(PIP_ACTION).setPackage(getPackageName()).putExtra("what", what),
            android.app.PendingIntent.FLAG_IMMUTABLE
                | android.app.PendingIntent.FLAG_UPDATE_CURRENT));
  }

  private boolean autoPip() {
    return option("auto_pip", true)
        && pipAllowed()
        && prepared
        && wantsPlay
        && !ended
        && ask == null
        && !leaving;
  }

  private void updatePip() {
    if (!pipAllowed() || isFinishing()) return;
    try {
      setPictureInPictureParams(pipParams());
    } catch (RuntimeException ignored) {
    }
  }

  private void enterPip() {
    if (!prepared) return;
    if (!wantsPlay) {
      wantsPlay = true;
      startPlayback();
    }
    try {
      if (!enterPictureInPictureMode(pipParams())) showFeedback("النافذة العائمة مقفلة من إعدادات الجوال");
    } catch (RuntimeException e) {
      showFeedback("النافذة العائمة مو متاحة على جوالك");
    }
  }

  @Override
  protected void onUserLeaveHint() {
    super.onUserLeaveHint();
    // From Android 12 the system does this itself, with a smoother animation.
    if (Build.VERSION.SDK_INT < 31 && !openingOther && autoPip()) enterPip();
  }

  @Override
  public void startActivityForResult(Intent intent, int request, Bundle options) {
    // Opening one of our own screens or the file picker is not leaving the video.
    openingOther = true;
    if (Build.VERSION.SDK_INT >= 31 && pipAllowed())
      setPictureInPictureParams(
          new android.app.PictureInPictureParams.Builder().setAutoEnterEnabled(false).build());
    super.startActivityForResult(intent, request, options);
  }

  @Override
  public void onPictureInPictureModeChanged(boolean in, Configuration config) {
    super.onPictureInPictureModeChanged(in, config);
    floating = in;
    if (in) {
      if (sheet != null) sheet.dismiss();
      endScrub(false);
      setHold(false);
      setZoom(1, 0, 0);
      feedback.setVisibility(View.GONE);
      floatingPlayer = new java.lang.ref.WeakReference<>(this);
      foreground = true;
      if (wantsPlay && prepared) startPlayback();
      retick();
    } else if (!started) {
      // The floating window was closed, not opened back up.
      finish();
      return;
    } else {
      enterFullscreen();
      controlsVisible = true;
    }
    fx.setVisibility(in ? View.GONE : View.VISIBLE);
    layoutControls();
    if (!in) scheduleHide();
  }

  private final android.content.BroadcastReceiver pipButtons =
      new android.content.BroadcastReceiver() {
        @Override
        public void onReceive(android.content.Context c, Intent i) {
          if (!floating) return;
          switch (i.getIntExtra("what", 0)) {
            case 1 -> seekTo((long) current() - SKIP_MS);
            case 2 -> togglePlayback();
            case 3 -> seekTo((long) current() + SKIP_MS);
            default -> {}
          }
          updatePip();
        }
      };

  // ---- Leaving ----

  /** Pulls the whole picture with the finger, showing the list behind it. */
  private void dragAway(float dx, float dy) {
    float p = Math.max(0, Math.min(1, dy / (root.getHeight() * .7f)));
    viewport.setTranslationX(dx * .75f);
    viewport.setTranslationY(Math.max(0, dy));
    viewport.setScaleX(1 - .42f * p);
    viewport.setScaleY(1 - .42f * p);
    root.setBackgroundColor(Math.round(255 * Math.max(0, 1 - p * 1.7f)) << 24);
    captions.setAlpha(Math.max(0, 1 - p * 5));
  }

  private void seeThrough(boolean on) {
    // Sideways the list would have to turn first, so the background just stays black there.
    if (Build.VERSION.SDK_INT >= 30
        && getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT)
      setTranslucent(on);
  }

  private void springBack() {
    viewport
        .animate()
        .translationX(0)
        .translationY(0)
        .scaleX(1)
        .scaleY(1)
        .setDuration(260)
        .setInterpolator(new android.view.animation.OvershootInterpolator(1.1f))
        .setUpdateListener(
            v -> {
              float left = Math.abs(1 - viewport.getScaleX()) / .42f;
              root.setBackgroundColor(
                  Math.round(255 * Math.max(0, Math.min(1, 1 - left * 1.7f))) << 24);
            })
        .withEndAction(
            () -> {
              viewport.animate().setUpdateListener(null);
              root.setBackgroundColor(Color.BLACK);
              if (!leaving) seeThrough(false);
            });
    captions.animate().alpha(1).setDuration(200);
  }

  /** Shrinks the video back into the thumbnail it was opened from, then closes. */
  private void leave() {
    if (leaving) return;
    leaving = true;
    savePosition();
    wantsPlay = false;
    if (player != null) player.setPlayWhenReady(false);
    controlsVisible = false;
    layoutControls();
    if (captions != null) captions.animate().alpha(0).setDuration(80);
    if (!shownFirstFrame || floating || root.getWidth() == 0) {
      finish();
      return;
    }
    updatePip();
    seeThrough(true);
    int startAlpha =
        root.getBackground() instanceof android.graphics.drawable.ColorDrawable
            ? ((android.graphics.drawable.ColorDrawable) root.getBackground()).getAlpha()
            : 255;
    android.graphics.Rect home = getIntent().getSourceBounds();
    boolean portrait =
        getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT;
    float w = Math.max(1, Math.min(pictureSize[0], viewport.getWidth()));
    float h = Math.max(1, Math.min(pictureSize[1], viewport.getHeight()));
    float scale = .55f, x = 0, y = root.getHeight() * .75f;
    if (home != null && portrait) {
      scale = Math.max(home.width() / w, home.height() / h);
      scale = Math.min(scale, 1);
      x = home.exactCenterX() - root.getWidth() / 2f;
      y = home.exactCenterY() - root.getHeight() / 2f;
    }
    viewport
        .animate()
        .translationX(x)
        .translationY(y)
        .scaleX(scale)
        .scaleY(scale)
        .setDuration(270)
        .setInterpolator(new android.view.animation.PathInterpolator(.3f, 0, .1f, 1))
        .setUpdateListener(
            v ->
                root.setBackgroundColor(
                    Math.round(startAlpha * (1 - v.getAnimatedFraction())) << 24))
        .withEndAction(this::finish);
  }

  @Override
  public void onBackPressed() {
    if (sheet != null) sheet.dismiss();
    else if (locked) setControlsVisible(true);
    else leave();
  }

  private void showAccessibility() {
    String[] keys = {"keep_controls", "contrast", "gestures", "auto_pip"};
    boolean[] checked = {option(keys[0], false), option(keys[1], false), option(keys[2], true), option(keys[3], true)
    };
    showDialog(
        new AlertDialog.Builder(this)
            .setTitle("تسهيل الاستخدام")
            .setMultiChoiceItems(
                new String[] {
                  "إبقاء أدوات التحكم ظاهرة",
                  "تباين أعلى للأدوات",
                  "إيماءات السحب واللمس المزدوج",
                  "نافذة عائمة لما تطلع من الفيديو"
                },
                checked,
                (d, index, value) -> {
                  getSharedPreferences("player_options", MODE_PRIVATE)
                      .edit()
                      .putBoolean(keys[index], value)
                      .apply();
                  updatePip();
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

  private boolean compressing;

  /** True when the original was deleted on the compress screen, so nothing is left to play here. */
  private boolean compressedAway() {
    android.content.SharedPreferences done = CompressService.state(this);
    return compressing
        && done.getBoolean("deleted", false)
        && uri.toString().equals(done.getString("source", ""));
  }

  private void openCompress() {
    savePosition();
    wantsPlay = false;
    if (player != null) player.setPlayWhenReady(false);
    compressing = true;
    startActivity(CompressActivity.open(this, uri, name, vault));
  }

  private void openBurn() {
    savePosition();
    wantsPlay = false;
    if (player != null) player.setPlayWhenReady(false);
    java.io.File srt = Subtitles.file(this, uri);
    startActivity(
        new Intent(this, BurnActivity.class)
            .setData(uri)
            .putExtra("name", name)
            .putExtra("srt", srt == null ? null : srt.getAbsolutePath())
            .putExtra("offset", Subtitles.offset(this, uri)));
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
    player.setPlaybackSpeed(holding ? 2 : speed);
  }

  private void togglePlayback() {
    if (!prepared) return;
    // Asking the player itself would be wrong for a moment after a seek, while it is loading.
    if (wantsPlay && !ended) {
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
    // From a button the buttons stay put, so it can be pressed again.
    PlayerButton pressed = delta < 0 ? rewind : forward;
    pressed.spin();
    if (!controlsVisible) {
      seekBy(delta, root.getWidth() * (delta < 0 ? .18f : .82f), root.getHeight() / 2f, false);
      return;
    }
    int[] at = new int[2], base = new int[2];
    pressed.getLocationInWindow(at);
    fx.getLocationInWindow(base);
    seekBy(
        delta,
        at[0] - base[0] + pressed.getWidth() / 2f,
        at[1] - base[1] + pressed.getHeight() / 2f,
        false);
  }

  private void seekBy(int delta, float x, float y, boolean gesture) {
    if (!prepared || duration() <= 0) return;
    int before = current();
    int moved = PlayerLayout.clampPosition((long) before + delta, duration()) - before;
    int seconds = Math.round(Math.abs(moved) / 1000f);
    if (!gesture && controlsVisible) fx.skipAt(delta < 0 ? -1 : 1, seconds, x, y);
    else fx.skip(delta < 0 ? -1 : 1, seconds, x, y);
    if (gesture || !controlsVisible) {
      peeking = true;
      layoutControls();
      handler.removeCallbacks(endPeek);
      handler.postDelayed(endPeek, PlayerFx.SKIP_WINDOW_MS + 250);
    }
    seekTo((long) before + delta);
  }

  /** Starts following the finger: playback waits and the picture moves with it. */
  private void beginScrub() {
    if (scrubbing || !prepared) return;
    scrubbing = true;
    scrubStart = scrubPosition = scrubShown = current();
    resumeAfterScrub = wantsPlay && !ended;
    player.setPlayWhenReady(false);
    seek.mark(scrubStart);
    handler.removeCallbacks(hideControls);
    layoutControls();
    surfaceTouch.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
  }

  private void scrubTo(int target) {
    if (!scrubbing) return;
    target = PlayerLayout.clampPosition(target, duration());
    boolean edge = target == 0 || target == duration();
    if (edge && target != scrubPosition)
      surfaceTouch.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
    scrubPosition = target;
    seek.setProgress(target);
    setTime(elapsed, target);
    fx.scrub(target, scrubStart, duration());
    captions.show(target);
    previewFrame();
  }

  /**
   * Shows the frame under the finger. Only one seek runs at a time, because piling them up is what
   * makes a preview stutter. Fast moves use the nearest keyframe, slow ones the exact frame.
   */
  private void previewFrame() {
    long now = android.os.SystemClock.uptimeMillis();
    if (!scrubbing || scrubShown == scrubPosition) return;
    if (seekPending && now - seekStarted < 350) return;
    seekPending = true;
    seekStarted = now;
    player.setSeekParameters(
        Math.abs(scrubPosition - scrubShown) > 2500
            ? SeekParameters.CLOSEST_SYNC
            : SeekParameters.EXACT);
    scrubShown = scrubPosition;
    // The very end has no frame to show.
    player.seekTo(Math.min(scrubPosition, Math.max(0, duration() - 60)));
    handler.removeCallbacks(retryPreview);
    handler.postDelayed(retryPreview, 360);
  }

  private void endScrub(boolean keep) {
    if (!scrubbing) return;
    scrubbing = false;
    seekPending = false;
    handler.removeCallbacks(retryPreview);
    player.setSeekParameters(SeekParameters.EXACT);
    seek.mark(-1);
    fx.endScrub();
    seekTo(keep ? scrubPosition : scrubStart);
    if (resumeAfterScrub && foreground) player.setPlayWhenReady(true);
    layoutControls();
    scheduleHide();
  }

  private void setHold(boolean on) {
    if (holding == on) return;
    holding = on;
    fx.hold(on);
    if (player != null) player.setPlaybackSpeed(on ? 2 : speed);
  }

  private void seekTo(long target) {
    if (!prepared || duration() <= 0) return;
    ended = false;
    position = PlayerLayout.clampPosition(target, duration());
    player.seekTo(position);
    seek.setProgress(position);
    captions.show(position);
    setTime(elapsed, position);
  }

  /** Setting the same text again would still cost a layout pass. */
  private static void setTime(TextView view, int ms) {
    String text = Ui.time(ms);
    if (!text.contentEquals(view.getText())) view.setText(text);
  }

  private void updateControls() {
    if (!prepared || scrubbing) return;
    boolean playing = player != null && player.getPlayWhenReady() && !ended;
    play.setIcon(playing ? "pause" : "play", playing ? "إيقاف مؤقت" : "تشغيل");
    if (!dragging) {
      int current = current();
      if (seek.getMax() != duration()) seek.setMax(duration());
      seek.setProgress(current);
      setTime(elapsed, current);
      setTime(total, duration());
    }
  }

  private void showFeedback(String text) {
    feedback.setText(text);
    feedback.animate().cancel();
    if (feedback.getVisibility() != View.VISIBLE) {
      feedback.setAlpha(0);
      feedback.setTranslationY(-dp(10));
      feedback.setVisibility(View.VISIBLE);
    }
    feedback.animate().alpha(1).translationY(0).setDuration(160).withEndAction(null);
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
                if (fraction < .35f) seekBy(-SKIP_MS, event.getX(), event.getY(), true);
                else if (fraction > .65f) seekBy(SKIP_MS, event.getX(), event.getY(), true);
                else {
                  togglePlayback();
                  if (!controlsVisible) fx.pulse(wantsPlay);
                }
                surfaceTouch.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                return true;
              }

              @Override
              public void onLongPress(MotionEvent event) {
                if (locked || !option("gestures", true) || !isPlaying()) return;
                if (event.getX() < surfaceTouch.getWidth() / 2f) return;
                surfaceTouch.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                setControlsVisible(false);
                setHold(true);
              }
            });
    private float x, y, brightness;
    private int volume, initialPosition;
    private Mode mode = Mode.NONE;

    private enum Mode {
      NONE,
      SEEK,
      DISMISS,
      ZOOM,
      PAN,
      BRIGHTNESS,
      VOLUME
    }

    private float dragX, dragY;
    private final android.view.ScaleGestureDetector pinch =
        new android.view.ScaleGestureDetector(
            PlayerActivity.this,
            new android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
              private float focusX, focusY;

              @Override
              public boolean onScaleBegin(android.view.ScaleGestureDetector g) {
                focusX = g.getFocusX();
                focusY = g.getFocusY();
                return prepared;
              }

              @Override
              public boolean onScale(android.view.ScaleGestureDetector g) {
                float before = zoom, after = Math.max(1, Math.min(5, zoom * g.getScaleFactor()));
                // Keep the point between the fingers where it is, and follow it when they move.
                float fx0 = g.getFocusX() - viewport.getWidth() / 2f;
                float fy0 = g.getFocusY() - viewport.getHeight() / 2f;
                float x = fx0 - (fx0 - panX) * after / before + g.getFocusX() - focusX;
                float y = fy0 - (fy0 - panY) * after / before + g.getFocusY() - focusY;
                focusX = g.getFocusX();
                focusY = g.getFocusY();
                setZoom(after, x, y);
                showFeedback(String.format(java.util.Locale.US, "%.1f×", zoom));
                return true;
              }
            });

    {
      pinch.setQuickScaleEnabled(false);
    }

    /** Set when this touch continues a run of skips, so one tap is enough for the next ten. */
    private int chain;

    @Override
    public boolean onTouch(View view, MotionEvent event) {
      if (locked || !option("gestures", true)) return taps.onTouchEvent(event);
      if (leaving) return true;
      pinch.onTouchEvent(event);
      switch (event.getActionMasked()) {
        case MotionEvent.ACTION_DOWN -> {
          mode = Mode.NONE;
          x = event.getX();
          y = event.getY();
          chain = 0;
          if (x < view.getWidth() * .35f && fx.skipping(-1)) chain = -1;
          else if (x > view.getWidth() * .65f && fx.skipping(1)) chain = 1;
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
          return chain != 0 || taps.onTouchEvent(event);
        }
        case MotionEvent.ACTION_MOVE -> {
          if (holding || mode == Mode.ZOOM) return true;
          if (!prepared || event.getPointerCount() != 1)
            return chain != 0 || mode != Mode.NONE || taps.onTouchEvent(event);
          float dx = event.getX() - x, dy = event.getY() - y;
          if (mode == Mode.NONE && Math.max(Math.abs(dx), Math.abs(dy)) > slop) {
            float side = x / view.getWidth();
            mode =
                zoom > 1
                    ? Mode.PAN
                    : Math.abs(dx) > Math.abs(dy)
                        ? Mode.SEEK
                        : dy > 0 && side > .34f && side < .66f
                            ? Mode.DISMISS
                            : side < .5f ? Mode.BRIGHTNESS : Mode.VOLUME;
            chain = 0;
            MotionEvent cancel = MotionEvent.obtain(event);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            taps.onTouchEvent(cancel);
            cancel.recycle();
            dragX = event.getX();
            dragY = event.getY();
            if (mode == Mode.SEEK) beginScrub();
            if (mode == Mode.DISMISS) {
              setControlsVisible(false);
              viewport.animate().cancel();
              seeThrough(true);
            }
          }
          if (mode == Mode.PAN) {
            setZoom(zoom, panX + event.getX() - dragX, panY + event.getY() - dragY);
            dragX = event.getX();
            dragY = event.getY();
          } else if (mode == Mode.DISMISS) {
            dragAway(dx, dy);
          } else if (mode == Mode.SEEK) {
            int duration = duration();
            scrubTo(
                PlayerLayout.clampPosition(
                    (long) initialPosition
                        + Math.round(dx / view.getWidth() * Math.min(duration, 120000)),
                    duration));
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
            fx.level(true, level / (float) Math.max(1, max));
          } else if (mode == Mode.BRIGHTNESS) {
            float level = Math.max(.02f, Math.min(1, brightness - dy / view.getHeight() * 2));
            WindowManager.LayoutParams attrs = getWindow().getAttributes();
            attrs.screenBrightness = level;
            getWindow().setAttributes(attrs);
            fx.level(false, level);
          } else return chain != 0 || taps.onTouchEvent(event);
          return true;
        }
        case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
          boolean up = event.getActionMasked() == MotionEvent.ACTION_UP;
          if (holding) setHold(false);
          if (mode == Mode.NONE && chain != 0) {
            if (up) seekBy(chain * SKIP_MS, event.getX(), event.getY(), true);
            return true;
          }
          if (mode == Mode.NONE) return taps.onTouchEvent(event);
          if (mode == Mode.SEEK) endScrub(up);
          if (mode == Mode.ZOOM) settleZoom();
          if (mode == Mode.DISMISS) {
            if (up && event.getY() - y > view.getHeight() * .14f) leave();
            else springBack();
          }
          mode = Mode.NONE;
          return true;
        }
        case MotionEvent.ACTION_POINTER_DOWN -> {
          if (holding) return true;
          if (mode == Mode.SEEK) endScrub(false);
          if (mode == Mode.DISMISS) springBack();
          mode = Mode.ZOOM;
          chain = 0;
          MotionEvent cancel = MotionEvent.obtain(event);
          cancel.setAction(MotionEvent.ACTION_CANCEL);
          taps.onTouchEvent(cancel);
          cancel.recycle();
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
    if (!locked && prepared && ask == null && sheet == null)
      switch (keyCode) {
        case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> {
          if (event.getRepeatCount() == 0) togglePlayback();
          return true;
        }
        case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
          seekBy(SKIP_MS);
          return true;
        }
        case KeyEvent.KEYCODE_MEDIA_NEXT -> {
          step(1);
          return true;
        }
        case KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
          step(-1);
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
    started = true;
    if (vault && !Vault.unlocked) finish();
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (video == null) return;
    if (compressedAway()) {
      finish();
      return;
    }
    foreground = true;
    openingOther = false;
    // A finished video has no frame left to draw on a new surface; show its first one instead.
    if (ended && prepared) seekTo(0);
    updatePip();
    enterFullscreen();
    if (prepared && wantsPlay) startPlayback();
    handler.removeCallbacks(tick);
    handler.post(tick);
    scheduleHide();
  }

  @Override
  protected void onStop() {
    started = false;
    if (floating && prepared) {
      savePosition();
      if (player != null) player.setPlayWhenReady(false);
      foreground = false;
      handler.removeCallbacks(tick);
    }
    super.onStop();
  }

  @Override
  protected void onPause() {
    if (isInPictureInPictureMode()) {
      // Still on screen in the floating window.
      savePosition();
      super.onPause();
      return;
    }
    endScrub(true);
    setHold(false);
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
  public void finish() {
    // After leave() the picture is already back in its thumbnail.
    int in = leaving ? 0 : R.anim.stay, out = leaving ? 0 : R.anim.player_close;
    if (Build.VERSION.SDK_INT >= 34)
      overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, in, out);
    super.finish();
    if (Build.VERSION.SDK_INT < 34) overridePendingTransition(in, out);
  }

  @Override
  protected void onDestroy() {
    handler.removeCallbacksAndMessages(null);
    io.shutdown();
    if (receiving) unregisterReceiver(pipButtons);
    if (player != null) {
      player.release();
      player = null;
    }
    super.onDestroy();
  }
}
