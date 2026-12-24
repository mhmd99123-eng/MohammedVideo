package com.mohammed.video;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.text.*;
import android.util.*;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;

public class MainActivity extends Activity {
  final ArrayList<Item> all = new ArrayList<>(), shown = new ArrayList<>();
  final Handler main = new Handler(Looper.getMainLooper());
  final ExecutorService scanner = Executors.newSingleThreadExecutor();
  final ThreadPoolExecutor thumbs =
      new ThreadPoolExecutor(
          2,
          2,
          15,
          TimeUnit.SECONDS,
          new LinkedBlockingQueue<Runnable>(48),
          new ThreadPoolExecutor.DiscardOldestPolicy());
  final LruCache<String, Bitmap> cache =
      new LruCache<String, Bitmap>((int) Math.min(96L << 20, Runtime.getRuntime().maxMemory() / 5)) {
        protected int sizeOf(String k, Bitmap b) {
          return b.getAllocationByteCount();
        }
      };
  GridView grid;
  TextView count, state, permission, sort;
  EditText search;
  Adapter adapter;
  int sortMode = 0, generation = 0, columns = 2;
  float pinch = 1;
  TextView resumeCard, move, compress, refresh;
  LinearLayout moveBar;
  FrameLayout screen;
  Sheet sheet;
  final LinkedHashSet<Uri> picked = new LinkedHashSet<>();
  boolean destroyed = false, loading = false;
  String query = "";
  final ContentObserver observer =
      new ContentObserver(main) {
        public void onChange(boolean self) {
          main.removeCallbacks(reload);
          main.postDelayed(reload, 500);
        }
      };
  final Runnable reload = () -> load();

  static class Item {
    Uri uri;
    String name;
    long duration, date;

    Item(Uri u, String n, long d, long t) {
      uri = u;
      name = n;
      duration = d;
      date = t;
    }
  }

  @Override
  public void onCreate(Bundle b) {
    super.onCreate(b);
    setContentView(build());
    getContentResolver()
        .registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, observer);
    showLastCrash();
  }

  void showLastCrash() {
    java.io.File file = App.crashFile(this);
    if (!file.exists()) return;
    String report;
    try {
      report = new String(java.nio.file.Files.readAllBytes(file.toPath()));
    } catch (Exception e) {
      report = "";
    }
    file.delete();
    if (report.isEmpty()) return;
    String text = report.length() > 4000 ? report.substring(0, 4000) : report;
    new AlertDialog.Builder(this)
        .setTitle("التطبيق توقف آخر مرة")
        .setMessage("انسخ التقرير وأرسله عشان نصلح السبب.\n\n" + text)
        .setPositiveButton(
            "نسخ التقرير",
            (d, w) ->
                ((android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE))
                    .setPrimaryClip(ClipData.newPlainText("crash", text)))
        .setNegativeButton("إغلاق", null)
        .show();
  }

  View build() {
    LinearLayout root = Ui.column(this);
    root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
    root.setBackgroundColor(Ui.BG);
    root.setPadding(Ui.dp(this, 18), Ui.dp(this, 16), Ui.dp(this, 18), 0);
    TextView brand = Ui.text(this, "مكتبتك الشخصية", 13, Ui.ACCENT);
    root.addView(brand);
    LinearLayout heading = Ui.row(this);
    TextView title = Ui.text(this, "فيديوهاتك", 34, Ui.TEXT);
    Ui.bold(title);
    heading.addView(title, new LinearLayout.LayoutParams(0, Ui.dp(this, 66), 1));
    refresh = Ui.button(this, "↻", () -> {});
    refresh.setOnClickListener(
        v -> {
          refresh.setRotation(0);
          refresh.animate().rotation(360).setDuration(600);
          load();
        });
    heading.addView(refresh);
    root.addView(heading);
    count = Ui.text(this, "جميع فيديوهات الجوال · بدون مجلدات", 13, Ui.MUTED);
    root.addView(count);
    search = new EditText(this);
    search.setSingleLine();
    search.setTextSize(15);
    search.setTextColor(Ui.TEXT);
    search.setHintTextColor(Ui.MUTED);
    search.setHint("ابحث باسم الفيديو");
    search.setCompoundDrawablePadding(Ui.dp(this, 8));
    search.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
    search.setBackground(Ui.shape(Ui.CARD, Ui.dp(this, 18)));
    LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 52));
    sp.setMargins(0, Ui.dp(this, 20), 0, Ui.dp(this, 12));
    root.addView(search, sp);
    search.addTextChangedListener(
        new TextWatcher() {
          public void beforeTextChanged(CharSequence s, int st, int c, int a) {}

          public void onTextChanged(CharSequence s, int st, int before, int c) {
            query = s.toString();
            filter();
          }

          public void afterTextChanged(Editable e) {}
        });
    LinearLayout options = Ui.row(this);
    sort =
        Ui.button(
            this,
            "الأحدث أولًا ▾",
            () -> {
              String[] names = {"الأحدث أولًا", "الأقدم أولًا", "الاسم", "الأطول أولًا"};
              sheet = new Sheet(this, "ترتيب الفيديوهات", () -> sheet = null);
              for (int i = 0; i < names.length; i++) {
                int w = i;
                sheet.row(
                    "sort",
                    names[i],
                    i == sortMode ? "✓" : null,
                    () -> {
                      sortMode = w;
                      sort.setText(names[w] + " ▾");
                      filter();
                      showColumns();
                    });
              }
              sheet.show(screen);
            });
    options.addView(sort);
    LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(-2, -2);
    vp.setMarginStart(Ui.dp(this, 10));
    options.addView(
        Ui.button(
            this,
            "المجلد الآمن",
            () -> startActivity(new Intent(this, VaultActivity.class))),
        vp);
    options.addView(
        Ui.button(this, "الضغط", () -> startActivity(CompressActivity.queue(this, false))),
        new LinearLayout.LayoutParams(vp));
    root.addView(options);
    resumeCard =
        Ui.button(
            this,
            "",
            () -> {
              String last = getSharedPreferences("playback", 0).getString("lastUri", "");
              for (Item it : all)
                if (it.uri.toString().equals(last)) {
                  queue();
                  startActivity(
                      player(it, resumeCard).putExtra("resume", true), Ui.growFrom(resumeCard));
                  break;
                }
            });
    resumeCard.setVisibility(View.GONE);
    LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 58));
    rp.setMargins(0, Ui.dp(this, 12), 0, 0);
    root.addView(resumeCard, rp);
    permission = Ui.text(this, "", 13, Ui.ACCENT);
    permission.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 6));
    permission.setOnClickListener(v -> requestAccess());
    root.addView(permission);
    FrameLayout content = new FrameLayout(this);
    root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
    grid = new GridView(this);
    grid.setNumColumns(columns);
    ScaleGestureDetector pinchDetector =
        new ScaleGestureDetector(
            this,
            new ScaleGestureDetector.SimpleOnScaleGestureListener() {
              public boolean onScale(ScaleGestureDetector detector) {
                pinch *= detector.getScaleFactor();
                if (pinch > 1.22f && columns > 2) {
                  columns--;
                  pinch = 1;
                  showColumns();
                } else if (pinch < .8f && columns < 4) {
                  columns++;
                  pinch = 1;
                  showColumns();
                }
                return true;
              }

              public boolean onScaleBegin(ScaleGestureDetector d) {
                pinch = 1;
                return true;
              }
            });
    grid.setOnTouchListener(
        (v, e) -> {
          pinchDetector.onTouchEvent(e);
          return e.getPointerCount() > 1;
        });
    grid.setHorizontalSpacing(Ui.dp(this, 10));
    grid.setVerticalSpacing(Ui.dp(this, 14));
    grid.setClipToPadding(false);
    grid.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 20));
    grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
    grid.setSelector(android.R.color.transparent);
    adapter = new Adapter();
    grid.setAdapter(adapter);
    grid.setOnItemClickListener(
        (p, v, pos, id) -> {
          Item it = shown.get(pos);
          if (!picked.isEmpty()) {
            pick(it);
            return;
          }
          queue();
          ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
              .hideSoftInputFromWindow(search.getWindowToken(), 0);
          startActivity(
              player(it, ((ViewGroup) v).getChildAt(0)),
              Ui.growFrom(((ViewGroup) v).getChildAt(0)));
        });
    grid.setOnItemLongClickListener(
        (p, v, pos, id) -> {
          pick(shown.get(pos));
          return true;
        });
    content.addView(grid, new FrameLayout.LayoutParams(-1, -1));
    state = Ui.text(this, "", 16, Ui.MUTED);
    state.setGravity(Gravity.CENTER);
    state.setPadding(20, 20, 20, 20);
    content.addView(state, new FrameLayout.LayoutParams(-1, -1));
    moveBar = Ui.row(this);
    moveBar.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8));
    moveBar.setBackground(Ui.shape(0xfa1b1f27, Ui.dp(this, 24)));
    moveBar.setVisibility(View.GONE);
    move = Ui.button(this, "", this::movePicked);
    move.setBackground(Ui.shape(Ui.ACCENT, Ui.dp(this, 18)));
    move.setTextColor(Color.WHITE);
    moveBar.addView(move, new LinearLayout.LayoutParams(0, Ui.dp(this, 50), 1));
    LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, Ui.dp(this, 50));
    cp.setMarginStart(Ui.dp(this, 8));
    compress = Ui.button(this, "ضغط", this::compressPicked);
    moveBar.addView(compress, new LinearLayout.LayoutParams(cp));
    moveBar.addView(Ui.button(this, "إلغاء", this::onBackPressed), cp);
    FrameLayout.LayoutParams mp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
    mp.bottomMargin = Ui.dp(this, 14);
    content.addView(moveBar, mp);
    screen = new FrameLayout(this);
    screen.addView(root, new FrameLayout.LayoutParams(-1, -1));
    // The header arrives from the top down, just ahead of the tiles.
    for (int i = 0; i < root.getChildCount() - 1; i++) {
      View part = root.getChildAt(i);
      part.setAlpha(0);
      part.setTranslationY(-Ui.dp(this, 14));
      part.animate()
          .alpha(1)
          .translationY(0)
          .setStartDelay(i * 40L)
          .setDuration(300)
          .setInterpolator(new android.view.animation.DecelerateInterpolator(2));
    }
    return screen;
  }

  Intent player(Item it, View from) {
    Intent open =
        new Intent(this, PlayerActivity.class).setData(it.uri).putExtra("name", it.name);
    open.setSourceBounds(Ui.bounds(from));
    return open;
  }

  void queue() {
    ArrayList<PlayQueue.Item> list = new ArrayList<>();
    for (Item i : shown) list.add(new PlayQueue.Item(i.uri, i.name));
    PlayQueue.set(list);
  }

  void pick(Item it) {
    if (!picked.remove(it.uri)) picked.add(it.uri);
    showPicked();
    adapter.notifyDataSetChanged();
  }

  void showPicked() {
    boolean on = !picked.isEmpty();
    move.setText("للمجلد الآمن (" + picked.size() + ")");
    if (on == (moveBar.getVisibility() == View.VISIBLE)) return;
    if (on) {
      moveBar.setVisibility(View.VISIBLE);
      moveBar.setAlpha(0);
      moveBar.setTranslationY(Ui.dp(this, 70));
      moveBar
          .animate()
          .alpha(1)
          .translationY(0)
          .setDuration(340)
          .setInterpolator(new android.view.animation.OvershootInterpolator(1.3f))
          .withEndAction(null);
    } else
      moveBar
          .animate()
          .alpha(0)
          .translationY(Ui.dp(this, 70))
          .setDuration(180)
          .setInterpolator(new android.view.animation.AccelerateInterpolator())
          .withEndAction(() -> moveBar.setVisibility(View.GONE));
  }

  void compressPicked() {
    if (picked.isEmpty()) return;
    startActivity(CompressActivity.open(this, picked, false));
    picked.clear();
    showPicked();
    adapter.notifyDataSetChanged();
  }

  void movePicked() {
    ArrayList<Uri> list = new ArrayList<>(picked);
    if (list.isEmpty()) return;
    picked.clear();
    showPicked();
    adapter.notifyDataSetChanged();
    startActivity(
        new Intent(this, ImportActivity.class)
            .setAction(Intent.ACTION_SEND_MULTIPLE)
            .setType("video/*")
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, list));
  }

  @Override
  public void onBackPressed() {
    if (sheet != null) sheet.dismiss();
    else if (!picked.isEmpty()) {
      picked.clear();
      showPicked();
      adapter.notifyDataSetChanged();
    } else super.onBackPressed();
  }

  void showColumns() {
    grid.setNumColumns(columns);
    grid.invalidateViews();
    grid.animate().cancel();
    grid.setAlpha(.35f);
    grid.setScaleX(.97f);
    grid.setScaleY(.97f);
    grid.animate().alpha(1).scaleX(1).scaleY(1).setDuration(240);
  }

  boolean full() {
    return checkSelfPermission(
            Build.VERSION.SDK_INT >= 33
                ? Manifest.permission.READ_MEDIA_VIDEO
                : Manifest.permission.READ_EXTERNAL_STORAGE)
        == PackageManager.PERMISSION_GRANTED;
  }

  boolean partial() {
    return Build.VERSION.SDK_INT >= 34
        && checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            == PackageManager.PERMISSION_GRANTED;
  }

  void requestAccess() {
    String mainPermission =
        Build.VERSION.SDK_INT >= 33
            ? Manifest.permission.READ_MEDIA_VIDEO
            : Manifest.permission.READ_EXTERNAL_STORAGE;
    if (!full()
        && !partial()
        && getPreferences(0).getBoolean("asked", false)
        && !shouldShowRequestPermissionRationale(mainPermission)) {
      new AlertDialog.Builder(this)
          .setTitle("السماح بعرض الفيديوهات")
          .setMessage("افتح إعدادات التطبيق ثم الأذونات، واسمح بالوصول للفيديوهات.")
          .setPositiveButton(
              "الإعدادات",
              (d, w) ->
                  startActivity(
                      new Intent(
                          android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                          Uri.parse("package:" + getPackageName()))))
          .setNegativeButton("لاحقًا", null)
          .show();
      return;
    }
    getPreferences(0).edit().putBoolean("asked", true).apply();
    if (Build.VERSION.SDK_INT >= 34)
      requestPermissions(
          new String[] {
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
          },
          7);
    else
      requestPermissions(
          new String[] {
            Build.VERSION.SDK_INT >= 33
                ? Manifest.permission.READ_MEDIA_VIDEO
                : Manifest.permission.READ_EXTERNAL_STORAGE
          },
          7);
  }

  @Override
  public void onRequestPermissionsResult(int r, String[] p, int[] g) {
    super.onRequestPermissionsResult(r, p, g);
    load();
  }

  @Override
  protected void onResume() {
    super.onResume();
    load();
  }

  void load() {
    if (destroyed) return;
    int token = ++generation;
    if (!full() && !partial()) {
      all.clear();
      filter();
      state.setText("اسمح بالوصول لعرض فيديوهاتك\nاضغط هنا لمنح الصلاحية");
      state.setOnClickListener(v -> requestAccess());
      permission.setText("صلاحية الفيديوهات مطلوبة · اضغط للسماح");
      return;
    }
    permission.setText(full() ? "" : "وصول لفيديوهات محددة · اضغط لتغيير الاختيار");
    loading = true;
    state.setOnClickListener(null);
    if (all.isEmpty()) {
      state.setVisibility(View.VISIBLE);
      state.setText("جارٍ قراءة الفيديوهات…");
    }
    scanner.execute(
        () -> {
          ArrayList<Item> found = new ArrayList<>();
          String error = null;
          try (Cursor c =
              getContentResolver()
                  .query(
                      MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                      new String[] {"_id", "_display_name", "duration", "date_added"},
                      "is_pending = 0",
                      null,
                      "date_added DESC")) {
            if (c != null)
              while (c.moveToNext()) {
                found.add(
                    new Item(
                        ContentUris.withAppendedId(
                            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(0)),
                        c.isNull(1) ? "فيديو" : c.getString(1),
                        c.getLong(2),
                        c.getLong(3)));
              }
          } catch (Exception e) {
            error = "تعذرت قراءة الفيديوهات. حدّث القائمة أو راجع الصلاحية.";
          }
          final String err = error;
          main.post(
              () -> {
                if (destroyed || token != generation) return;
                loading = false;
                all.clear();
                all.addAll(found);
                HashSet<Uri> present = new HashSet<>();
                for (Item i : found) present.add(i.uri);
                picked.retainAll(present);
                showPicked();
                filter();
                if (err != null) {
                  state.setVisibility(View.VISIBLE);
                  state.setText(err);
                }
              });
        });
  }

  void filter() {
    if (adapter == null) return;
    shown.clear();
    String q = query.trim().toLowerCase(Locale.ROOT);
    for (Item i : all) if (i.name.toLowerCase(Locale.ROOT).contains(q)) shown.add(i);
    Comparator<Item> cmp =
        sortMode == 2
            ? (a, b) -> a.name.compareToIgnoreCase(b.name)
            : sortMode == 3
                ? (a, b) -> Long.compare(b.duration, a.duration)
                : sortMode == 1
                    ? (a, b) -> Long.compare(a.date, b.date)
                    : (a, b) -> Long.compare(b.date, a.date);
    Collections.sort(shown, cmp);
    adapter.notifyDataSetChanged();
    if (resumeCard != null) {
      String last = getSharedPreferences("playback", 0).getString("lastUri", "");
      resumeCard.setVisibility(View.GONE);
      for (Item it : all)
        if (it.uri.toString().equals(last)) {
          long pos = getSharedPreferences("playback", 0).getInt(last, 0);
          if (pos > 0 && pos < it.duration - 2000) {
            resumeCard.setText("كمّل المشاهدة · " + Ui.time(pos) + "\n" + it.name);
            resumeCard.setSingleLine(false);
            resumeCard.setMaxLines(2);
            resumeCard.setVisibility(View.VISIBLE);
          }
          break;
        }
    }
    count.setText(
        all.size() + " فيديو على جهازك" + (q.isEmpty() ? "" : " · " + shown.size() + " نتيجة"));
    state.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);
    state.setText(
        loading
            ? "جارٍ قراءة الفيديوهات…"
            : q.isEmpty() ? "لا توجد فيديوهات متاحة للعرض" : "ما لقينا فيديو بهذا الاسم");
  }

  class Adapter extends BaseAdapter {
    public int getCount() {
      return shown.size();
    }

    public Object getItem(int p) {
      return shown.get(p);
    }

    public long getItemId(int p) {
      return shown.get(p).uri.hashCode();
    }

    public View getView(int p, View convert, android.view.ViewGroup parent) {
      Holder h;
      if (convert == null) {
        h = new Holder();
        LinearLayout tile = Ui.column(MainActivity.this);
        FrameLayout frame = new FrameLayout(MainActivity.this);
        frame.setBackground(Ui.shape(Ui.CARD, Ui.dp(MainActivity.this, 16)));
        frame.setClipToOutline(true);
        h.image = new ImageView(MainActivity.this);
        h.image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        frame.addView(h.image, new FrameLayout.LayoutParams(-1, -1));
        h.duration = Ui.text(MainActivity.this, "", 11, Color.WHITE);
        h.duration.setPadding(10, 4, 10, 4);
        h.duration.setBackground(Ui.shape(0xc0000000, 10));
        FrameLayout.LayoutParams dp =
            new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.RIGHT);
        dp.setMargins(8, 8, 8, 8);
        frame.addView(h.duration, dp);
        int width =
            (getResources().getDisplayMetrics().widthPixels - Ui.dp(MainActivity.this, 46)) / 2;
        tile.addView(frame, new LinearLayout.LayoutParams(-1, (int) (width * 1.02)));
        h.name = Ui.text(MainActivity.this, "", 12, Ui.TEXT);
        h.name.setSingleLine();
        h.name.setEllipsize(TextUtils.TruncateAt.END);
        h.name.setPadding(2, Ui.dp(MainActivity.this, 7), 2, 0);
        tile.addView(h.name);
        tile.setTag(h);
        h.watched = new Ui.Watched(MainActivity.this);
        h.watched.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        frame.addView(
            h.watched,
            new FrameLayout.LayoutParams(-1, Ui.dp(MainActivity.this, 3), Gravity.BOTTOM));
        h.check = Ui.text(MainActivity.this, "✓", 26, Color.WHITE);
        h.check.setGravity(Gravity.CENTER);
        h.check.setBackgroundColor(0x993d8bff);
        h.check.setVisibility(View.GONE);
        frame.addView(h.check, new FrameLayout.LayoutParams(-1, -1));
        Ui.pressEffect(tile);
        Ui.enter(tile, p);
        convert = tile;
      } else h = (Holder) convert.getTag();
      LinearLayout tile = (LinearLayout) convert;
      View frame = tile.getChildAt(0);
      int tileWidth =
          (getResources().getDisplayMetrics().widthPixels
                  - Ui.dp(MainActivity.this, 36 + (columns - 1) * 10))
              / columns;
      // Only when it changes: new params on every bind made scrolling stutter.
      if (frame.getLayoutParams().height != (int) (tileWidth * 1.02))
        frame.setLayoutParams(new LinearLayout.LayoutParams(-1, (int) (tileWidth * 1.02)));
      Item it = shown.get(p);
      h.name.setText(it.name);
      h.duration.setText(Ui.time(it.duration));
      boolean on = picked.contains(it.uri);
      if (on && h.check.getVisibility() != View.VISIBLE && it.uri.equals(h.check.getTag()))
        Ui.pop(h.check);
      h.check.setTag(it.uri);
      h.check.setVisibility(on ? View.VISIBLE : View.GONE);
      h.image.setContentDescription(it.name);
      String key = it.uri.toString();
      h.image.setTag(key);
      h.watched.set(getSharedPreferences("playback", 0).getInt(key, 0), it.duration);
      Bitmap b = cache.get(key);
      h.image.animate().cancel();
      h.image.setAlpha(1f);
      h.image.setImageBitmap(b);
      Ui.waiting(frame, b == null);
      if (b == null) {
        ImageView target = h.image;
        thumbs.execute(
            () -> {
              Bitmap thumb = null;
              try {
                thumb = getContentResolver().loadThumbnail(it.uri, new Size(360, 360), null);
              } catch (Exception ignored) {
              }
              if (thumb != null) {
                cache.put(key, thumb);
                Bitmap result = thumb;
                main.post(
                    () -> {
                      if (destroyed || !key.equals(target.getTag())) return;
                      Ui.waiting(frame, false);
                      Ui.fadeIn(target, result);
                    });
              }
            });
      }
      return convert;
    }
  }

  static class Holder {
    ImageView image;
    TextView name, duration, check;
    Ui.Watched watched;
  }

  @Override
  protected void onDestroy() {
    destroyed = true;
    generation++;
    getContentResolver().unregisterContentObserver(observer);
    main.removeCallbacksAndMessages(null);
    scanner.shutdownNow();
    thumbs.shutdownNow();
    cache.evictAll();
    super.onDestroy();
  }
}
