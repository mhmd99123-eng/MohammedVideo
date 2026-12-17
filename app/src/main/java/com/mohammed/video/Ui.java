package com.mohammed.video;

import android.app.*;
import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;

final class Ui {
  static final int BG = 0xff000000,
      CARD = 0xff15171c,
      TEXT = 0xfff3f6fb,
      MUTED = 0xff8b94a3,
      ACCENT = 0xff3d8bff,
      ACCENT_SOFT = 0xff9cc3ff;

  static int dp(Context c, float n) {
    return (int) (n * c.getResources().getDisplayMetrics().density + .5f);
  }

  static GradientDrawable shape(int color, int radius) {
    GradientDrawable g = new GradientDrawable();
    g.setColor(color);
    g.setCornerRadius(radius);
    return g;
  }

  static TextView text(Activity a, String s, int size, int color) {
    TextView v = new TextView(a);
    v.setText(s);
    v.setTextSize(size);
    v.setTextColor(color);
    v.setGravity(Gravity.CENTER_VERTICAL);
    return v;
  }

  static TextView button(Activity a, String label, Runnable action) {
    TextView v;
    if (label.equals("▶")) {
      v =
          new TextView(a) {
            final Paint p = new Paint(3);

            protected void onDraw(Canvas canvas) {
              float cx = getWidth() / 2f, cy = getHeight() / 2f, r = dp(a, 22);
              p.setColor(ACCENT);
              canvas.drawCircle(cx, cy, r, p);
              p.setColor(BG);
              if (getText().toString().equals("Ⅱ")) {
                canvas.drawRoundRect(
                    cx - r * .3f, cy - r * .4f, cx - r * .08f, cy + r * .4f, 2, 2, p);
                canvas.drawRoundRect(
                    cx + r * .08f, cy - r * .4f, cx + r * .3f, cy + r * .4f, 2, 2, p);
              } else {
                Path path = new Path();
                path.moveTo(cx - r * .22f, cy - r * .43f);
                path.lineTo(cx + r * .43f, cy);
                path.lineTo(cx - r * .22f, cy + r * .43f);
                path.close();
                canvas.drawPath(path, p);
              }
            }
          };
      v.setText(label);
      v.setContentDescription("تشغيل أو إيقاف");
    } else {
      String normalized = label.equals("↻") ? "" : label.replace(" ↻", "");
      v = text(a, normalized, 14, ACCENT);
      if (label.equals("↻")
          || label.startsWith("تدوير")
          || label.equals("رجوع")
          || label.startsWith("حرق")) {
        Glyph icon =
            new Glyph(label.equals("رجوع") ? "back" : label.startsWith("حرق") ? "cc" : "rotate");
        icon.setBounds(0, 0, dp(a, 20), dp(a, 20));
        v.setCompoundDrawablesRelative(icon, null, null, null);
        v.setCompoundDrawablePadding(dp(a, 7));
        if (label.equals("↻")) v.setContentDescription("تحديث الفيديوهات");
      }
    }
    v.setGravity(Gravity.CENTER);
    v.setPadding(dp(a, 14), dp(a, 9), dp(a, 14), dp(a, 9));
    v.setMinHeight(dp(a, 48));
    v.setBackground(shape(CARD, dp(a, 18)));
    v.setOnClickListener(w -> action.run());
    v.setOnTouchListener(
        (view, event) -> {
          if (event.getAction() == MotionEvent.ACTION_DOWN)
            view.animate().scaleX(.96f).scaleY(.96f).setDuration(90).start();
          else if (event.getAction() == MotionEvent.ACTION_UP
              || event.getAction() == MotionEvent.ACTION_CANCEL)
            view.animate().scaleX(1).scaleY(1).setDuration(160).start();
          return false;
        });
    return v;
  }

  static class Glyph extends Drawable {
    final String type;
    final Paint paint = new Paint(3);

    Glyph(String t) {
      type = t;
    }

    public void draw(Canvas c) {
      c.save();
      c.translate(getBounds().left, getBounds().top);
      c.scale(getBounds().width() / 24f, getBounds().height() / 24f);
      paint.setColor(ACCENT);
      paint.setStyle(Paint.Style.STROKE);
      paint.setStrokeWidth(1.8f);
      paint.setStrokeCap(Paint.Cap.ROUND);
      paint.setStrokeJoin(Paint.Join.ROUND);
      if (type.equals("back")) {
        c.drawLine(19, 12, 5, 12, paint);
        c.drawLine(5, 12, 11, 6, paint);
        c.drawLine(5, 12, 11, 18, paint);
      } else if (type.equals("cc")) {
        c.drawRoundRect(2, 5, 22, 19, 4, 4, paint);
        c.drawArc(5, 9, 11, 15, 55, 250, false, paint);
        c.drawArc(13, 9, 19, 15, 55, 250, false, paint);
      } else {
        c.drawArc(4, 4, 20, 20, -30, 290, false, paint);
        c.drawLine(20, 4, 20, 10, paint);
        c.drawLine(14, 10, 20, 10, paint);
      }
      c.restore();
    }

    public void setAlpha(int a) {
      paint.setAlpha(a);
    }

    public void setColorFilter(ColorFilter f) {
      paint.setColorFilter(f);
    }

    public int getOpacity() {
      return PixelFormat.TRANSLUCENT;
    }
  }

  /** Shrinks a list tile slightly while it is pressed. */
  static void pressEffect(View tile) {
    android.animation.StateListAnimator states = new android.animation.StateListAnimator();
    states.addState(new int[] {android.R.attr.state_pressed}, scaleTo(tile, .95f, 110));
    states.addState(new int[] {}, scaleTo(tile, 1, 200));
    tile.setStateListAnimator(states);
  }

  private static android.animation.Animator scaleTo(View v, float size, int ms) {
    android.animation.ObjectAnimator a =
        android.animation.ObjectAnimator.ofPropertyValuesHolder(
            v,
            android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, size),
            android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, size));
    a.setDuration(ms);
    return a;
  }

  /** New tiles rise into place, each a moment after the one before it. */
  static void enter(View tile, int position) {
    tile.setAlpha(0);
    tile.setTranslationY(dp(tile.getContext(), 22));
    tile.animate()
        .alpha(1)
        .translationY(0)
        .setStartDelay(position < 8 ? position * 35L : 0)
        .setDuration(260)
        .setInterpolator(new android.view.animation.DecelerateInterpolator(1.8f));
  }

  static void fadeIn(ImageView image, Bitmap b) {
    image.setImageBitmap(b);
    image.setAlpha(0f);
    image.animate().alpha(1).setDuration(180);
  }

  /** Where a view is on the screen, so the player can shrink back into it. */
  static Rect bounds(View v) {
    int[] at = new int[2];
    v.getLocationOnScreen(at);
    return new Rect(at[0], at[1], at[0] + v.getWidth(), at[1] + v.getHeight());
  }

  /** A soft pulse on an empty thumbnail until its picture arrives. */
  static void waiting(View v, boolean on) {
    Object old = v.getTag(R.id.waiting);
    if (old != null) ((android.animation.Animator) old).cancel();
    v.setTag(R.id.waiting, null);
    v.getBackground().setAlpha(255);
    if (!on) return;
    android.animation.ObjectAnimator a =
        android.animation.ObjectAnimator.ofInt(v.getBackground(), "alpha", 255, 130);
    a.setDuration(700);
    a.setRepeatMode(android.animation.ValueAnimator.REVERSE);
    a.setRepeatCount(6);
    v.setTag(R.id.waiting, a);
    a.start();
  }

  static void pop(View v) {
    v.setScaleX(.5f);
    v.setScaleY(.5f);
    v.setAlpha(0);
    v.animate()
        .scaleX(1)
        .scaleY(1)
        .alpha(1)
        .setDuration(260)
        .setInterpolator(new android.view.animation.OvershootInterpolator(2));
  }

  /** Opens a screen by growing it out of the tile that was tapped. */
  static android.os.Bundle growFrom(View tile) {
    return ActivityOptions.makeScaleUpAnimation(tile, 0, 0, tile.getWidth(), tile.getHeight())
        .toBundle();
  }

  /** The thin line on a thumbnail showing how much of the video was watched. */
  static final class Watched extends View {
    private final Paint paint = new Paint();
    private float part;

    Watched(Context c) {
      super(c);
    }

    void set(long position, long duration) {
      part = duration <= 0 || position < 1000 ? 0 : Math.min(1, position / (float) duration);
      setVisibility(part > 0 ? VISIBLE : GONE);
      invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
      paint.setColor(0x66ffffff);
      c.drawRect(0, 0, getWidth(), getHeight(), paint);
      paint.setColor(ACCENT);
      c.drawRect(0, 0, getWidth() * part, getHeight(), paint);
    }
  }

  /** Adds the status bar, navigation bar and camera cutout to the view's own padding. */
  static void insets(View v) {
    int l = v.getPaddingLeft(), t = v.getPaddingTop(), r = v.getPaddingRight();
    int b = v.getPaddingBottom();
    v.setOnApplyWindowInsetsListener(
        (view, w) -> {
          if (android.os.Build.VERSION.SDK_INT >= 30) {
            Insets i =
                w.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(l + i.left, t + i.top, r + i.right, b + i.bottom);
          } else
            view.setPadding(
                l + w.getSystemWindowInsetLeft(),
                t + w.getSystemWindowInsetTop(),
                r + w.getSystemWindowInsetRight(),
                b + w.getSystemWindowInsetBottom());
          return w;
        });
  }

  static LinearLayout column(Activity a) {
    LinearLayout v = new LinearLayout(a);
    v.setOrientation(LinearLayout.VERTICAL);
    return v;
  }

  static LinearLayout row(Activity a) {
    LinearLayout v = new LinearLayout(a);
    v.setGravity(Gravity.CENTER_VERTICAL);
    return v;
  }

  static void bold(TextView t) {
    t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
  }

  static String time(long ms) {
    long s = Math.max(0, ms / 1000);
    return s >= 3600
        ? String.format(java.util.Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
        : String.format(java.util.Locale.US, "%d:%02d", s / 60, s % 60);
  }
}
