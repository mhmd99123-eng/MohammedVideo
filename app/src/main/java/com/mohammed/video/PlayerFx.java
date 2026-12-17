package com.mohammed.video;

import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import android.view.View;

/**
 * Everything the player draws on top of the picture in answer to a gesture: the skip ripple, the
 * swipe preview, the sound and brightness level, the play/pause pulse and the hold-to-speed badge.
 *
 * <p>One view with one clock, so nothing here causes a layout pass while the video is playing.
 */
final class PlayerFx extends View {
  static final int SKIP_WINDOW_MS = 800;

  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Path path = new Path();
  private final RectF rect = new RectF();
  private final float d;
  private long last;

  // Skip (double tap)
  private int sideDir, sideSeconds;
  private long sideStart, sideTap;
  private float sideAlpha, tapX, tapY, sideBump;
  private boolean sideEdge, sideSmall;

  // Swipe preview
  private boolean scrub;
  private int scrubTarget, scrubStart, scrubDuration;
  private float scrubAlpha, scrubLean;
  private final RectF picture = new RectF();

  // Sound / brightness
  private boolean levelShown, levelSound;
  private float levelAlpha, level, levelTarget;
  private long levelUntil;

  // Play / pause pulse
  private long pulseStart = -1;
  private boolean pulsePlay;

  // Saved frame: a flash, then the picture shrinks into the corner
  private long shotStart = -1;
  private Bitmap shot;

  // Hold to speed up
  private boolean hold;
  private float holdAlpha;

  PlayerFx(Context c) {
    super(c);
    d = c.getResources().getDisplayMetrics().density;
    setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
  }

  /** Shows a skip. Repeated skips to the same side add up: 10, 20, 30… */
  void skip(int dir, int seconds, float x, float y) {
    long now = SystemClock.uptimeMillis();
    boolean chained = skipping(dir);
    sideSeconds = chained ? sideSeconds + seconds : seconds;
    // Nothing left to skip: say so instead of showing a number that is not true.
    sideEdge = seconds == 0;
    if (!chained) sideStart = now;
    sideSmall = false;
    sideDir = dir;
    sideTap = now;
    sideBump = 1;
    tapX = x;
    tapY = y;
    wake();
  }

  /** The same count, shown above the button that was pressed instead of over the whole side. */
  void skipAt(int dir, int seconds, float x, float y) {
    skip(dir, seconds, x, y);
    sideSmall = true;
    wake();
  }

  void flash() {
    shot = null;
    shotStart = SystemClock.uptimeMillis();
    wake();
  }

  void shot(Bitmap frame) {
    shot = frame;
    shotStart = SystemClock.uptimeMillis() - 120;
    wake();
  }

  boolean skipping(int dir) {
    return sideDir == dir
        && sideTap > 0
        && SystemClock.uptimeMillis() - sideTap < SKIP_WINDOW_MS;
  }

  void scrub(int target, int start, int duration) {
    if (!scrub) scrubLean = 0;
    scrub = true;
    scrubTarget = target;
    scrubStart = start;
    scrubDuration = duration;
    sideTap = 0;
    wake();
  }

  void endScrub() {
    scrub = false;
    wake();
  }

  /** Where the picture is, so the swipe time can sit beside it rather than over it. */
  void picture(int width, int height) {
    float l = (getWidth() - width) / 2f, t = (getHeight() - height) / 2f;
    picture.set(l, t, l + width, t + height);
  }

  void level(boolean sound, float value) {
    if (levelAlpha < .05f || levelSound != sound) level = value;
    levelSound = sound;
    levelTarget = value;
    levelShown = true;
    levelUntil = SystemClock.uptimeMillis() + 900;
    wake();
  }

  void pulse(boolean play) {
    pulsePlay = play;
    pulseStart = SystemClock.uptimeMillis();
    wake();
  }

  void hold(boolean on) {
    hold = on;
    wake();
  }

  private void wake() {
    if (last == 0) last = SystemClock.uptimeMillis();
    postInvalidateOnAnimation();
  }

  private static float ease(float value, float target, float dt, float tau) {
    float next = value + (target - value) * (1 - (float) Math.exp(-dt / tau));
    return Math.abs(target - next) < .004f ? target : next;
  }

  private static int alpha(int color, float a) {
    return (color & 0xffffff) | Math.round((color >>> 24) * Math.max(0, Math.min(1, a))) << 24;
  }

  @Override
  protected void onDraw(Canvas c) {
    long now = SystemClock.uptimeMillis();
    float dt = Math.min(48, Math.max(1, now - last));
    last = now;

    boolean side = sideTap > 0 && now - sideTap < SKIP_WINDOW_MS;
    if (levelShown && now > levelUntil) levelShown = false;
    sideAlpha = ease(sideAlpha, side ? 1 : 0, dt, side ? 45 : 90);
    sideBump = ease(sideBump, 0, dt, 110);
    scrubAlpha = ease(scrubAlpha, scrub ? 1 : 0, dt, scrub ? 50 : 90);
    int moved = scrubTarget - scrubStart;
    scrubLean = ease(scrubLean, Math.signum(moved), dt, 90);
    levelAlpha = ease(levelAlpha, levelShown ? 1 : 0, dt, levelShown ? 50 : 110);
    level = ease(level, levelTarget, dt, 55);
    holdAlpha = ease(holdAlpha, hold ? 1 : 0, dt, 70);
    boolean pulsing = pulseStart >= 0 && now - pulseStart < 480;

    boolean shooting = shotStart >= 0 && now - shotStart < 1700;
    if (shooting) drawShot(c, now - shotStart);
    else shot = null;
    if (sideAlpha > 0 && sideSmall) drawSmall(c);
    else if (sideAlpha > 0) drawSide(c, now);
    if (scrubAlpha > 0) drawScrub(c, now);
    if (levelAlpha > 0) drawLevel(c);
    if (pulsing) drawPulse(c, (now - pulseStart) / 480f);
    if (holdAlpha > 0) drawHold(c, now);

    if (side
        || sideAlpha > 0
        || scrub
        || scrubAlpha > 0
        || levelShown
        || levelAlpha > 0
        || pulsing
        || shooting
        || hold
        || holdAlpha > 0) postInvalidateOnAnimation();
    else last = 0;
  }

  private void drawSide(Canvas c, long now) {
    float w = getWidth(), h = getHeight(), cover = Math.min(w * .42f, 300 * d);
    boolean right = sideDir > 0;
    if (right) rect.set(w - cover, -h * .18f, w + cover * 1.7f, h * 1.18f);
    else rect.set(-cover * 1.7f, -h * .18f, cover, h * 1.18f);
    path.reset();
    path.addOval(rect, Path.Direction.CW);
    c.save();
    c.clipPath(path);
    c.drawColor(alpha(0x4d000000, sideAlpha));
    c.drawColor(alpha(0x2e3d8bff, sideAlpha));
    float p = Math.min(1, (now - sideTap) / 520f), grow = 1 - (1 - p) * (1 - p);
    paint.setStyle(Paint.Style.FILL);
    paint.setColor(alpha(0x55ffffff, (1 - p) * sideAlpha));
    c.drawCircle(tapX, tapY, (30 * d + cover * 1.25f * grow), paint);
    c.restore();

    float x = right ? w - cover * .43f : cover * .43f, y = h / 2;
    float scale = 1 + .16f * sideBump;
    c.save();
    c.scale(scale, scale, x, y);
    chevrons(c, x, y - 14 * d, 8.5f * d, sideDir, now - sideStart, sideAlpha);
    paint.setTextAlign(Paint.Align.CENTER);
    paint.setColor(alpha(0xffffffff, sideAlpha));
    if (sideEdge && sideSeconds == 0) {
      paint.setTextSize(16 * d);
      c.drawText(right ? "النهاية" : "البداية", x, y + 20 * d, paint);
    } else {
      paint.setTextSize(22 * d);
      c.drawText((right ? "+" : "−") + sideSeconds, x, y + 22 * d, paint);
      paint.setTextSize(12 * d);
      c.drawText("ثانية", x, y + 39 * d, paint);
    }
    c.restore();
  }

  private void drawSmall(Canvas c) {
    float y = tapY - 46 * d - 8 * d * sideAlpha, s = 1 + .2f * sideBump;
    String text =
        sideSeconds == 0
            ? (sideDir > 0 ? "النهاية" : "البداية")
            : (sideDir > 0 ? "+" : "−") + sideSeconds;
    c.save();
    c.scale(s, s, tapX, y);
    paint.setTextSize(18 * d);
    paint.setTextAlign(Paint.Align.CENTER);
    float half = paint.measureText(text) / 2 + 14 * d;
    rect.set(tapX - half, y - 17 * d, tapX + half, y + 17 * d);
    paint.setStyle(Paint.Style.FILL);
    paint.setColor(alpha(0xe63d8bff, sideAlpha));
    c.drawRoundRect(rect, 17 * d, 17 * d, paint);
    paint.setColor(alpha(0xffffffff, sideAlpha));
    c.drawText(text, tapX, y + 6.5f * d, paint);
    c.restore();
  }

  private void drawShot(Canvas c, long t) {
    paint.setStyle(Paint.Style.FILL);
    float flash = Math.max(0, 1 - t / 260f);
    if (flash > 0) {
      paint.setColor(alpha(0xccffffff, flash));
      c.drawRect(picture, paint);
    }
    if (shot == null) return;
    float p = Math.min(1, t / 420f), e = 1 - (1 - p) * (1 - p) * (1 - p);
    float out = t < 1350 ? 0 : (t - 1350) / 350f;
    float w = Math.min(120 * d, getWidth() * .3f), h = w * shot.getHeight() / shot.getWidth();
    if (h > 130 * d) {
      w *= 130 * d / h;
      h = 130 * d;
    }
    float l = 18 * d, b = getHeight() - 96 * d;
    rect.set(
        picture.left + (l - picture.left) * e - out * (w + 40 * d),
        picture.top + (b - h - picture.top) * e,
        picture.right + (l + w - picture.right) * e - out * (w + 40 * d),
        picture.bottom + (b - picture.bottom) * e);
    paint.setColor(0xffffffff);
    float edge = 2.5f * d * e;
    c.drawRoundRect(
        rect.left - edge, rect.top - edge, rect.right + edge, rect.bottom + edge, 4 * d, 4 * d, paint);
    paint.setFilterBitmap(true);
    c.drawBitmap(shot, null, rect, paint);
  }

  /** Three arrows lighting up one after another in the direction of travel. */
  private void chevrons(Canvas c, float x, float y, float r, int dir, long time, float a) {
    paint.setStyle(Paint.Style.FILL);
    for (int i = -1; i <= 1; i++) {
      float phase = (time / 620f - (i + 1) * .2f) % 1f;
      if (phase < 0) phase += 1;
      float lit = .3f + .7f * Math.max(0, 1 - Math.abs(phase - .22f) / .3f);
      float cx = x + dir * i * r * 1.75f;
      path.reset();
      path.moveTo(cx - dir * r * .7f, y - r);
      path.lineTo(cx + dir * r * .8f, y);
      path.lineTo(cx - dir * r * .7f, y + r);
      path.close();
      paint.setColor(alpha(0xffffffff, lit * a));
      c.drawPath(path, paint);
    }
  }

  private void drawScrub(Canvas c, long now) {
    float w = getWidth(), h = getHeight();
    int moved = scrubTarget - scrubStart;
    String time = Ui.time(scrubTarget);
    String delta = (moved < 0 ? "−" : "+") + Ui.time(Math.abs(moved)) + "  /  " + Ui.time(scrubDuration);
    paint.setTextAlign(Paint.Align.CENTER);
    paint.setTextSize(38 * d);
    float timeWidth = paint.measureText(time);
    paint.setTextSize(14 * d);
    float deltaWidth = paint.measureText(delta);
    float half = Math.max(timeWidth / 2 + 62 * d, deltaWidth / 2 + 22 * d), tall = 92 * d;
    // Above the picture when there is black space there, otherwise high enough to keep it visible.
    float y = picture.top > tall + 90 * d ? picture.top - tall / 2 - 18 * d : h * .25f;
    float s = .9f + .1f * scrubAlpha;
    c.save();
    c.scale(s, s, w / 2, y);
    rect.set(w / 2 - half, y - tall / 2, w / 2 + half, y + tall / 2);
    paint.setStyle(Paint.Style.FILL);
    paint.setColor(alpha(0xb3101318, scrubAlpha));
    c.drawRoundRect(rect, 26 * d, 26 * d, paint);
    paint.setColor(alpha(0xffffffff, scrubAlpha));
    paint.setTextSize(38 * d);
    c.drawText(time, w / 2, y + 6 * d, paint);
    paint.setTextSize(14 * d);
    paint.setColor(alpha(Ui.ACCENT_SOFT, scrubAlpha));
    c.drawText(delta, w / 2, y + 31 * d, paint);
    float back = Math.max(0, -scrubLean), ahead = Math.max(0, scrubLean);
    float arrow = timeWidth / 2 + 30 * d;
    if (back > 0) chevrons(c, w / 2 - arrow, y - 7 * d, 6 * d, -1, now, back * scrubAlpha);
    if (ahead > 0) chevrons(c, w / 2 + arrow, y - 7 * d, 6 * d, 1, now, ahead * scrubAlpha);
    c.restore();
  }

  private void drawLevel(Canvas c) {
    float w = getWidth(), h = getHeight();
    float tall = Math.min(190 * d, h * .55f), wide = 46 * d;
    // On the side away from the finger: brightness is swiped on the left, sound on the right.
    float slide = (1 - levelAlpha) * 18 * d;
    float x = levelSound ? 46 * d - slide : w - 46 * d + slide, y = h / 2;
    rect.set(x - wide / 2, y - tall / 2, x + wide / 2, y + tall / 2);
    path.reset();
    path.addRoundRect(rect, wide / 2, wide / 2, Path.Direction.CW);
    paint.setStyle(Paint.Style.FILL);
    paint.setColor(alpha(0xb3101318, levelAlpha));
    c.drawPath(path, paint);
    c.save();
    c.clipPath(path);
    paint.setColor(alpha(Ui.ACCENT, levelAlpha));
    c.drawRect(rect.left, rect.bottom - tall * level, rect.right, rect.bottom, paint);
    c.restore();
    if (levelSound) speaker(c, x, rect.bottom - 25 * d, levelAlpha);
    else sun(c, x, rect.bottom - 25 * d, levelAlpha);
    paint.setStyle(Paint.Style.FILL);
    paint.setTextAlign(Paint.Align.CENTER);
    paint.setTextSize(14 * d);
    paint.setColor(alpha(0xffffffff, levelAlpha));
    c.drawText(Math.round(levelTarget * 100) + "%", x, rect.top - 10 * d, paint);
  }

  private void sun(Canvas c, float x, float y, float a) {
    paint.setColor(alpha(0xffffffff, a));
    paint.setStyle(Paint.Style.FILL);
    c.drawCircle(x, y, 4.2f * d, paint);
    paint.setStyle(Paint.Style.STROKE);
    paint.setStrokeCap(Paint.Cap.ROUND);
    paint.setStrokeWidth(1.8f * d);
    float out = (7 + 3 * level) * d;
    for (int i = 0; i < 8; i++) {
      double t = Math.PI / 4 * i;
      float cos = (float) Math.cos(t), sin = (float) Math.sin(t);
      c.drawLine(x + cos * 6.8f * d, y + sin * 6.8f * d, x + cos * out, y + sin * out, paint);
    }
  }

  private void speaker(Canvas c, float x, float y, float a) {
    paint.setColor(alpha(0xffffffff, a));
    paint.setStyle(Paint.Style.FILL);
    path.reset();
    path.moveTo(x - 8 * d, y - 3 * d);
    path.lineTo(x - 4.5f * d, y - 3 * d);
    path.lineTo(x, y - 7 * d);
    path.lineTo(x, y + 7 * d);
    path.lineTo(x - 4.5f * d, y + 3 * d);
    path.lineTo(x - 8 * d, y + 3 * d);
    path.close();
    c.drawPath(path, paint);
    paint.setStyle(Paint.Style.STROKE);
    paint.setStrokeCap(Paint.Cap.ROUND);
    paint.setStrokeWidth(1.8f * d);
    if (levelTarget <= 0) {
      c.drawLine(x + 4 * d, y - 3 * d, x + 9 * d, y + 3 * d, paint);
      c.drawLine(x + 9 * d, y - 3 * d, x + 4 * d, y + 3 * d, paint);
      return;
    }
    for (int i = 0; i < 2; i++) {
      float r = (4.5f + 4 * i) * d, on = Math.max(0, Math.min(1, level * 2.2f - i * .9f));
      paint.setColor(alpha(0xffffffff, a * on));
      c.drawArc(x + d - r, y - r, x + d + r, y + r, -45, 90, false, paint);
    }
  }

  private void drawPulse(Canvas c, float p) {
    float x = getWidth() / 2f, y = getHeight() / 2f;
    float grow = 1 - (1 - p) * (1 - p) * (1 - p), a = p < .35f ? 1 : 1 - (p - .35f) / .65f;
    float r = (26 + 22 * grow) * d;
    paint.setStyle(Paint.Style.FILL);
    paint.setColor(alpha(0x99101c30, a));
    c.drawCircle(x, y, r, paint);
    paint.setColor(alpha(0xffffffff, a));
    float u = r / 2.6f;
    if (pulsePlay) {
      path.reset();
      path.moveTo(x - u * .62f, y - u);
      path.lineTo(x + u, y);
      path.lineTo(x - u * .62f, y + u);
      path.close();
      c.drawPath(path, paint);
    } else {
      c.drawRoundRect(x - u * .8f, y - u, x - u * .22f, y + u, u * .15f, u * .15f, paint);
      c.drawRoundRect(x + u * .22f, y - u, x + u * .8f, y + u, u * .15f, u * .15f, paint);
    }
  }

  private void drawHold(Canvas c, long now) {
    float x = getWidth() / 2f, y = Math.max(74 * d, getHeight() * .1f) - (1 - holdAlpha) * 14 * d;
    rect.set(x - 50 * d, y - 20 * d, x + 50 * d, y + 20 * d);
    paint.setStyle(Paint.Style.FILL);
    paint.setColor(alpha(0xb3101318, holdAlpha));
    c.drawRoundRect(rect, 20 * d, 20 * d, paint);
    paint.setTextAlign(Paint.Align.CENTER);
    paint.setTextSize(17 * d);
    paint.setColor(alpha(0xffffffff, holdAlpha));
    c.drawText("2×", x - 22 * d, y + 6 * d, paint);
    chevrons(c, x + 17 * d, y, 5.5f * d, 1, now, holdAlpha);
  }
}
