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

  PlayerButton(Context context, String icon, String description) {
    super(context);
    setFocusable(true);
    setClickable(true);
    setIcon(icon, description);
  }

  void setIcon(String icon, String description) {
    if (icon.equals(this.icon)) return;
    this.icon = icon;
    setContentDescription(description);
    invalidate();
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
        highlight ? 0xcc304742 : highContrast ? 0xe80b1312 : main ? 0x91203430 : 0x50141e1d);
    canvas.drawCircle(0, 0, main ? 22 : 19, paint);
    if (main || highlight) {
      paint.setStyle(Paint.Style.STROKE);
      paint.setStrokeWidth(highlight ? 1.5f : 1f);
      paint.setColor(highlight ? Ui.MINT : 0xaaa6e3c8);
      canvas.drawCircle(0, 0, main ? 21.5f : 18.5f, paint);
    }
    paint.setColor(main ? Ui.MINT : Color.WHITE);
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
      default -> {}
    }
    canvas.restore();
  }
}
