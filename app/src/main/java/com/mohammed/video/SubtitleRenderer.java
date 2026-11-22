package com.mohammed.video;

import android.graphics.*;
import android.text.*;

/** Shared renderer for preview and encoded output: Android handles Arabic shaping and bidi. */
public final class SubtitleRenderer {
  /** Distance of the caption block from the top or bottom edge, as a fraction of frame height. */
  static final float EDGE = .07f;

  private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
  private final Paint box = new Paint(Paint.ANTI_ALIAS_FLAG);

  private StaticLayout layout(int width, int height, String caption, SubtitleStyle style) {
    float font = Math.min(width, height) * style.size;
    text.setTextSize(font);
    text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    text.setColor(style.color);
    text.setShadowLayer(font * .09f, 0, font * .045f, Color.BLACK);
    int available = Math.max(1, (int) (width * .88f));
    return StaticLayout.Builder.obtain(caption, 0, caption.length(), text, available)
        .setAlignment(Layout.Alignment.ALIGN_CENTER)
        .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
        .setIncludePad(false)
        .setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_HIGH_QUALITY)
        .setLineSpacing(font * .15f, 1)
        .build();
  }

  private void paint(Canvas canvas, StaticLayout layout, float font, SubtitleStyle style) {
    if (style.background) {
      box.setColor(0xb8000000);
      for (int i = 0; i < layout.getLineCount(); i++) {
        canvas.drawRoundRect(
            layout.getLineLeft(i) - font * .3f,
            layout.getLineTop(i) - font * .12f,
            layout.getLineRight(i) + font * .3f,
            layout.getLineBottom(i) + font * .12f,
            font * .14f,
            font * .14f,
            box);
      }
    }
    layout.draw(canvas);
  }

  /** Draws the caption onto a full frame (used by the preview). */
  public void draw(Canvas canvas, int width, int height, String caption, SubtitleStyle style) {
    if (caption.isEmpty()) return;
    StaticLayout layout = layout(width, height, caption, style);
    float font = text.getTextSize();
    float x = (width - layout.getWidth()) / 2f,
        y = style.top ? height * EDGE : height * (1 - EDGE) - layout.getHeight();
    canvas.save();
    canvas.translate(x, Math.max(0, y));
    paint(canvas, layout, font, style);
    canvas.restore();
  }

  /**
   * Draws only the caption block into a full-width strip. The strip is placed at {@link #EDGE}
   * from the top or bottom of the frame, so it matches {@link #draw} while being far smaller to
   * upload and blend on every frame.
   */
  public Bitmap strip(int width, int height, String caption, SubtitleStyle style) {
    if (caption.isEmpty()) return null;
    StaticLayout layout = layout(width, height, caption, style);
    float font = text.getTextSize();
    int pad = (int) Math.ceil(font * .3f);
    int stripHeight = Math.min(height, layout.getHeight() + pad * 2);
    Bitmap bitmap = Bitmap.createBitmap(width, Math.max(2, stripHeight), Bitmap.Config.ARGB_8888);
    Canvas canvas = new Canvas(bitmap);
    // Caption edge sits exactly `pad` pixels inside the strip edge that touches the anchor.
    float y = style.top ? pad : stripHeight - pad - layout.getHeight();
    canvas.translate((width - layout.getWidth()) / 2f, y);
    paint(canvas, layout, font, style);
    return bitmap;
  }

  /** Strip padding in pixels for a frame of this size. */
  static int stripPad(int width, int height, SubtitleStyle style) {
    return (int) Math.ceil(Math.min(width, height) * style.size * .3f);
  }
}
