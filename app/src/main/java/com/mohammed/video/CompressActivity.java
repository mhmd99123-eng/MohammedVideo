package com.mohammed.video;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.*;
import android.media.ThumbnailUtils;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.util.*;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.IntConsumer;

/**
 * The compression studio: choose videos, choose how, watch them shrink, then clear out the old
 * ones. The private folder gets the same screen with only its own videos in it.
 */
public final class CompressActivity extends Activity {
  private static final int DELETE = 50, DELETE_OLD = 51;
  private static final int[] SIDES = {0, 1440, 1080, 720, 480}, TARGETS = {10, 16, 25, 50, 100};
  private static final int LINE = 0xff23272f;

  private static final class Item {
    Uri uri;
    String name;
    long size, duration, date;
    int width, height;
  }

  private final Handler main = new Handler(Looper.getMainLooper());
  private final ExecutorService io = Executors.newSingleThreadExecutor();
  private final ExecutorService pictures = Executors.newFixedThreadPool(2);
  private final LruCache<String, Bitmap> cache =
      new LruCache<String, Bitmap>(24 << 20) {
        @Override
        protected int sizeOf(String k, Bitmap b) {
          return b.getAllocationByteCount();
        }
      };
  private final ArrayList<Item> all = new ArrayList<>();
  private final LinkedHashSet<Uri> picked = new LinkedHashSet<>();
  private CompressOptions options;
  private boolean vault, destroyed, foreground, direct;
  private String page = "";
  private int sort;
  private FrameLayout screen;
  private LinearLayout root;
  private Sheet sheet;

  static Intent open(Context c, Collection<Uri> uris, boolean vault) {
    return new Intent(c, CompressActivity.class)
        .putParcelableArrayListExtra("uris", new ArrayList<>(uris))
        .putExtra("vault", vault);
  }

  /** The list of what is going on, or the chooser when nothing is. */
  static Intent queue(Context c, boolean vault) {
    return new Intent(c, CompressActivity.class).putExtra("vault", vault);
  }

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    vault = getIntent().getBooleanExtra("vault", false);
    if (vault && !Vault.unlocked) {
      finish();
      return;
    }
    if (vault) VaultActivity.hideFromRecents(this);
    options = CompressOptions.last(this);
    screen = new FrameLayout(this);
    screen.setBackgroundColor(Ui.BG);
    root = Ui.column(this);
    root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
    root.setPadding(dp(18), dp(12), dp(18), dp(12));
    screen.addView(root, new FrameLayout.LayoutParams(-1, -1));
    Ui.insets(root);
    setContentView(screen);
    begin();
  }

  @SuppressWarnings("deprecation")
  private void begin() {
    ArrayList<Uri> uris = getIntent().getParcelableArrayListExtra("uris");
    picked.clear();
    direct = uris != null && !uris.isEmpty();
    if (!direct) {
      if (CompressQueue.working(this, vault)) {
        showQueue();
        return;
      }
      io.execute(
          () -> {
            CompressQueue.prune(this, vault);
            main.post(
                () -> {
                  if (destroyed) return;
                  if (CompressQueue.list(this, vault).isEmpty()) showPick();
                  else showQueue();
                });
          });
      return;
    }
    CompressQueue.Job known = uris.size() == 1 ? CompressQueue.find(this, uris.get(0)) : null;
    if (known != null && (!known.over() || known.status == CompressQueue.DONE && !known.deleted)) {
      showQueue();
      return;
    }
    picked.addAll(uris);
    showOptions();
    io.execute(
        () -> {
          ArrayList<Item> found = new ArrayList<>();
          for (Uri u : uris) {
            Item i = read(u);
            if (i != null) found.add(i);
          }
          main.post(
              () -> {
                if (destroyed) return;
                all.clear();
                all.addAll(found);
                picked.clear();
                for (Item i : found) picked.add(i.uri);
                if (page.equals("options")) {
                  if (found.isEmpty()) {
                    toast("ما قدرنا نفتح الفيديو");
                    finish();
                  } else showOptions();
                }
              });
        });
  }

  // ---- Small helpers ----

  private int dp(float n) {
    return Ui.dp(this, n);
  }

  private void toast(String s) {
    Toast.makeText(this, s, Toast.LENGTH_LONG).show();
  }

  /** Keeps "430 MB" in that order inside Arabic text. */
  static String ltr(String s) {
    return "\u2066" + s + "\u2069";
  }

  static String size(long bytes) {
    return ltr(Vault.size(bytes));
  }

  private static int saved(long before, long after) {
    return (int) Math.max(0, Math.round(100 - after * 100.0 / Math.max(1, before)));
  }

  private void turn(String to, String title, String under) {
    page = to;
    main.removeCallbacks(tick);
    root.removeAllViews();
    LinearLayout head = Ui.row(this);
    LinearLayout words = Ui.column(this);
    TextView t = Ui.text(this, title, 26, Ui.TEXT);
    Ui.bold(t);
    words.addView(t);
    if (under != null) words.addView(Ui.text(this, under, 13, Ui.MUTED));
    head.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
    head.addView(Ui.button(this, "رجوع", this::onBackPressed));
    head.setPadding(0, dp(4), 0, dp(10));
    root.addView(head, new LinearLayout.LayoutParams(-1, -2));
    root.setAlpha(0);
    root.setTranslationY(dp(14));
    root.animate().alpha(1).translationY(0).setDuration(220);
  }

  private TextView primary(String label, Runnable run) {
    TextView b = Ui.button(this, label, run);
    b.setBackground(Ui.shape(Ui.ACCENT, dp(18)));
    b.setTextColor(Color.WHITE);
    b.setTextSize(16);
    Ui.bold(b);
    return b;
  }

  private LinearLayout.LayoutParams wide(int height, int top) {
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, height);
    p.topMargin = dp(top);
    return p;
  }

  private void paint(TextView chip, boolean on) {
    chip.setBackground(Ui.shape(on ? Ui.ACCENT : LINE, dp(14)));
    chip.setTextColor(on ? Color.WHITE : Ui.ACCENT_SOFT);
    chip.setSelected(on);
  }

  private void picture(ImageView into, Uri uri) {
    String key = uri.toString();
    into.setTag(key);
    Bitmap b = cache.get(key);
    into.setImageBitmap(b);
    into.setAlpha(1f);
    if (b != null) return;
    pictures.execute(
        () -> {
          // Scrolled past before its turn came.
          if (destroyed || !key.equals(into.getTag())) return;
          Bitmap made = null;
          try {
            Size size = new Size(320, 320);
            made =
                "file".equals(uri.getScheme())
                    ? ThumbnailUtils.createVideoThumbnail(new File(uri.getPath()), size, null)
                    : getContentResolver().loadThumbnail(uri, size, null);
          } catch (Exception | OutOfMemoryError ignored) {
          }
          if (made == null) return;
          cache.put(key, made);
          Bitmap done = made;
          main.post(
              () -> {
                if (!destroyed && key.equals(into.getTag())) Ui.fadeIn(into, done);
              });
        });
  }

  private ImageView thumb() {
    ImageView v = new ImageView(this);
    v.setScaleType(ImageView.ScaleType.CENTER_CROP);
    v.setBackground(Ui.shape(Ui.CARD, dp(12)));
    v.setClipToOutline(true);
    return v;
  }

  // ---- Reading the library ----

  private static final String[] COLUMNS = {
    "_id", "_display_name", "_size", "duration", "date_added", "width", "height"
  };

  private Item read(Uri uri) {
    if (vault) {
      Vault.Entry e = Vault.find(this, uri.getLastPathSegment());
      return e == null ? null : from(e);
    }
    try (Cursor c = getContentResolver().query(uri, COLUMNS, null, null, null)) {
      return c != null && c.moveToFirst() ? from(c) : null;
    } catch (RuntimeException e) {
      return null;
    }
  }

  private Item from(Vault.Entry e) {
    Item i = new Item();
    i.uri = Uri.fromFile(e.file);
    i.name = e.name;
    i.size = e.size;
    i.duration = e.duration;
    i.date = e.added;
    try {
      MediaInfo m = MediaInfo.read(this, i.uri, false);
      i.width = m.width;
      i.height = m.height;
      i.duration = m.duration;
    } catch (Exception ignored) {
    }
    return i;
  }

  private static Item from(Cursor c) {
    Item i = new Item();
    i.uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(0));
    i.name = c.isNull(1) ? "فيديو" : c.getString(1);
    i.size = c.getLong(2);
    i.duration = c.getLong(3);
    i.date = c.getLong(4) * 1000;
    i.width = c.getInt(5);
    i.height = c.getInt(6);
    return i;
  }

  private boolean allowed() {
    if (vault) return true;
    if (Build.VERSION.SDK_INT >= 34
        && checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            == PackageManager.PERMISSION_GRANTED) return true;
    return checkSelfPermission(
            Build.VERSION.SDK_INT >= 33
                ? Manifest.permission.READ_MEDIA_VIDEO
                : Manifest.permission.READ_EXTERNAL_STORAGE)
        == PackageManager.PERMISSION_GRANTED;
  }

  private void scan(Runnable then) {
    io.execute(
        () -> {
          ArrayList<Item> found = new ArrayList<>();
          if (vault) {
            for (Vault.Entry e : Vault.list(this)) if (e.video()) found.add(from(e));
          } else
            try (Cursor c =
                getContentResolver()
                    .query(
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                        COLUMNS,
                        "is_pending = 0",
                        null,
                        null)) {
              if (c != null) while (c.moveToNext()) found.add(from(c));
            } catch (RuntimeException ignored) {
            }
          main.post(
              () -> {
                if (destroyed) return;
                all.clear();
                all.addAll(found);
                HashSet<Uri> here = new HashSet<>();
                for (Item i : found) here.add(i.uri);
                picked.retainAll(here);
                then.run();
              });
        });
  }

  // ---- 1. Choosing videos ----

  private TextView total, next, everything;
  private BaseAdapter tiles;

  private static boolean ours(Item i) {
    return i.name.contains("_compressed");
  }

  private void showPick() {
    turn("pick", "ضغط الفيديوهات", "حدد اللي تبيه، والأكبر حجمًا فوق");
    if (!allowed()) {
      TextView t =
          Ui.text(this, "اسمح للتطبيق بالوصول للفيديوهات من الشاشة الرئيسية أول.", 16, Ui.MUTED);
      t.setPadding(0, dp(30), 0, 0);
      root.addView(t);
      return;
    }
    LinearLayout chips = Ui.row(this);
    String[] sorts = {"الأكبر", "الأحدث", "الأطول"};
    TextView[] views = new TextView[3];
    for (int i = 0; i < 3; i++) {
      int which = i;
      views[i] =
          Ui.button(
              this,
              sorts[i],
              () -> {
                sort = which;
                for (int k = 0; k < 3; k++) paint(views[k], k == which);
                arrange();
              });
      paint(views[i], i == sort);
      LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(44), 1);
      p.setMarginEnd(dp(6));
      chips.addView(views[i], p);
    }
    everything = Ui.button(this, "حدد الكل", this::pickAll);
    chips.addView(everything, new LinearLayout.LayoutParams(-2, dp(44)));
    root.addView(chips);

    GridView grid = new GridView(this);
    grid.setNumColumns(3);
    grid.setHorizontalSpacing(dp(8));
    grid.setVerticalSpacing(dp(8));
    grid.setPadding(0, dp(12), 0, dp(12));
    grid.setClipToPadding(false);
    grid.setSelector(android.R.color.transparent);
    tiles = new Tiles();
    grid.setAdapter(tiles);
    grid.setOnItemClickListener(
        (p, v, at, id) -> {
          Item i = all.get(at);
          if (!picked.remove(i.uri)) picked.add(i.uri);
          count();
        });
    root.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1));

    LinearLayout bar = Ui.row(this);
    total = Ui.text(this, "", 15, Ui.TEXT);
    bar.addView(total, new LinearLayout.LayoutParams(0, -2, 1));
    next =
        primary(
            "التالي",
            () -> {
              if (picked.isEmpty()) toast("حدد فيديو واحد على الأقل");
              else showOptions();
            });
    bar.addView(next, new LinearLayout.LayoutParams(dp(130), dp(52)));
    root.addView(bar);
    count();
    scan(
        () -> {
          if (page.equals("pick")) arrange();
        });
  }

  private void arrange() {
    all.sort(
        sort == 0
            ? (a, b) -> Long.compare(b.size, a.size)
            : sort == 1
                ? (a, b) -> Long.compare(b.date, a.date)
                : (a, b) -> Long.compare(b.duration, a.duration));
    count();
  }

  /** Leaves out what this app already compressed. */
  private void pickAll() {
    int able = 0;
    for (Item i : all) if (!ours(i)) able++;
    boolean clear = picked.size() >= able && able > 0;
    picked.clear();
    if (!clear) for (Item i : all) if (!ours(i)) picked.add(i.uri);
    count();
  }

  private void count() {
    long bytes = 0;
    for (Item i : chosen()) bytes += i.size;
    total.setText(
        picked.isEmpty() ? "ما حددت شي" : "محدد " + picked.size() + " · " + size(bytes));
    next.setAlpha(picked.isEmpty() ? .45f : 1);
    everything.setText(picked.isEmpty() ? "حدد الكل" : "شيل التحديد");
    if (!picked.isEmpty())
      everything.setOnClickListener(
          v -> {
            picked.clear();
            count();
          });
    else everything.setOnClickListener(v -> pickAll());
    tiles.notifyDataSetChanged();
  }

  private ArrayList<Item> chosen() {
    ArrayList<Item> out = new ArrayList<>();
    for (Item i : all) if (picked.contains(i.uri)) out.add(i);
    return out;
  }

  private final class Tiles extends BaseAdapter {
    @Override
    public int getCount() {
      return all.size();
    }

    @Override
    public Object getItem(int p) {
      return all.get(p);
    }

    @Override
    public long getItemId(int p) {
      return p;
    }

    @Override
    public View getView(int p, View old, ViewGroup parent) {
      FrameLayout tile = (FrameLayout) old;
      if (tile == null) {
        tile = new FrameLayout(CompressActivity.this);
        int side = (getResources().getDisplayMetrics().widthPixels - dp(52)) / 3;
        tile.setLayoutParams(new AbsListView.LayoutParams(-1, side));
        tile.setBackground(Ui.shape(Ui.CARD, dp(14)));
        tile.setClipToOutline(true);
        ImageView image = new ImageView(CompressActivity.this);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        tile.addView(image, new FrameLayout.LayoutParams(-1, -1));
        TextView label = Ui.text(CompressActivity.this, "", 12, Color.WHITE);
        label.setGravity(Gravity.CENTER);
        label.setBackgroundColor(0xb0000000);
        label.setPadding(0, dp(3), 0, dp(3));
        tile.addView(label, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        TextView check = Ui.text(CompressActivity.this, "✓", 30, Color.WHITE);
        check.setGravity(Gravity.CENTER);
        check.setBackgroundColor(0x993d8bff);
        tile.addView(check, new FrameLayout.LayoutParams(-1, -1));
        Ui.pressEffect(tile);
      }
      Item i = all.get(p);
      picture((ImageView) tile.getChildAt(0), i.uri);
      ((TextView) tile.getChildAt(1))
          .setText(
              ltr(Vault.size(i.size) + " · " + Ui.time(i.duration)) + (ours(i) ? "\nمضغوط" : ""));
      boolean on = picked.contains(i.uri);
      tile.getChildAt(2).setVisibility(on ? View.VISIBLE : View.GONE);
      tile.setContentDescription(i.name + (on ? "، محدد" : ""));
      return tile;
    }
  }

  // ---- 2. Choosing how ----

  private TextView expected;
  private LinearLayout targets;

  private void showOptions() {
    ArrayList<Item> list = chosen();
    long bytes = 0;
    for (Item i : list) bytes += i.size;
    turn(
        "options",
        "خيارات الضغط",
        list.isEmpty()
            ? "جارٍ القراءة…"
            : list.size() == 1
                ? ltr(list.get(0).name)
                : list.size() + " فيديو · " + size(bytes));
    ScrollView scroll = new ScrollView(this);
    scroll.setVerticalScrollBarEnabled(false);
    LinearLayout body = Ui.column(this);
    scroll.addView(body);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

    if (!list.isEmpty()) {
      LinearLayout strip = Ui.row(this);
      for (int i = 0; i < Math.min(5, list.size()); i++) {
        ImageView v = thumb();
        picture(v, list.get(i).uri);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(58), dp(58));
        p.setMarginEnd(dp(8));
        strip.addView(v, p);
      }
      if (list.size() > 5) strip.addView(Ui.text(this, "+" + (list.size() - 5), 16, Ui.MUTED));
      body.addView(strip, wide(-2, 2));
    }

    group(
        body,
        "الجودة",
        new String[] {"نفس الجودة", "متوازن", "أصغر", "حجم محدد"},
        options.quality,
        i -> {
          options.quality = i;
          targets.setVisibility(i == CompressOptions.TARGET ? View.VISIBLE : View.GONE);
        });
    targets = Ui.column(this);
    String[] names = new String[TARGETS.length];
    for (int i = 0; i < names.length; i++) names[i] = ltr(TARGETS[i] + " MB");
    group(
        targets,
        "أقصى حجم لكل فيديو",
        names,
        at(TARGETS, options.targetMb),
        i -> options.targetMb = TARGETS[i]);
    body.addView(targets);
    targets.setVisibility(options.quality == CompressOptions.TARGET ? View.VISIBLE : View.GONE);
    group(
        body,
        "السرعة",
        new String[] {"سريع", "أدق (أبطأ شوي)"},
        options.fast ? 0 : 1,
        i -> options.fast = i == 0);
    group(
        body,
        "الدقة",
        new String[] {"الأصلية", "1440", "1080", "720", "480"},
        at(SIDES, options.shortSide),
        i -> options.shortSide = SIDES[i]);
    group(
        body,
        "الفريمات",
        new String[] {"الأصلية", "30 كحد أقصى"},
        options.fps == 0 ? 0 : 1,
        i -> options.fps = i == 0 ? 0 : 30);
    group(
        body,
        "الصوت",
        new String[] {"مثل الأصل", "أخف", "بدون صوت"},
        options.audio,
        i -> options.audio = i);
    group(
        body,
        "الصيغة",
        new String[] {"H.265 (أصغر)", "H.264 (لكل الأجهزة)"},
        options.h264 ? 1 : 0,
        i -> options.h264 = i == 1);
    group(
        body,
        "بعد ما يخلص",
        new String[] {"خلّ القديم", "احذف القديم"},
        options.replace ? 1 : 0,
        i -> options.replace = i == 1);
    TextView safe =
        Ui.text(
            this,
            "الحذف يصير بعد ما نفحص النسخة الجديدة، والجوال يسألك مرة وحدة للكل.",
            13,
            Ui.MUTED);
    safe.setPadding(dp(2), dp(6), dp(2), dp(16));
    body.addView(safe);

    LinearLayout bar = Ui.row(this);
    bar.setPadding(0, dp(10), 0, 0);
    expected = Ui.text(this, "", 14, Ui.TEXT);
    bar.addView(expected, new LinearLayout.LayoutParams(0, -2, 1));
    bar.addView(primary("ابدأ الضغط", this::start), new LinearLayout.LayoutParams(dp(150), dp(54)));
    root.addView(bar);
    guess();
  }

  private static int at(int[] values, int wanted) {
    for (int i = 0; i < values.length; i++) if (values[i] == wanted) return i;
    return 0;
  }

  private void group(
      LinearLayout into, String title, String[] names, int now, IntConsumer pick) {
    TextView t = Ui.text(this, title, 14, Ui.MUTED);
    t.setPadding(dp(2), dp(14), dp(2), dp(6));
    into.addView(t);
    LinearLayout line = Ui.row(this);
    TextView[] chips = new TextView[names.length];
    for (int i = 0; i < names.length; i++) {
      int which = i;
      chips[i] =
          Ui.button(
              this,
              names[i],
              () -> {
                for (int k = 0; k < chips.length; k++) paint(chips[k], k == which);
                pick.accept(which);
                guess();
              });
      chips[i].setTextSize(13);
      chips[i].setPadding(dp(3), 0, dp(3), 0);
      paint(chips[i], i == now);
      LinearLayout.LayoutParams p =
          new LinearLayout.LayoutParams(0, dp(46), 2 + names[i].length() / 5f);
      if (i > 0) p.setMarginStart(dp(6));
      line.addView(chips[i], p);
    }
    into.addView(line, new LinearLayout.LayoutParams(-1, -2));
  }

  /** Only a rough number until the first pieces have been tried. */
  private void guess() {
    if (expected == null) return;
    long before = 0, after = 0;
    for (Item i : chosen()) {
      before += i.size;
      long g = Compressor.guess(this, i.size, i.duration, i.width, i.height, options);
      after += g <= 0 ? i.size : g;
    }
    expected.setText(
        before == 0 ? "" : "تقدير مبدئي\n" + size(before) + " ← " + ltr("≈ " + Vault.size(after)));
  }

  private void start() {
    ArrayList<Item> list = chosen();
    if (list.isEmpty()) return;
    if (BurnService.active != null) {
      toast("انتظر يخلص حرق الترجمة أول");
      return;
    }
    if (Build.VERSION.SDK_INT >= 33 && !getPreferences(0).getBoolean("asked", false)) {
      getPreferences(0).edit().putBoolean("asked", true).apply();
      requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 30);
    }
    options.remember(this);
    ArrayList<CompressQueue.Job> jobs = new ArrayList<>();
    for (Item i : list) {
      CompressQueue.Job j = new CompressQueue.Job();
      j.uri = i.uri;
      j.name = i.name;
      j.size = i.size;
      j.duration = i.duration;
      j.width = i.width;
      j.height = i.height;
      j.vault = vault;
      j.options = CompressOptions.from(options.json());
      jobs.add(j);
    }
    CompressQueue.add(this, jobs, vault);
    asked = false;
    CompressService.start(this);
    showQueue();
  }

  // ---- 3. Watching, and clearing up ----

  private ArrayList<CompressQueue.Job> jobs = new ArrayList<>();
  private TextView headline, subline;
  private ProgressBar bar;
  private LinearLayout buttons;
  private BaseAdapter rows;
  private String shape = "";

  /** So the system's delete question is asked once per run, not every time the screen returns. */
  private boolean asked;

  private void showQueue() {
    turn("queue", "ضغط الفيديوهات", null);
    LinearLayout card = Ui.column(this);
    card.setBackground(Ui.shape(Ui.CARD, dp(20)));
    card.setPadding(dp(18), dp(14), dp(18), dp(14));
    headline = Ui.text(this, "", 24, Ui.TEXT);
    Ui.bold(headline);
    card.addView(headline);
    subline = Ui.text(this, "", 14, Ui.MUTED);
    subline.setPadding(0, dp(2), 0, dp(6));
    card.addView(subline);
    bar = bar(1000);
    card.addView(bar, new LinearLayout.LayoutParams(-1, dp(16)));
    root.addView(card, wide(-2, 0));
    ListView list = new ListView(this);
    list.setDivider(null);
    list.setSelector(android.R.color.transparent);
    list.setPadding(0, dp(8), 0, dp(8));
    list.setClipToPadding(false);
    rows = new Rows();
    list.setAdapter(rows);
    list.setOnItemClickListener((p, v, at, id) -> tapped(jobs.get(at)));
    root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
    buttons = Ui.column(this);
    root.addView(buttons);
    shape = "";
    jobs = CompressQueue.list(this, vault);
    if (!over()) asked = false;
    main.post(tick);
  }

  private ProgressBar bar(int max) {
    ProgressBar b = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
    b.setMax(max);
    b.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
    b.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff5b6573));
    return b;
  }

  private boolean over() {
    for (CompressQueue.Job j : jobs) if (!j.over()) return false;
    return true;
  }

  private final Runnable tick =
      new Runnable() {
        @Override
        public void run() {
          if (!foreground || !page.equals("queue")) return;
          refresh();
          if (!over()) main.postDelayed(this, 500);
        }
      };

  /** Finished, checked, and the original still there. */
  private ArrayList<CompressQueue.Job> replaceable() {
    ArrayList<CompressQueue.Job> out = new ArrayList<>();
    for (CompressQueue.Job j : jobs)
      if (j.status == CompressQueue.DONE && !j.deleted) out.add(j);
    return out;
  }

  private void refresh() {
    jobs = CompressQueue.list(this, vault);
    int done = 0, left = 0, broken = 0, finished = 0;
    long before = 0, after = 0;
    for (CompressQueue.Job j : jobs) {
      if (j.over()) finished++;
      if (j.status == CompressQueue.DONE) {
        done++;
        before += j.size;
        after += j.after;
      } else if (j.status == CompressQueue.SKIPPED) left++;
      else if (j.over()) broken++;
    }
    boolean over = over();
    if (over) {
      headline.setText(done > 0 ? "وفّرت " + size(before - after) : "خلصنا");
      subline.setText(
          (done > 0
                  ? "انضغط " + done + " · " + size(before) + " ← " + size(after)
                  : "ما انضغط شي")
              + (left > 0 ? " · " + left + " ما يحتاج" : "")
              + (broken > 0 ? " · " + broken + " ما اكتمل" : ""));
    } else {
      CompressService s = CompressService.active;
      headline.setText(Math.round(CompressQueue.progress(jobs) * 100) + "٪");
      subline.setText(
          "خلص " + finished + " من " + jobs.size() + (s == null ? "" : s.remaining()));
    }
    bar.setProgress(Math.round(CompressQueue.progress(jobs) * 1000), !over);
    bar.setVisibility(over ? View.GONE : View.VISIBLE);
    int old = replaceable().size();
    String now = over + " " + old + " " + broken;
    if (!now.equals(shape)) {
      shape = now;
      actions(over, old, broken);
    }
    rows.notifyDataSetChanged();
    if (over && !asked && foreground) {
      ArrayList<CompressQueue.Job> wanted = replaceable();
      wanted.removeIf(j -> !j.options.replace);
      if (!wanted.isEmpty()) {
        asked = true;
        clear(wanted);
      }
    }
  }

  private void actions(boolean over, int old, int broken) {
    buttons.removeAllViews();
    if (!over) {
      TextView t =
          Ui.text(this, "تقدر تطلع من التطبيق وتقفل الشاشة، والضغط يكمّل.", 13, Ui.MUTED);
      t.setGravity(Gravity.CENTER);
      buttons.addView(t, wide(-2, 4));
      buttons.addView(
          Ui.button(this, "إلغاء الكل", () -> CompressService.cancel(this, null, vault)),
          wide(dp(52), 8));
      return;
    }
    if (old > 0)
      buttons.addView(
          primary(
              old == 1 ? "احذف القديم" : "احذف القديمة (" + old + ")",
              () -> clear(replaceable())),
          wide(dp(54), 6));
    if (broken > 0)
      buttons.addView(Ui.button(this, "كمّل الباقي (" + broken + ")", this::again), wide(dp(50), 8));
    buttons.addView(
        Ui.button(
            this,
            "اضغط فيديوهات ثانية",
            () -> {
              direct = false;
              picked.clear();
              showPick();
            }),
        wide(dp(50), 8));
  }

  private void again() {
    for (CompressQueue.Job j : jobs)
      if (j.status == CompressQueue.FAILED || j.status == CompressQueue.CANCELLED) {
        j.cancel = new java.util.concurrent.atomic.AtomicBoolean();
        j.progress = 0;
        j.text = "";
        j.status = CompressQueue.WAITING;
      }
    CompressQueue.save(this);
    asked = false;
    CompressService.start(this);
    main.removeCallbacks(tick);
    main.post(tick);
  }

  private void tapped(CompressQueue.Job j) {
    if (j.status == CompressQueue.WAITING || j.status == CompressQueue.RUNNING) {
      sheet = new Sheet(this, j.name, () -> sheet = null);
      sheet.row("close", "ألغِ هذا الفيديو", null, () -> CompressService.cancel(this, j, vault));
      sheet.show(screen);
      return;
    }
    if (j.status != CompressQueue.DONE) {
      if (!j.deleted) play(j.uri, j.name);
      return;
    }
    sheet = new Sheet(this, j.name, () -> sheet = null);
    sheet.row("play", "شغّل المضغوط", size(j.after), () -> play(Uri.parse(j.output), j.outputName));
    if (!j.deleted) {
      sheet.row("play", "شغّل الأصل", size(j.size), () -> play(j.uri, j.name));
      sheet.row("compress", "احذف الأصل", null, () -> clear(Collections.singletonList(j)));
    }
    sheet.note("تطابق الصورة مع الأصل " + String.format(Locale.US, "%.1f", j.alike * 100) + "٪ حسب فحصنا");
    sheet.show(screen);
  }

  private void play(Uri uri, String name) {
    startActivity(
        new Intent(this, PlayerActivity.class)
            .setData(uri)
            .putExtra("name", name)
            .putExtra("vault", vault));
  }

  private final class Rows extends BaseAdapter {
    @Override
    public int getCount() {
      return jobs.size();
    }

    @Override
    public Object getItem(int p) {
      return jobs.get(p);
    }

    @Override
    public long getItemId(int p) {
      return p;
    }

    @Override
    public View getView(int p, View old, ViewGroup parent) {
      LinearLayout row = (LinearLayout) old;
      if (row == null) {
        row = Ui.row(CompressActivity.this);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        row.setPadding(0, dp(7), 0, dp(7));
        row.addView(thumb(), new LinearLayout.LayoutParams(dp(62), dp(62)));
        LinearLayout words = Ui.column(CompressActivity.this);
        words.setPadding(dp(12), 0, dp(8), 0);
        TextView name = Ui.text(CompressActivity.this, "", 14, Ui.TEXT);
        name.setSingleLine();
        name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        words.addView(name, new LinearLayout.LayoutParams(-1, -2));
        TextView text = Ui.text(CompressActivity.this, "", 13, Ui.MUTED);
        words.addView(text, new LinearLayout.LayoutParams(-1, -2));
        words.addView(bar(1000), new LinearLayout.LayoutParams(-1, dp(12)));
        row.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        TextView end = Ui.text(CompressActivity.this, "", 15, Ui.ACCENT_SOFT);
        Ui.bold(end);
        row.addView(end);
      }
      CompressQueue.Job j = jobs.get(p);
      ImageView image = (ImageView) row.getChildAt(0);
      Uri from = j.deleted && j.output != null ? Uri.parse(j.output) : j.uri;
      if (!from.toString().equals(image.getTag())) picture(image, from);
      LinearLayout words = (LinearLayout) row.getChildAt(1);
      ((TextView) words.getChildAt(0)).setText(ltr(j.name));
      TextView text = (TextView) words.getChildAt(1);
      ProgressBar at = (ProgressBar) words.getChildAt(2);
      at.setVisibility(j.status == CompressQueue.RUNNING ? View.VISIBLE : View.GONE);
      at.setProgress(Math.round(j.progress * 1000));
      TextView end = (TextView) row.getChildAt(2);
      switch (j.status) {
        case CompressQueue.WAITING -> {
          text.setText("ينتظر دوره · " + size(j.size));
          end.setText("");
        }
        case CompressQueue.RUNNING -> {
          text.setText(j.text);
          end.setText(Math.round(j.progress * 100) + "٪");
        }
        case CompressQueue.DONE -> {
          text.setText(size(j.size) + " ← " + size(j.after) + (j.deleted ? " · انحذف القديم" : ""));
          end.setText(ltr("-" + saved(j.size, j.after) + "%"));
        }
        default -> {
          text.setText(j.text);
          end.setText("");
        }
      }
      return row;
    }
  }

  // ---- Deleting the originals ----

  private List<CompressQueue.Job> clearing = new ArrayList<>();

  /** Each copy is opened and decoded once more before its original can go. */
  private void clear(List<CompressQueue.Job> wanted) {
    io.execute(
        () -> {
          ArrayList<CompressQueue.Job> good = new ArrayList<>();
          for (CompressQueue.Job j : wanted) {
            Uri copy = Uri.parse(j.output);
            try (ParcelFileDescriptor fd = getContentResolver().openFileDescriptor(copy, "r")) {
              if (fd == null || fd.getStatSize() != j.after) continue;
              MediaInfo made = MediaInfo.read(this, copy, true);
              long gap = Math.abs(made.duration - j.duration);
              if (gap <= Math.max(250, Math.min(1000, j.duration / 500))) good.add(j);
            } catch (Exception e) {
              Log.w(Compressor.TAG, "copy not usable", e);
            }
          }
          main.post(
              () -> {
                if (destroyed) return;
                if (!foreground) {
                  // Ask when the screen is next in front of someone.
                  asked = false;
                  return;
                }
                if (good.size() < wanted.size())
                  toast("خلّينا " + (wanted.size() - good.size()) + " فيديو لأن نسخته ما انفتحت");
                if (!good.isEmpty()) ask(good);
              });
        });
  }

  private void ask(List<CompressQueue.Job> good) {
    clearing = good;
    if (vault) {
      new AlertDialog.Builder(this)
          .setTitle(good.size() == 1 ? "تحذف القديم؟" : "تحذف " + good.size() + " فيديو قديم؟")
          .setMessage("ما فيه سلة محذوفات للمجلد الآمن، فما تقدر ترجّعها. النسخ المضغوطة تبقى.")
          .setPositiveButton(
              "احذف القديم",
              (d, w) -> {
                for (CompressQueue.Job j : good) {
                  Vault.Entry e = Vault.find(this, j.uri.getLastPathSegment());
                  if (e == null || Vault.delete(this, e)) j.deleted = true;
                }
                cleared();
              })
          .setNegativeButton("إلغاء", (d, w) -> keep())
          .show();
    } else if (Build.VERSION.SDK_INT >= 30) {
      ArrayList<Uri> uris = new ArrayList<>();
      for (CompressQueue.Job j : good) uris.add(j.uri);
      try {
        startIntentSenderForResult(
            MediaStore.createDeleteRequest(getContentResolver(), uris).getIntentSender(),
            DELETE,
            null,
            0,
            0,
            0);
      } catch (Exception e) {
        Log.w(Compressor.TAG, "delete", e);
        toast("تعذّر الحذف، والقديم باقي مكانه");
      }
    } else deleteOneByOne();
  }

  /** Android 10 asks about each video by itself. */
  private void deleteOneByOne() {
    for (CompressQueue.Job j : clearing) {
      if (j.deleted) continue;
      try {
        getContentResolver().delete(j.uri, null, null);
        j.deleted = true;
      } catch (RecoverableSecurityException e) {
        try {
          startIntentSenderForResult(
              e.getUserAction().getActionIntent().getIntentSender(), DELETE_OLD, null, 0, 0, 0);
        } catch (IntentSender.SendIntentException ignored) {
        }
        break;
      } catch (RuntimeException e) {
        break;
      }
    }
    cleared();
  }

  /** They said no, so do not ask again by ourselves; the button stays. */
  private void keep() {
    for (CompressQueue.Job j : clearing) j.options.replace = false;
    CompressQueue.save(this);
  }

  private void cleared() {
    CompressQueue.save(this);
    if (page.equals("queue")) refresh();
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (result != RESULT_OK) {
      keep();
      return;
    }
    if (request == DELETE) {
      for (CompressQueue.Job j : clearing) j.deleted = true;
      cleared();
    } else if (request == DELETE_OLD) deleteOneByOne();
  }

  // ---- Life ----

  @Override
  public void onBackPressed() {
    if (sheet != null) sheet.dismiss();
    else if (page.equals("options") && !direct) showPick();
    else super.onBackPressed();
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    setIntent(intent);
    if (page.isEmpty() || vault != intent.getBooleanExtra("vault", false)) recreate();
    else begin();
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
    main.removeCallbacksAndMessages(null);
    io.shutdown();
    pictures.shutdownNow();
    super.onDestroy();
  }
}
