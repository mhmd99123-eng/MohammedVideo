package com.mohammed.video;

import android.app.*;
import android.content.*;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;

public class PlayerActivity extends Activity {
  VideoView video;
  MediaPlayer player;
  FrameLayout root;
  LinearLayout top, bottom;
  TextView play, time, speed, feedback;
  SeekBar seek;
  Handler handler = new Handler(Looper.getMainLooper());
  Uri uri;
  String key;
  boolean prepared = false,
      dragging = false,
      wantsPlay = true,
      foreground = false,
      ended = false,
      controls = true;
  int restore = 0;
  float rate = 1;
  final Runnable hide =
      () -> {
        if (prepared && video.isPlaying() && !dragging) showControls(false);
      };
  final Runnable tick =
      new Runnable() {
        public void run() {
          if (prepared) {
            int p = video.getCurrentPosition();
            if (!dragging) {
              seek.setProgress(p);
              time.setText(Ui.time(p) + " / " + Ui.time(video.getDuration()));
            }
            play.setText(video.isPlaying() ? "Ⅱ" : "▶");
            if (video.isPlaying()) save();
          }
          handler.postDelayed(this, 1000);
        }
      };

  @Override
  public void onCreate(Bundle saved) {
    super.onCreate(saved);
    getWindow().setStatusBarColor(Color.BLACK);
    getWindow().setNavigationBarColor(Color.BLACK);
    uri = getIntent().getData();
    if (uri == null) {
      finish();
      return;
    }
    key = uri.toString();
    restore =
        saved == null
            ? getSharedPreferences("playback", 0).getInt(key, 0)
            : saved.getInt("position", 0);
    wantsPlay = saved == null || saved.getBoolean("playing", true);
    rate = saved == null ? 1 : saved.getFloat("rate", 1);
    build();
    video.setAudioAttributes(
        new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
            .build());
    video.setOnPreparedListener(
        mp -> {
          player = mp;
          prepared = true;
          int duration = video.getDuration();
          seek.setMax(duration);
          if (restore > 0 && restore < duration - 2000) video.seekTo(restore);
          try {
            mp.setPlaybackParams(new PlaybackParams().setSpeed(rate));
          } catch (Exception ignored) {
          }
          if (foreground && wantsPlay) {
            video.start();
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
          } else video.pause();
          handler.postDelayed(hide, 3500);
        });
    video.setOnCompletionListener(
        mp -> {
          ended = true;
          wantsPlay = false;
          getSharedPreferences("playback", 0).edit().remove(key).apply();
          getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
          play.setText("▶");
          showControls(true);
        });
    video.setOnErrorListener(
        (mp, w, e) -> {
          prepared = false;
          wantsPlay = false;
          getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
          new AlertDialog.Builder(this)
              .setTitle("تعذر تشغيل الفيديو")
              .setMessage("قد يكون الملف غير متاح أو ترميزه غير مدعوم على جهازك.")
              .setPositiveButton("رجوع", (d, x) -> finish())
              .setCancelable(false)
              .show();
          return true;
        });
    video.setVideoURI(uri);
    handler.post(tick);
  }

  void build() {
    root = new FrameLayout(this);
    root.setBackgroundColor(Color.BLACK);
    setContentView(root);
    video = new VideoView(this);
    FrameLayout.LayoutParams vp = new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER);
    root.addView(video, vp);
    View touch = new View(this);
    root.addView(touch, new FrameLayout.LayoutParams(-1, -1));
    GestureDetector gestures =
        new GestureDetector(
            this,
            new GestureDetector.SimpleOnGestureListener() {
              public boolean onDown(android.view.MotionEvent e) {
                return true;
              }

              public boolean onSingleTapConfirmed(android.view.MotionEvent e) {
                showControls(!controls);
                return true;
              }

              public boolean onDoubleTap(android.view.MotionEvent e) {
                jump(e.getX() < root.getWidth() / 2 ? -10000 : 10000);
                return true;
              }
            });
    touch.setOnTouchListener((v, e) -> gestures.onTouchEvent(e));
    top = Ui.column(this);
    top.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
    top.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 14));
    top.setBackgroundColor(0xc0101415);
    LinearLayout tr = Ui.row(this);
    tr.addView(Ui.button(this, "رجوع", () -> finish()));
    TextView name = Ui.text(this, getIntent().getStringExtra("name"), 15, Color.WHITE);
    name.setSingleLine();
    name.setEllipsize(android.text.TextUtils.TruncateAt.END);
    name.setPadding(18, 0, 18, 0);
    tr.addView(name, new LinearLayout.LayoutParams(0, Ui.dp(this, 50), 1));
    top.addView(tr);
    root.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
    bottom = Ui.column(this);
    bottom.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
    bottom.setBackgroundColor(0xe6101415);
    bottom.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 18));
    time = Ui.text(this, "0:00 / 0:00", 12, Ui.MUTED);
    time.setGravity(Gravity.CENTER);
    bottom.addView(time);
    seek = new SeekBar(this);
    seek.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.MINT));
    seek.setThumbTintList(android.content.res.ColorStateList.valueOf(Ui.MINT));
    bottom.addView(seek, new LinearLayout.LayoutParams(-1, Ui.dp(this, 44)));
    seek.setOnSeekBarChangeListener(
        new SeekBar.OnSeekBarChangeListener() {
          public void onProgressChanged(SeekBar s, int p, boolean user) {
            if (user) time.setText(Ui.time(p) + " / " + Ui.time(s.getMax()));
          }

          public void onStartTrackingTouch(SeekBar s) {
            dragging = true;
            handler.removeCallbacks(hide);
          }

          public void onStopTrackingTouch(SeekBar s) {
            if (prepared) {
              video.seekTo(s.getProgress());
              ended = false;
            }
            dragging = false;
            scheduleHide();
          }
        });
    LinearLayout buttons = Ui.row(this);
    buttons.setGravity(Gravity.CENTER);
    add(buttons, Ui.button(this, "−10", () -> jump(-10000)));
    play = Ui.button(this, "▶", () -> toggle());
    play.setTextSize(24);
    add(buttons, play);
    add(buttons, Ui.button(this, "+10", () -> jump(10000)));
    bottom.addView(buttons);
    LinearLayout more = Ui.row(this);
    more.setGravity(Gravity.CENTER);
    speed =
        Ui.button(
            this,
            rate + "×",
            () ->
                new AlertDialog.Builder(this)
                    .setTitle("سرعة التشغيل")
                    .setItems(
                        new String[] {"0.5×", "0.75×", "1×", "1.25×", "1.5×", "2×"},
                        (d, w) -> {
                          if (!prepared) return;
                          float chosen = new float[] {.5f, .75f, 1, 1.25f, 1.5f, 2}[w];
                          boolean wasPlaying = video.isPlaying();
                          try {
                            player.setPlaybackParams(new PlaybackParams().setSpeed(chosen));
                            rate = chosen;
                            speed.setText(rate + "×");
                            if (!wasPlaying) video.pause();
                          } catch (Exception e) {
                            Toast.makeText(
                                    this, "تعذّر تغيير السرعة لهذا الفيديو", Toast.LENGTH_SHORT)
                                .show();
                          }
                          scheduleHide();
                        })
                    .show());
    add(more, speed);
    add(
        more,
        Ui.button(
            this,
            "تدوير ↻",
            () -> {
              boolean landscape =
                  getResources().getConfiguration().orientation
                      == Configuration.ORIENTATION_LANDSCAPE;
              setRequestedOrientation(
                  landscape
                      ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                      : ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
              scheduleHide();
            }));
    bottom.addView(more);
    bottom.addView(
        Ui.button(
            this,
            "حرق SRT",
            () -> {
              video.pause();
              startActivity(
                  new Intent(this, BurnActivity.class)
                      .setData(uri)
                      .putExtra("name", getIntent().getStringExtra("name")));
            }));
    root.addView(bottom, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
    feedback = Ui.text(this, "", 22, Ui.MINT);
    feedback.setGravity(Gravity.CENTER);
    feedback.setVisibility(View.GONE);
    root.addView(feedback, new FrameLayout.LayoutParams(-1, Ui.dp(this, 70), Gravity.CENTER));
  }

  void add(LinearLayout l, View v) {
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, Ui.dp(this, 50), 1);
    p.setMargins(4, 4, 4, 4);
    l.addView(v, p);
  }

  void toggle() {
    if (!prepared) return;
    ended = false;
    if (video.isPlaying()) {
      video.pause();
      wantsPlay = false;
      getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    } else {
      video.start();
      wantsPlay = true;
      getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    play.setText(video.isPlaying() ? "Ⅱ" : "▶");
    scheduleHide();
  }

  void jump(int delta) {
    if (!prepared) return;
    ended = false;
    video.seekTo(Math.max(0, Math.min(video.getDuration(), video.getCurrentPosition() + delta)));
    feedback.setText(delta < 0 ? "−10 ثوانٍ" : "+10 ثوانٍ");
    feedback.setVisibility(View.VISIBLE);
    handler.removeCallbacks(clearFeedback);
    handler.postDelayed(clearFeedback, 650);
    scheduleHide();
  }

  final Runnable clearFeedback = () -> feedback.setVisibility(View.GONE);

  void showControls(boolean show) {
    controls = show;
    top.setVisibility(show ? View.VISIBLE : View.GONE);
    bottom.setVisibility(show ? View.VISIBLE : View.GONE);
    if (show) scheduleHide();
    getWindow()
        .getDecorView()
        .setSystemUiVisibility(
            show
                ? View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                : View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
  }

  void scheduleHide() {
    handler.removeCallbacks(hide);
    handler.postDelayed(hide, 3500);
  }

  void save() {
    if (prepared && !ended) {
      int p = video.getCurrentPosition();
      getSharedPreferences("playback", 0)
          .edit()
          .putString("lastUri", key)
          .putString("lastName", getIntent().getStringExtra("name"))
          .apply();
      getSharedPreferences("playback", 0).edit().putInt(key, p).apply();
    }
  }

  @Override
  protected void onResume() {
    super.onResume();
    foreground = true;
    if (prepared && wantsPlay) {
      video.start();
      getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
  }

  @Override
  protected void onPause() {
    foreground = false;
    if (prepared) {
      wantsPlay = video.isPlaying();
      save();
      video.pause();
    }
    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    super.onPause();
  }

  @Override
  protected void onSaveInstanceState(Bundle b) {
    super.onSaveInstanceState(b);
    b.putInt("position", prepared ? video.getCurrentPosition() : restore);
    b.putBoolean("playing", wantsPlay);
    b.putFloat("rate", rate);
  }

  @Override
  protected void onDestroy() {
    handler.removeCallbacksAndMessages(null);
    video.stopPlayback();
    player = null;
    prepared = false;
    super.onDestroy();
  }
}
