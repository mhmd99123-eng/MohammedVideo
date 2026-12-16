package com.mohammed.video;

import android.app.Activity;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.File;

/** Shows one picture from the private folder, with pinch and double-tap zoom. */
public class ImageActivity extends Activity {
  private final Matrix matrix = new Matrix(), fit = new Matrix();
  private ImageView image;
  private Bitmap bitmap;
  private float fitScale = 1;

  /** Decodes upright, no larger than needed on its long side. */
  static Bitmap decode(File file, int max) throws java.io.IOException {
    return ImageDecoder.decodeBitmap(
        ImageDecoder.createSource(file),
        (decoder, info, source) -> {
          int w = info.getSize().getWidth(), h = info.getSize().getHeight();
          float scale = Math.min(1, max / (float) Math.max(w, h));
          decoder.setTargetSize(
              Math.max(1, Math.round(w * scale)), Math.max(1, Math.round(h * scale)));
        });
  }

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    if (!Vault.unlocked || getIntent().getData() == null) {
      finish();
      return;
    }
    VaultActivity.hideFromRecents(this);
    FrameLayout root = new FrameLayout(this);
    root.setBackgroundColor(Color.BLACK);
    image = new ImageView(this);
    image.setScaleType(ImageView.ScaleType.MATRIX);
    image.setContentDescription(getIntent().getStringExtra("name"));
    root.addView(image, new FrameLayout.LayoutParams(-1, -1));
    FrameLayout bar = new FrameLayout(this);
    int pad = Ui.dp(this, 14);
    bar.setPadding(pad, pad, pad, pad);
    bar.addView(
        Ui.button(this, "رجوع", this::finish),
        new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.RIGHT));
    Ui.insets(bar);
    root.addView(bar, new FrameLayout.LayoutParams(-1, -1));
    setContentView(root);
    image.addOnLayoutChangeListener(
        (v, l, t, r, b, ol, ot, or, ob) -> {
          if (r - l != or - ol || b - t != ob - ot) fit();
        });
    root.setOnTouchListener(new Zoom());
    File file = new File(getIntent().getData().getPath());
    Handler main = new Handler(Looper.getMainLooper());
    new Thread(
            () -> {
              Bitmap b = null;
              try {
                b = decode(file, 4096);
              } catch (Exception | OutOfMemoryError ignored) {
              }
              Bitmap result = b;
              main.post(
                  () -> {
                    if (isDestroyed()) return;
                    if (result == null) {
                      Toast.makeText(this, "تعذّر فتح الصورة", Toast.LENGTH_LONG).show();
                      return;
                    }
                    bitmap = result;
                    image.setImageBitmap(bitmap);
                    fit();
                  });
            })
        .start();
  }

  private void fit() {
    if (bitmap == null || image.getWidth() == 0) return;
    fit.setRectToRect(
        new RectF(0, 0, bitmap.getWidth(), bitmap.getHeight()),
        new RectF(0, 0, image.getWidth(), image.getHeight()),
        Matrix.ScaleToFit.CENTER);
    fitScale = scale(fit);
    matrix.set(fit);
    image.setImageMatrix(matrix);
  }

  private static float scale(Matrix m) {
    float[] v = new float[9];
    m.getValues(v);
    return v[Matrix.MSCALE_X];
  }

  private void zoom(float factor, float x, float y) {
    if (bitmap == null) return;
    float now = scale(matrix), next = Math.max(fitScale, Math.min(fitScale * 8, now * factor));
    matrix.postScale(next / now, next / now, x, y);
    settle();
  }

  /** Keeps the picture on screen: centred when smaller than the screen, edge to edge when larger. */
  private void settle() {
    RectF r = new RectF(0, 0, bitmap.getWidth(), bitmap.getHeight());
    matrix.mapRect(r);
    float w = image.getWidth(), h = image.getHeight();
    float dx =
        r.width() <= w ? w / 2 - r.centerX() : r.left > 0 ? -r.left : r.right < w ? w - r.right : 0;
    float dy =
        r.height() <= h
            ? h / 2 - r.centerY()
            : r.top > 0 ? -r.top : r.bottom < h ? h - r.bottom : 0;
    matrix.postTranslate(dx, dy);
    image.setImageMatrix(matrix);
  }

  private final class Zoom implements View.OnTouchListener {
    final ScaleGestureDetector pinch =
        new ScaleGestureDetector(
            ImageActivity.this,
            new ScaleGestureDetector.SimpleOnScaleGestureListener() {
              @Override
              public boolean onScale(ScaleGestureDetector d) {
                zoom(d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                return true;
              }
            });
    final GestureDetector drag =
        new GestureDetector(
            ImageActivity.this,
            new GestureDetector.SimpleOnGestureListener() {
              @Override
              public boolean onDown(MotionEvent e) {
                return true;
              }

              @Override
              public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
                if (bitmap == null || pinch.isInProgress()) return true;
                matrix.postTranslate(-dx, -dy);
                settle();
                return true;
              }

              @Override
              public boolean onDoubleTap(MotionEvent e) {
                if (scale(matrix) > fitScale * 1.05f) fit();
                else zoom(3, e.getX(), e.getY());
                return true;
              }
            });

    @Override
    public boolean onTouch(View v, MotionEvent e) {
      pinch.onTouchEvent(e);
      drag.onTouchEvent(e);
      return true;
    }
  }

  @Override
  protected void onStart() {
    super.onStart();
    if (!Vault.unlocked) finish();
  }
}
