package com.mohammed.video;

import android.graphics.*;
import android.text.*;

/** Shared renderer for preview and encoded output: Android handles Arabic shaping and bidi. */
public final class SubtitleRenderer {
  private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
  private final Paint box = new Paint(Paint.ANTI_ALIAS_FLAG);

  public void draw(Canvas canvas, int width, int height, String caption, SubtitleStyle style) {
    if (caption.isEmpty()) return;
    float unit = Math.min(width, height), font = unit * style.size;
    text.setTextSize(font);
    text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    text.setColor(style.color);
    text.setShadowLayer(font * .09f, 0, font * .045f, Color.BLACK);
    int available = Math.max(1, (int) (width * .88f));
    StaticLayout layout =
        StaticLayout.Builder.obtain(caption, 0, caption.length(), text, available)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
            .setIncludePad(false)
            .setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_HIGH_QUALITY)
            .setLineSpacing(font * .15f, 1)
            .build();
    float x = (width - available) / 2f,
        y = style.top ? height * .07f : height * .93f - layout.getHeight();
    y = Math.max(0, y);
    canvas.save();
    canvas.translate(x, y);
    if (style.background) {
      box.setColor(0xb8000000);
      for (int i = 0; i < layout.getLineCount(); i++) {
        float left = layout.getLineLeft(i) - font * .3f,
            right = layout.getLineRight(i) + font * .3f;
        canvas.drawRoundRect(
            left,
            layout.getLineTop(i) - font * .12f,
            right,
            layout.getLineBottom(i) + font * .12f,
            font * .14f,
            font * .14f,
            box);
      }
    }
    layout.draw(canvas);
    canvas.restore();
  }
}
