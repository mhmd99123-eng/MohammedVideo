package com.mohammed.video;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.media.ThumbnailUtils;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.util.Size;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;

/** Tests the video, offers the sizes it can shrink to, and shows the result beside the original. */
public final class CompressActivity extends Activity {
  private static final int DELETE = 50, DELETE_OLD = 51;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final ExecutorService io = Executors.newSingleThreadExecutor();
  private Uri source;
  private String name;
  private boolean vault, destroyed, foreground, testing;
  private Compressor compressor;
  private Compressor.Plan plan;
  private Compressor.Choice chosen;
  private LinearLayout body;
  private TextView details, stage, percent;
  private ProgressBar bar;
  private String showing = "";

  static Intent open(Context c, Uri uri, String name, boolean vault) {
    return new Intent(c, CompressActivity.class)
        .setData(uri)
        .putExtra("name", name)
        .putExtra("vault", vault);
  }

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    source = getIntent().getData();
    name = getIntent().getStringExtra("name");
    if (name == null) name = "الفيديو";
    vault = getIntent().getBooleanExtra("vault", false);
    if (source == null || vault && !Vault.unlocked) {
      finish();
      return;
    }
    if (vault) VaultActivity.hideFromRecents(this);
    build();
    if (Build.VERSION.SDK_INT >= 33 && !getPreferences(0).getBoolean("asked", false)) {
      getPreferences(0).edit().putBoolean("asked", true).apply();
      requestPermissions(new String[] {android.Manifest.permission.POST_NOTIFICATIONS}, 30);
    }
    CompressService running = CompressService.active;
    if (running != null && running.working(source)) showWorking();
    else if (finished()) showDone();
    else test();
  }

  // ---- Screen ----

  private int dp(float n) {
    return Ui.dp(this, n);
  }

  private void build() {
    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    scroll.setBackgroundColor(Ui.BG);
    LinearLayout root = Ui.column(this);
    root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
    root.setPadding(dp(18), dp(14), dp(18), dp(24));
    scroll.addView(root);
    Ui.insets(scroll);
    setContentView(scroll);

    LinearLayout head = Ui.row(this);
    TextView title = Ui.text(this, "ضغط الفيديو", 28, Ui.TEXT);
    Ui.bold(title);
    head.addView(title, new LinearLayout.LayoutParams(0, dp(58), 1));
    head.addView(Ui.button(this, "رجوع", this::finish));
    root.addView(head);

    FrameLayout frame = new FrameLayout(this);
    frame.setBackground(Ui.shape(Ui.CARD, dp(20)));
    frame.setClipToOutline(true);
    ImageView image = new ImageView(this);
    image.setScaleType(ImageView.ScaleType.CENTER_CROP);
    frame.addView(image, new FrameLayout.LayoutParams(-1, -1));
    LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(-1, dp(178));
    fp.topMargin = dp(10);
    root.addView(frame, fp);
    TextView label = Ui.text(this, name, 14, Ui.TEXT);
    label.setSingleLine();
    label.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
    label.setPadding(dp(2), dp(12), dp(2), 0);
    root.addView(label);
    details = Ui.text(this, " ", 13, Ui.MUTED);
    details.setPadding(dp(2), dp(4), dp(2), dp(14));
    root.addView(details);
    body = Ui.column(this);
    root.addView(body, new LinearLayout.LayoutParams(-1, -2));

    Executors.newSingleThreadExecutor()
        .execute(
            () -> {
              Bitmap thumb = null;
              String text = null;
              try {
                Size size = new Size(960, 540);
                thumb =
                    "file".equals(source.getScheme())
                        ? ThumbnailUtils.createVideoThumbnail(
                            new File(source.getPath()), size, null)
                        : getContentResolver().loadThumbnail(source, size, null);
              } catch (Exception | OutOfMemoryError ignored) {
              }
              try {
                Compressor.Source s = Compressor.probe(this, source);
                text =
                    Vault.size(s.size)
                        + " · "
                        + s.info.width
                        + "×"
                        + s.info.height
                        + " · "
                        + s.codec()
                        + (s.hdr() ? " · HDR" : "")
                        + " · "
                        + Ui.time(s.info.duration);
              } catch (Exception ignored) {
              }
              Bitmap b = thumb;
              String line = text;
              main.post(
                  () -> {
                    if (destroyed) return;
                    if (b != null) Ui.fadeIn(image, b);
                    if (line != null) details.setText(ltr(line));
                  });
            });
  }

  /** Swaps the lower half of the screen, its rows rising in one after another. */
  private void swap(String what) {
    showing = what;
    body.removeAllViews();
    stage = null;
    percent = null;
    bar = null;
    main.post(
        () -> {
          for (int i = 0; i < body.getChildCount(); i++) Ui.enter(body.getChildAt(i), i);
        });
  }

  private TextView line(String text, int size, int color) {
    TextView v = Ui.text(this, text, size, color);
    v.setPadding(dp(2), dp(4), dp(2), dp(8));
    body.addView(v, new LinearLayout.LayoutParams(-1, -2));
    return v;
  }

  private TextView primary(String label, Runnable run) {
    TextView b = other(label, run);
    b.setBackground(Ui.shape(Ui.ACCENT, dp(18)));
    b.setTextColor(Color.WHITE);
    b.setTextSize(16);
    Ui.bold(b);
    return b;
  }

  private TextView other(String label, Runnable run) {
    TextView b = Ui.button(this, label, run);
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(54));
    p.topMargin = dp(10);
    body.addView(b, p);
    return b;
  }

  private void progress(String title) {
    percent = Ui.text(this, "", 44, Ui.TEXT);
    Ui.bold(percent);
    percent.setGravity(Gravity.CENTER);
    body.addView(percent, new LinearLayout.LayoutParams(-1, -2));
    bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
    bar.setMax(1000);
    bar.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
    bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff5b6573));
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(22));
    p.topMargin = dp(6);
    body.addView(bar, p);
    stage = line(title, 15, Ui.TEXT);
    stage.setGravity(Gravity.CENTER);
  }

  private void at(float part) {
    if (bar == null) return;
    bar.setProgress(Math.round(part * 1000), true);
    percent.setText(Math.round(part * 100) + "٪");
  }

  // ---- Testing ----

  private void test() {
    if (testing) return;
    CompressService other = CompressService.active;
    if (other != null) {
      swap("busy");
      line("فيه فيديو ثاني قاعد ينضغط الحين. انتظر يخلص وارجع هنا.", 15, Ui.TEXT);
      other("جرّب الحين", this::test);
      return;
    }
    testing = true;
    swap("test");
    progress("نجرّب الضغط على أصعب لقطات الفيديو…");
    TextView why =
        line("نقارن كل تجربة بالأصل عشان نلقى أصغر حجم بدون ما تلاحظ فرق.", 13, Ui.MUTED);
    why.setGravity(Gravity.CENTER);
    at(0);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    Compressor c =
        compressor = new Compressor(this, part -> main.post(() -> at(part)));
    io.execute(
        () -> {
          Compressor.Plan found = null;
          String error = null;
          try {
            found = c.plan(source);
          } catch (CancellationException e) {
            return;
          } catch (Exception | OutOfMemoryError e) {
            android.util.Log.w(Compressor.TAG, "plan", e);
            error = e.getMessage() == null ? "تعذّر فحص الفيديو" : e.getMessage();
          }
          Compressor.Plan p = found;
          String message = error;
          main.post(
              () -> {
                if (destroyed) return;
                testing = false;
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                if (message != null) showProblem(message);
                else {
                  plan = p;
                  showChoices();
                }
              });
        });
  }

  private void showProblem(String message) {
    swap("problem");
    line(message, 16, Ui.TEXT);
    line("الفيديو الأصلي محفوظ ما تغيّر فيه شي.", 13, Ui.MUTED);
    primary("جرّب مرة ثانية", this::test);
  }

  private void showChoices() {
    swap("choices");
    if (plan.same == null && plan.smaller == null) {
      TextView t = line("هذا الفيديو مضغوط أصلًا 👍", 20, Ui.TEXT);
      Ui.bold(t);
      line("لو ضغطناه مرة ثانية بتنقص جودته وما بيصغر حجمه كثير، فخلّه مثل ما هو.", 15, Ui.MUTED);
      primary("تمام", this::finish);
      return;
    }
    ArrayList<LinearLayout> cards = new ArrayList<>();
    if (plan.same == null)
      line("ما نقدر نصغّره كثير بنفس الجودة. هذا الخيار المتاح:", 14, Ui.MUTED);
    else if (plan.close)
      card(cards, "أقرب شي للأصل", "الفرق صعب تلاحظه", plan.same);
    else card(cards, "نفس الجودة", "ما تلاحظ فرق عن الأصل", plan.same);
    if (plan.smaller != null)
      card(cards, "حجم أصغر", "فرق بسيط ممكن يبان لو دققت", plan.smaller);
    select(cards, 0, plan.same != null ? plan.same : plan.smaller);
    primary("اضغط الفيديو", this::begin);
    TextView safe =
        line("نفس الدقة والفريمات والصوت. الأصل يبقى لين تقرر أنت.", 13, Ui.MUTED);
    safe.setGravity(Gravity.CENTER);
    safe.setPadding(0, dp(12), 0, 0);
  }

  private void card(
      ArrayList<LinearLayout> cards, String title, String note, Compressor.Choice c) {
    LinearLayout card = Ui.row(this);
    card.setPadding(dp(18), dp(14), dp(18), dp(14));
    LinearLayout words = Ui.column(this);
    TextView t = Ui.text(this, title, 18, Ui.TEXT);
    Ui.bold(t);
    words.addView(t);
    words.addView(Ui.text(this, note, 13, Ui.MUTED));
    card.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
    LinearLayout numbers = Ui.column(this);
    TextView size = Ui.text(this, ltr("≈ " + Vault.size(c.bytes)), 18, Ui.TEXT);
    Ui.bold(size);
    numbers.addView(size);
    numbers.addView(
        Ui.text(this, "أصغر بـ " + saved(plan.source.size, c.bytes) + "٪", 13, Ui.ACCENT_SOFT));
    card.addView(numbers);
    int index = cards.size();
    cards.add(card);
    card.setFocusable(true);
    card.setOnClickListener(v -> select(cards, index, c));
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
    p.topMargin = dp(10);
    body.addView(card, p);
  }

  private void select(ArrayList<LinearLayout> cards, int index, Compressor.Choice c) {
    chosen = c;
    for (int i = 0; i < cards.size(); i++) {
      android.graphics.drawable.GradientDrawable g =
          Ui.shape(i == index ? 0xff14233d : Ui.CARD, dp(20));
      g.setStroke(dp(2), i == index ? Ui.ACCENT : 0xff23272f);
      cards.get(i).setBackground(g);
      cards.get(i).setSelected(i == index);
    }
  }

  /** Keeps "430 MB" in that order inside Arabic text. */
  static String ltr(String s) {
    return "\u2066" + s + "\u2069";
  }

  static String size(long bytes) {
    return ltr(Vault.size(bytes));
  }

  private static int saved(long before, long after) {
    return (int) Math.max(0, Math.round(100 - after * 100.0 / before));
  }

  // ---- Working ----

  private void begin() {
    if (CompressService.active != null || BurnService.active != null) {
      Toast.makeText(this, "انتظر يخلص الفيديو الثاني أول", Toast.LENGTH_SHORT).show();
      return;
    }
    CompressService.state(this)
        .edit()
        .clear()
        .putString("status", "working")
        .putString("source", source.toString())
        .commit();
    startForegroundService(
        new Intent(this, CompressService.class)
            .setData(source)
            .putExtra("name", name)
            .putExtra("vault", vault)
            .putExtra("mime", plan.mime)
            .putExtra("bitrate", chosen.bitrate)
            .putExtra("expected", chosen.bytes));
    showWorking();
  }

  private void showWorking() {
    swap("working");
    progress("جارٍ تجهيز الفيديو…");
    TextView t = line("تقدر تطلع من التطبيق وتقفل الشاشة، والضغط يكمّل.", 13, Ui.MUTED);
    t.setGravity(Gravity.CENTER);
    other(
        "إلغاء",
        () -> {
          if (CompressService.active != null)
            startService(new Intent(this, CompressService.class).setAction("cancel"));
        });
    since = SystemClock.elapsedRealtime();
    main.removeCallbacks(tick);
    main.post(tick);
  }

  private long since;

  private final Runnable tick =
      new Runnable() {
        @Override
        public void run() {
          if (!foreground || !showing.equals("working")) return;
          CompressService s = CompressService.active;
          if (s != null) {
            if (stage != null && !s.stage().isEmpty()) {
              stage.setText(s.stage());
              if (s.progress() >= 0) at(s.progress() / 100f);
            }
          } else {
            SharedPreferences p = CompressService.state(CompressActivity.this);
            String status = p.getString("status", "");
            if (status.equals("done")) {
              showDone();
              return;
            }
            if (status.equals("cancelled")) {
              if (plan != null) showChoices();
              else test();
              return;
            }
            if (status.equals("error")) {
              showProblem(p.getString("error", "ما اكتمل الضغط"));
              return;
            }
            // The service takes a moment to start; after that, silence means it was stopped.
            if (SystemClock.elapsedRealtime() - since > 5000) {
              showProblem("توقف الضغط قبل ما يكتمل");
              return;
            }
          }
          main.postDelayed(this, 250);
        }
      };

  // ---- Result ----

  /** The copy made earlier from this very video, if it is still there. */
  private boolean finished() {
    SharedPreferences p = CompressService.state(this);
    if (!source.toString().equals(p.getString("source", ""))
        || !"done".equals(p.getString("status", ""))
        || p.getBoolean("deleted", false)) return false;
    try (ParcelFileDescriptor fd =
        getContentResolver().openFileDescriptor(Uri.parse(p.getString("output", "")), "r")) {
      return fd != null && fd.getStatSize() == p.getLong("after", -1);
    } catch (Exception e) {
      return false;
    }
  }

  private void showDone() {
    SharedPreferences p = CompressService.state(this);
    long before = p.getLong("before", 1), after = p.getLong("after", 1);
    boolean deleted = p.getBoolean("deleted", false);
    swap("done");
    TextView t = line("وفّرت " + size(before - after), 26, Ui.TEXT);
    Ui.bold(t);
    amount("الأصل", before, before, 0xff5b6573);
    amount("المضغوط", after, before, Ui.ACCENT);
    line(
        "تطابق الصورة مع الأصل "
            + String.format(Locale.US, "%.1f", p.getFloat("alike", 0) * 100)
            + "٪ حسب فحصنا"
            + (vault ? "\nالنسخة محفوظة داخل المجلد الآمن" : ""),
        13,
        Ui.MUTED);
    primary("شغّل المضغوط وقارن", () -> play(p.getString("output", ""), p.getString("outputName", "")));
    if (deleted) {
      line("انحذف الأصل، وبقيت النسخة المضغوطة.", 14, Ui.ACCENT_SOFT);
      return;
    }
    other("شغّل الأصل", () -> play(source.toString(), name));
    other("احذف الأصل وخلّ المضغوط", this::confirmDelete);
    other("اضغطه من جديد", this::test);
  }

  private void amount(String label, long bytes, long most, int color) {
    LinearLayout row = Ui.row(this);
    row.addView(Ui.text(this, label, 14, Ui.TEXT), new LinearLayout.LayoutParams(dp(72), -2));
    LinearLayout track = Ui.row(this);
    View fill = new View(this);
    fill.setBackground(Ui.shape(color, dp(7)));
    float part = Math.max(.03f, Math.min(1, bytes / (float) most));
    track.addView(fill, new LinearLayout.LayoutParams(0, dp(14), part));
    track.addView(new View(this), new LinearLayout.LayoutParams(0, dp(14), 1 - part));
    row.addView(track, new LinearLayout.LayoutParams(0, -2, 1));
    TextView size = Ui.text(this, size(bytes), 14, Ui.TEXT);
    size.setGravity(Gravity.END);
    row.addView(size, new LinearLayout.LayoutParams(dp(78), -2));
    row.setPadding(dp(2), dp(7), dp(2), dp(7));
    body.addView(row, new LinearLayout.LayoutParams(-1, -2));
  }

  private void play(String uri, String title) {
    startActivity(
        new Intent(this, PlayerActivity.class)
            .setData(Uri.parse(uri))
            .putExtra("name", title)
            .putExtra("vault", vault));
  }

  private void confirmDelete() {
    if (!finished()) {
      Toast.makeText(this, "ما لقينا النسخة المضغوطة، فما نحذف الأصل", Toast.LENGTH_LONG).show();
      return;
    }
    if (vault) {
      new AlertDialog.Builder(this)
          .setTitle("تحذف الأصل؟")
          .setMessage("ما فيه سلة محذوفات للمجلد الآمن، فما تقدر ترجّعه. النسخة المضغوطة تبقى.")
          .setPositiveButton("احذف الأصل", (d, w) -> checkThenDelete())
          .setNegativeButton("إلغاء", null)
          .show();
    } else checkThenDelete();
  }

  /** Reads the copy once more, decoding pictures from it, before the original can go. */
  private void checkThenDelete() {
    String output = CompressService.state(this).getString("output", "");
    io.execute(
        () -> {
          boolean good;
          try {
            MediaInfo.verify(
                MediaInfo.read(this, source, false),
                MediaInfo.read(this, Uri.parse(output), true));
            good = true;
          } catch (Exception e) {
            good = false;
          }
          boolean ok = good;
          main.post(
              () -> {
                if (destroyed || !foreground) return;
                if (ok) delete();
                else
                  Toast.makeText(
                          this, "ما قدرنا نتأكد من النسخة، فما حذفنا الأصل", Toast.LENGTH_LONG)
                      .show();
              });
        });
  }

  private void delete() {
    try {
      if (vault) {
        Vault.Entry e = Vault.find(this, source.getLastPathSegment());
        if (e != null && Vault.delete(this, e)) deleted();
      } else if (Build.VERSION.SDK_INT >= 30)
        startIntentSenderForResult(
            MediaStore.createDeleteRequest(getContentResolver(), Collections.singletonList(source))
                .getIntentSender(),
            DELETE,
            null,
            0,
            0,
            0);
      else {
        getContentResolver().delete(source, null, null);
        deleted();
      }
    } catch (RecoverableSecurityException e) {
      try {
        startIntentSenderForResult(
            e.getUserAction().getActionIntent().getIntentSender(), DELETE_OLD, null, 0, 0, 0);
      } catch (IntentSender.SendIntentException ignored) {
      }
    } catch (Exception e) {
      Toast.makeText(this, "تعذّر حذف الأصل، وهو باقي مكانه", Toast.LENGTH_LONG).show();
    }
  }

  private void deleted() {
    CompressService.state(this).edit().putBoolean("deleted", true).commit();
    showDone();
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (result != RESULT_OK) return;
    if (request == DELETE) deleted();
    else if (request == DELETE_OLD) delete();
  }

  // ---- Life ----

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    if (intent.getData() != null && !intent.getData().equals(source)) {
      setIntent(intent);
      recreate();
    }
  }

  @Override
  protected void onStart() {
    super.onStart();
    if (vault && !Vault.unlocked) finish();
  }

  @Override
  protected void onResume() {
    super.onResume();
    foreground = true;
    main.removeCallbacks(tick);
    main.post(tick);
  }

  @Override
  protected void onPause() {
    foreground = false;
    super.onPause();
  }

  @Override
  protected void onDestroy() {
    destroyed = true;
    if (compressor != null) compressor.cancel();
    main.removeCallbacksAndMessages(null);
    io.shutdown();
    super.onDestroy();
  }
}
