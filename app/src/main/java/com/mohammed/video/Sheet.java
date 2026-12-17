package com.mohammed.video;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Color;
import android.view.*;
import android.view.animation.*;
import android.widget.*;

/** A menu that slides up from the bottom, with its rows arriving one after another. */
final class Sheet extends FrameLayout {
  private final Activity a;
  private final LinearLayout panel, rows;
  private final Runnable closed;
  private boolean open;
  private float dragFrom;

  Sheet(Activity a, String title, Runnable closed) {
    super(a);
    this.a = a;
    this.closed = closed;
    setLayoutDirection(LAYOUT_DIRECTION_RTL);
    setBackgroundColor(0x99000000);
    setContentDescription("إغلاق القائمة");
    setOnClickListener(v -> dismiss());
    panel = Ui.column(a);
    panel.setClickable(true);
    panel.setBackground(Ui.shape(0xfa15171c, dp(26)));
    if (android.os.Build.VERSION.SDK_INT >= 28) panel.setAccessibilityPaneTitle(title);
    LinearLayout head = Ui.column(a);
    head.setGravity(Gravity.CENTER_HORIZONTAL);
    View handle = new View(a);
    handle.setBackground(Ui.shape(0x55ffffff, dp(3)));
    LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(dp(40), dp(4));
    hp.setMargins(0, dp(10), 0, dp(8));
    head.addView(handle, hp);
    TextView name = Ui.text(a, title, 18, Ui.TEXT);
    Ui.bold(name);
    name.setPadding(dp(22), dp(4), dp(22), dp(10));
    head.addView(name, new LinearLayout.LayoutParams(-1, -2));
    head.setOnTouchListener(this::drag);
    panel.addView(head);
    ScrollView scroll = new ScrollView(a);
    scroll.setVerticalScrollBarEnabled(false);
    rows = Ui.column(a);
    rows.setPadding(dp(10), 0, dp(10), dp(14));
    scroll.addView(rows);
    panel.addView(scroll, new LinearLayout.LayoutParams(-1, -2, 1));
  }

  private int dp(float n) {
    return Ui.dp(a, n);
  }

  /** The handle can be pulled down to close the menu. */
  private boolean drag(View v, MotionEvent e) {
    switch (e.getActionMasked()) {
      case MotionEvent.ACTION_DOWN -> dragFrom = e.getRawY();
      case MotionEvent.ACTION_MOVE ->
          panel.setTranslationY(Math.max(0, e.getRawY() - dragFrom));
      case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
        if (panel.getTranslationY() > dp(70)) dismiss();
        else panel.animate().translationY(0).setDuration(180);
      }
      default -> {}
    }
    return true;
  }

  Sheet row(String icon, String label, String value, Runnable action) {
    LinearLayout row = Ui.row(a);
    row.setPadding(dp(10), 0, dp(14), 0);
    row.setMinimumHeight(dp(54));
    row.setFocusable(true);
    row.setBackground(
        new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x333d8bff),
            null,
            Ui.shape(Color.WHITE, dp(16))));
    PlayerButton glyph = new PlayerButton(a, icon, "");
    glyph.setClickable(false);
    glyph.setFocusable(false);
    glyph.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    row.addView(glyph, new LinearLayout.LayoutParams(dp(40), dp(40)));
    TextView text = Ui.text(a, label, 16, Ui.TEXT);
    text.setPadding(dp(14), 0, dp(8), 0);
    row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
    if (value != null) {
      TextView end = Ui.text(a, value, 14, Ui.ACCENT_SOFT);
      row.addView(end);
    }
    row.setContentDescription(value == null ? label : label + "، " + value);
    row.setOnClickListener(
        v -> {
          dismiss();
          action.run();
        });
    Ui.pressEffect(row);
    rows.addView(row, new LinearLayout.LayoutParams(-1, -2));
    return this;
  }

  /** A line of choices; the current one is filled in. Stays open when {@code keep} is set. */
  Sheet chips(String[] labels, int selected, boolean keep, java.util.function.IntConsumer pick) {
    LinearLayout line = Ui.row(a);
    line.setPadding(dp(6), dp(4), dp(6), dp(10));
    TextView[] all = new TextView[labels.length];
    for (int i = 0; i < labels.length; i++) {
      int index = i;
      TextView chip = Ui.button(a, labels[i], () -> {});
      all[i] = chip;
      chip.setPadding(dp(4), 0, dp(4), 0);
      chip.setSingleLine();
      paint(chip, i == selected);
      chip.setOnClickListener(
          v -> {
            if (selected >= 0) for (int j = 0; j < all.length; j++) paint(all[j], j == index);
            pick.accept(index);
            if (!keep) postDelayed(this::dismiss, 130);
          });
      LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(48), 1);
      p.setMargins(dp(3), 0, dp(3), 0);
      line.addView(chip, p);
    }
    rows.addView(line, new LinearLayout.LayoutParams(-1, -2));
    return this;
  }

  private void paint(TextView chip, boolean on) {
    chip.setBackground(Ui.shape(on ? Ui.ACCENT : 0xff23272f, dp(16)));
    chip.setTextColor(on ? Color.WHITE : Ui.ACCENT_SOFT);
    chip.setSelected(on);
  }

  TextView note(String text) {
    TextView v = Ui.text(a, text, 14, Ui.MUTED);
    v.setPadding(dp(12), dp(6), dp(12), dp(8));
    rows.addView(v, new LinearLayout.LayoutParams(-1, -2));
    return v;
  }

  void show(FrameLayout root) {
    open = true;
    int width = root.getWidth(), height = root.getHeight();
    int wide = Math.min(width - dp(16), dp(460));
    panel.measure(
        MeasureSpec.makeMeasureSpec(wide, MeasureSpec.EXACTLY),
        MeasureSpec.makeMeasureSpec(Math.round(height * .86f), MeasureSpec.AT_MOST));
    LayoutParams p =
        new LayoutParams(
            wide, panel.getMeasuredHeight(), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
    p.bottomMargin = dp(8);
    addView(panel, p);
    root.addView(this, new LayoutParams(-1, -1));
    Ui.insets(this);
    requestApplyInsets();
    float down = panel.getMeasuredHeight() + dp(60);
    panel.setTranslationY(down);
    panel
        .animate()
        .translationY(0)
        .setDuration(320)
        .setInterpolator(new PathInterpolator(.16f, 1, .3f, 1));
    dim(0, 1, 220);
    for (int i = 0; i < rows.getChildCount(); i++) {
      View row = rows.getChildAt(i);
      row.setAlpha(0);
      row.setTranslationY(dp(26));
      row.animate()
          .alpha(1)
          .translationY(0)
          .setStartDelay(50 + i * 28L)
          .setDuration(260)
          .setInterpolator(new DecelerateInterpolator(2));
    }
  }

  private void dim(float from, float to, int ms) {
    ValueAnimator v = ValueAnimator.ofFloat(from, to);
    v.setDuration(ms);
    v.addUpdateListener(
        x -> setBackgroundColor(Math.round(0x99 * (float) x.getAnimatedValue()) << 24));
    v.start();
  }

  boolean isOpen() {
    return open;
  }

  void dismiss() {
    if (!open) return;
    open = false;
    setClickable(false);
    dim(1, 0, 200);
    panel
        .animate()
        .translationY(panel.getHeight() + dp(60))
        .setDuration(200)
        .setInterpolator(new AccelerateInterpolator(1.4f))
        .withEndAction(
            () -> {
              if (getParent() != null) ((ViewGroup) getParent()).removeView(this);
            });
    if (closed != null) closed.run();
  }
}
