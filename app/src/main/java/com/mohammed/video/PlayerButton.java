package com.mohammed.video;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.view.View;
import android.widget.Button;

final class PlayerButton extends View {
  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Path path = new Path();
  private String icon;
  private boolean highContrast;
  private float turn, pop = 1;

  PlayerButton(Context context, String icon, String description) {
    super(context);
    setFocusable(true);
    setClickable(true);
    setIcon(icon, description);
  }

  void setIcon(String icon, String description) {
    if (icon.equals(this.icon)) return;
    if (this.icon != null && isShown()) {
      android.animation.ValueAnimator a = android.animation.ValueAnimator.ofFloat(.55f, 1);
      a.setDuration(260);
      a.setInterpolator(new android.view.animation.OvershootInterpolator(2.2f));
      a.addUpdateListener(
          v -> {
            pop = (float) v.getAnimatedValue();
            invalidate();
          });
      a.start();
    }
    this.icon = icon;
    setContentDescription(description);
    invalidate();
  }

  /** Turns the skip arrow once, in the direction it skips. */
  void spin() {
    android.animation.ValueAnimator a = android.animation.ValueAnimator.ofFloat(0, 360);
    a.setDuration(420);
    a.setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f));
    a.addUpdateListener(
        v -> {
          turn = (float) v.getAnimatedValue() % 360;
          invalidate();
        });
    a.start();
  }

  @Override
  public void setEnabled(boolean enabled) {
    super.setEnabled(enabled);
    setAlpha(enabled ? 1 : .3f);
  }

  void setHighContrast(boolean enabled) {
    highContrast = enabled;
    invalidate();
  }

  @Override
  public CharSequence getAccessibilityClassName() {
    return Button.class.getName();
  }

  @Override
  protected void drawableStateChanged() {
    super.drawableStateChanged();
    float size = isPressed() ? .88f : 1;
    animate().scaleX(size).scaleY(size).setDuration(isPressed() ? 80 : 180).start();
    invalidate();
  }

  @Override
  protected void onDraw(Canvas canvas) {
    super.onDraw(canvas);
    boolean main = icon.equals("play") || icon.equals("pause");
    boolean highlight = isPressed() || isFocused();
    float unit = Math.min(getWidth(), getHeight()) / 48f;
    canvas.save();
    canvas.translate(getWidth() / 2f, getHeight() / 2f);
    canvas.scale(unit, unit);
    paint.setStyle(Paint.Style.FILL);
    paint.setColor(
        highlight ? 0xcc1d3a66 : highContrast ? 0xe8000000 : main ? 0x99101c30 : 0x55000000);
    canvas.drawCircle(0, 0, main ? 22 : 19, paint);
    if (main || highlight) {
      paint.setStyle(Paint.Style.STROKE);
      paint.setStrokeWidth(highlight ? 1.5f : 1f);
      paint.setColor(highlight ? Ui.ACCENT : 0xaa3d8bff);
      canvas.drawCircle(0, 0, main ? 21.5f : 18.5f, paint);
    }
    canvas.scale(pop, pop);
    paint.setColor(Color.WHITE);
    paint.setStrokeCap(Paint.Cap.ROUND);
    paint.setStrokeJoin(Paint.Join.ROUND);
    paint.setStrokeWidth(1.8f);
    paint.setStyle(Paint.Style.STROKE);
    switch (icon) {
      case "play" -> {
        paint.setStyle(Paint.Style.FILL);
        path.reset();
        path.moveTo(-4, -8);
        path.lineTo(8, 0);
        path.lineTo(-4, 8);
        path.close();
        canvas.drawPath(path, paint);
      }
      case "pause" -> {
        paint.setStrokeWidth(3);
        canvas.drawLine(-3.5f, -6, -3.5f, 6, paint);
        canvas.drawLine(3.5f, -6, 3.5f, 6, paint);
      }
      case "back" -> {
        canvas.drawLine(7, 0, -7, 0, paint);
        canvas.drawLine(-7, 0, -1, -6, paint);
        canvas.drawLine(-7, 0, -1, 6, paint);
      }
      case "more" -> {
        paint.setStyle(Paint.Style.FILL);
        for (int y = -6; y <= 6; y += 6) canvas.drawCircle(0, y, 1.35f, paint);
      }
      case "rewind", "forward" -> {
        boolean rewind = icon.equals("rewind");
        canvas.save();
        if (rewind) canvas.scale(-1, 1);
        canvas.rotate(turn);
        canvas.drawArc(-10, -10, 10, 10, -72, 306, false, paint);
        canvas.drawLine(5.9f, -8, 3, -11, paint);
        canvas.drawLine(5.9f, -8, 1.3f, -7, paint);
        canvas.restore();
        paint.setStyle(Paint.Style.FILL);
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(8);
        canvas.drawText("10", 0, 3, paint);
      }
      case "rotate" -> {
        canvas.rotate(-27);
        canvas.drawRoundRect(-5, -9, 5, 9, 2, 2, paint);
        canvas.rotate(27);
        canvas.drawArc(-11, -11, 11, 11, 190, 75, false, paint);
        canvas.drawLine(-1, -11, -3, -14, paint);
      }
      case "unlock" -> {
        canvas.drawRoundRect(-8, -1, 8, 10, 2, 2, paint);
        canvas.drawArc(-4, -10, 5, -1, 180, 180, false, paint);
        canvas.drawLine(-4, -5, -4, -1, paint);
        canvas.drawLine(0, 3, 0, 6, paint);
      }
      case "next", "prev" -> {
        if (icon.equals("prev")) canvas.scale(-1, 1);
        paint.setStyle(Paint.Style.FILL);
        path.reset();
        path.moveTo(-6, -7);
        path.lineTo(4, 0);
        path.lineTo(-6, 7);
        path.close();
        canvas.drawPath(path, paint);
        canvas.drawRoundRect(5, -7, 7.2f, 7, 1, 1, paint);
      }
      case "camera" -> {
        canvas.drawRoundRect(-10, -6, 10, 8, 3, 3, paint);
        canvas.drawCircle(0, 1, 3.8f, paint);
        canvas.drawLine(-4, -6, -2.5f, -9, paint);
        canvas.drawLine(-2.5f, -9, 2.5f, -9, paint);
        canvas.drawLine(2.5f, -9, 4, -6, paint);
      }
      case "cc", "burn" -> {
        canvas.drawRoundRect(-10, -7, 10, 7, 3, 3, paint);
        if (icon.equals("cc")) {
          canvas.drawLine(-6, 0, -1, 0, paint);
          canvas.drawLine(2, 0, 6, 0, paint);
        }
        canvas.drawLine(-6, 3.5f, 3, 3.5f, paint);
        if (icon.equals("burn")) canvas.drawLine(-3, -2, 0, 1, paint);
        if (icon.equals("burn")) canvas.drawLine(0, 1, 4, -4, paint);
      }
      case "speed" -> {
        canvas.drawArc(-9, -8, 9, 10, 160, 220, false, paint);
        canvas.drawLine(0, 1, 4.5f, -4, paint);
      }
      case "fit" -> {
        for (int i = 0; i < 4; i++) {
          canvas.save();
          canvas.rotate(90 * i);
          canvas.drawLine(-8, -8, -8, -3.5f, paint);
          canvas.drawLine(-8, -8, -3.5f, -8, paint);
          canvas.restore();
        }
      }
      case "loop" -> {
        canvas.drawArc(-9, -6, 9, 6, 190, 150, false, paint);
        canvas.drawArc(-9, -6, 9, 6, 10, 150, false, paint);
        canvas.drawLine(8.5f, -2, 9, -6.5f, paint);
        canvas.drawLine(8.5f, -2, 4.5f, -2.5f, paint);
        canvas.drawLine(-8.5f, 2, -9, 6.5f, paint);
        canvas.drawLine(-8.5f, 2, -4.5f, 2.5f, paint);
      }
      case "pip" -> {
        canvas.drawRoundRect(-10, -8, 10, 8, 2.5f, 2.5f, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawRoundRect(0, 0, 7.5f, 5.5f, 1.2f, 1.2f, paint);
      }
      case "lock" -> {
        canvas.drawRoundRect(-7, -2, 7, 9, 2, 2, paint);
        canvas.drawArc(-4.5f, -10, 4.5f, -1, 180, 180, false, paint);
        canvas.drawLine(-4.5f, -5, -4.5f, -2, paint);
        canvas.drawLine(4.5f, -5, 4.5f, -2, paint);
      }
      case "gear" -> {
        canvas.drawCircle(0, 0, 3.2f, paint);
        for (int i = 0; i < 8; i++) {
          canvas.save();
          canvas.rotate(45 * i);
          canvas.drawLine(0, -6.5f, 0, -9, paint);
          canvas.restore();
        }
        canvas.drawCircle(0, 0, 6.5f, paint);
      }
      case "file" -> {
        canvas.drawLine(-6, -9, 2, -9, paint);
        canvas.drawLine(2, -9, 7, -4, paint);
        canvas.drawLine(7, -4, 7, 9, paint);
        canvas.drawLine(7, 9, -6, 9, paint);
        canvas.drawLine(-6, 9, -6, -9, paint);
        canvas.drawLine(-2, 1, 3, 1, paint);
        canvas.drawLine(-2, 5, 3, 5, paint);
      }
      case "compress" -> {
        // Two arrows pressing a line from above and below.
        canvas.drawLine(5, 12, 19, 12, paint);
        canvas.drawLine(12, 2.5f, 12, 8.5f, paint);
        canvas.drawLine(9, 6, 12, 9, paint);
        canvas.drawLine(15, 6, 12, 9, paint);
        canvas.drawLine(12, 21.5f, 12, 15.5f, paint);
        canvas.drawLine(9, 18, 12, 15, paint);
        canvas.drawLine(15, 18, 12, 15, paint);
      }
      case "close" -> {
        canvas.drawLine(-5, -5, 5, 5, paint);
        canvas.drawLine(5, -5, -5, 5, paint);
      }
      case "sort" -> {
        canvas.drawLine(-8, -6, 8, -6, paint);
        canvas.drawLine(-8, 0, 3, 0, paint);
        canvas.drawLine(-8, 6, -2, 6, paint);
      }
      default -> {}
    }
    canvas.restore();
  }
}
