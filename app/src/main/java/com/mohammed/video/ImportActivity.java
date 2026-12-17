package com.mohammed.video;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.view.*;
import android.widget.*;
import java.io.InputStream;
import java.util.*;
import java.util.concurrent.*;

/** Receives files shared from the gallery: copy, verify, then ask to delete the originals. */
public class ImportActivity extends Activity {
  private static final int DELETE = 30, LOCATION = 31;
  private static final long SPARE = 200L << 20;
  private final ExecutorService io = Executors.newSingleThreadExecutor();
  private final Handler main = new Handler(Looper.getMainLooper());
  private final ArrayList<Uri> originals = new ArrayList<>();
  private ArrayList<Uri> incoming;
  private TextView title, status, open, close;
  private ProgressBar bar;
  private LockArt art;
  private int saved, failed, unknown, withoutLocation;
  private long copied, total, lastUpdate;
  private String firstError;
  private boolean resumed, askWhenResumed, destroyed;

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    build();
    incoming = incoming(getIntent());
    if (state != null
        || (getIntent().getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) {
      finished("انتهت هذه المشاركة", "إذا ما اكتمل النقل، شارك الملفات من الاستديو مرة ثانية.");
      return;
    }
    if (incoming.isEmpty()) {
      finished("ما وصل شيء", "شارك صور أو فيديوهات من الاستديو.");
      return;
    }
    // Without this Android blanks the GPS position in the copy, and the original is then deleted.
    if (checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION)
        == PackageManager.PERMISSION_GRANTED) start();
    else
      requestPermissions(new String[] {Manifest.permission.ACCESS_MEDIA_LOCATION}, LOCATION);
  }

  @Override
  public void onRequestPermissionsResult(int code, String[] names, int[] results) {
    super.onRequestPermissionsResult(code, names, results);
    if (code == LOCATION && bar.getVisibility() != View.VISIBLE && saved + failed == 0) start();
  }

  private ArrayList<Uri> incoming(Intent intent) {
    LinkedHashSet<Uri> found = new LinkedHashSet<>();
    try {
      if (Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction())) {
        ArrayList<Uri> list = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
        if (list != null) found.addAll(list);
      } else if (Intent.ACTION_SEND.equals(intent.getAction())) {
        found.add(intent.getParcelableExtra(Intent.EXTRA_STREAM));
      }
    } catch (RuntimeException ignored) {
    }
    // Only other apps' content: never a file path, and never our own folder.
    found.removeIf(
        u ->
            u == null
                || !ContentResolver.SCHEME_CONTENT.equals(u.getScheme())
                || Vault.AUTHORITY.equals(u.getAuthority()));
    return new ArrayList<>(found);
  }

  private void build() {
    LinearLayout root = Ui.column(this);
    root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
    root.setBackgroundColor(Ui.BG);
    root.setGravity(Gravity.CENTER);
    int pad = Ui.dp(this, 28);
    root.setPadding(pad, pad, pad, pad);
    Ui.insets(root);
    art = new LockArt(this);
    LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(Ui.dp(this, 150), Ui.dp(this, 150));
    ap.bottomMargin = Ui.dp(this, 22);
    root.addView(art, ap);
    title = Ui.text(this, "ينقل للمجلد الآمن…", 24, Ui.TEXT);
    Ui.bold(title);
    title.setGravity(Gravity.CENTER);
    root.addView(title, new LinearLayout.LayoutParams(-1, -2));
    status = Ui.text(this, "", 15, Ui.MUTED);
    status.setGravity(Gravity.CENTER);
    status.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 22));
    root.addView(status, new LinearLayout.LayoutParams(-1, -2));
    bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
    bar.setMax(1000);
    bar.setVisibility(View.INVISIBLE);
    root.addView(bar, new LinearLayout.LayoutParams(-1, Ui.dp(this, 12)));
    open =
        Ui.button(
            this,
            "افتح المجلد الآمن",
            () -> {
              startActivity(
                  new Intent(this, VaultActivity.class)
                      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
              finish();
            });
    close = Ui.button(this, "إغلاق", this::finish);
    for (View b : new View[] {open, close}) {
      LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, Ui.dp(this, 52));
      p.topMargin = Ui.dp(this, 14);
      b.setVisibility(View.GONE);
      root.addView(b, p);
    }
    setContentView(root);
  }

  private void start() {
    bar.setVisibility(View.VISIBLE);
    art.state(LockArt.BUSY);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    Vault.importing = true;
    io.execute(
        () -> {
          try {
            copyAll();
          } finally {
            Vault.importing = false;
          }
          main.post(this::copiedAll);
        });
  }

  private static final class Source {
    String name, mime;
    long size, taken;
  }

  private void copyAll() {
    java.io.File dir = Vault.dir(this);
    ArrayList<Source> sources = new ArrayList<>();
    for (Uri uri : incoming) {
      Source s = describe(uri);
      sources.add(s);
      total += Math.max(0, s.size);
    }
    long free = dir.getUsableSpace();
    if (total + SPARE > free) {
      failed = incoming.size();
      firstError =
          "المساحة ما تكفي. تحتاج "
              + Vault.size(total + SPARE)
              + " والمتوفر "
              + Vault.size(free)
              + ". انقلهم على دفعات أصغر.";
      return;
    }
    for (int i = 0; i < incoming.size() && !destroyed; i++) {
      Uri uri = incoming.get(i);
      Source s = sources.get(i);
      int number = i + 1;
      main.post(() -> status.setText(number + " من " + incoming.size() + "\n" + s.name));
      try {
        if (!s.mime.startsWith("video/") && !s.mime.startsWith("image/"))
          throw new Exception("المجلد يقبل الصور والفيديو بس");
        boolean[] redacted = {false};
        Vault.Entry e;
        try (InputStream in = openOriginal(uri, redacted)) {
          e = Vault.store(dir, in, s.size, s.name, s.mime, s.taken, this::progress);
        }
        saved++;
        if (redacted[0]) withoutLocation++;
        if (e.video() && e.duration == 0) readDuration(e);
        Uri original = mediaUri(uri, s);
        if (original == null) unknown++;
        else originals.add(original);
      } catch (Exception x) {
        failed++;
        if (firstError == null) firstError = x.getMessage();
      }
    }
  }

  private Source describe(Uri uri) {
    Source s = new Source();
    s.mime = getContentResolver().getType(uri);
    if (s.mime == null) s.mime = getIntent().getType() == null ? "" : getIntent().getType();
    try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
      if (c != null && c.moveToFirst()) {
        int name = c.getColumnIndex(OpenableColumns.DISPLAY_NAME),
            size = c.getColumnIndex(OpenableColumns.SIZE),
            taken = c.getColumnIndex(MediaStore.MediaColumns.DATE_TAKEN);
        if (name >= 0) s.name = c.getString(name);
        if (size >= 0 && !c.isNull(size)) s.size = c.getLong(size);
        if (taken >= 0) s.taken = c.getLong(taken);
      }
    } catch (RuntimeException ignored) {
    }
    if (s.name == null || s.name.trim().isEmpty())
      s.name = s.mime.startsWith("image/") ? "صورة" : "فيديو";
    return s;
  }

  private static boolean mediaStore(Uri uri) {
    return MediaStore.AUTHORITY.equals(uri.getAuthority());
  }

  private InputStream openOriginal(Uri uri, boolean[] redacted) throws Exception {
    if (mediaStore(uri)) {
      try {
        return open(MediaStore.setRequireOriginal(uri));
      } catch (Exception e) {
        // Some senders' grants refuse this form; with the permission a plain read is also complete.
        android.util.Log.w("Vault", "original refused: " + uri, e);
        redacted[0] =
            checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION)
                != PackageManager.PERMISSION_GRANTED;
      }
    }
    return open(uri);
  }

  private InputStream open(Uri uri) throws Exception {
    Bundle options = new Bundle();
    // Ask for the recorded file itself, never a converted copy of it.
    if (Build.VERSION.SDK_INT >= 31)
      options.putBoolean(MediaStore.EXTRA_ACCEPT_ORIGINAL_MEDIA_FORMAT, true);
    android.content.res.AssetFileDescriptor fd =
        getContentResolver().openTypedAssetFileDescriptor(uri, "*/*", options);
    if (fd == null) throw new java.io.IOException("تعذّر فتح الملف");
    return fd.createInputStream();
  }

  private void readDuration(Vault.Entry e) {
    try {
      android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
      try {
        r.setDataSource(e.file.getPath());
        Vault.setDuration(
            e,
            MediaInfo.number(
                r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)));
      } finally {
        r.release();
      }
    } catch (Exception ignored) {
    }
  }

  /** The delete dialog needs a gallery item, so find which one this shared file is. */
  private Uri mediaUri(Uri uri, Source s) {
    Uri table =
        s.mime.startsWith("video/")
            ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
    if (mediaStore(uri)) {
      List<String> path = uri.getPathSegments();
      if (path.size() >= 3 && !"picker".equals(path.get(0)) && !path.get(0).startsWith("picker_"))
        try {
          return ContentUris.withAppendedId(table, Long.parseLong(path.get(path.size() - 1)));
        } catch (NumberFormatException ignored) {
        }
    }
    if (s.size <= 0) return null;
    try (Cursor c =
        getContentResolver()
            .query(
                table,
                new String[] {"_id"},
                "_display_name = ? AND _size = ?",
                new String[] {s.name, String.valueOf(s.size)},
                null)) {
      // Anything but exactly one match could be somebody else's file: leave it to the user.
      if (c != null && c.getCount() == 1 && c.moveToFirst())
        return ContentUris.withAppendedId(table, c.getLong(0));
    } catch (RuntimeException ignored) {
    }
    return null;
  }

  private void progress(long bytes) {
    copied += bytes;
    long now = SystemClock.uptimeMillis();
    if (now - lastUpdate < 100) return;
    lastUpdate = now;
    int value = total <= 0 ? 0 : (int) Math.min(1000, copied * 1000 / total);
    main.post(
        () -> {
          bar.setProgress(value);
          art.progress(value / 1000f);
        });
  }

  private void copiedAll() {
    if (destroyed) return;
    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    bar.setProgress(1000);
    art.progress(1);
    if (originals.isEmpty()) {
      summary(false);
    } else if (resumed) askDelete();
    else askWhenResumed = true;
  }

  private void askDelete() {
    askWhenResumed = false;
    title.setText("النسخ سليمة ✓");
    status.setText("وافق على حذف الأصل عشان يختفي من الاستديو");
    if (withoutLocation == 0) {
      requestDelete();
      return;
    }
    new AlertDialog.Builder(this)
        .setTitle("موقع التصوير")
        .setMessage(
            "ما عند التطبيق إذن موقع التصوير، فلو كان محفوظ داخل الملف ما انتقل مع النسخة. باقي الملف سليم. نحذف الأصل؟")
        .setPositiveButton("احذف الأصل", (d, w) -> requestDelete())
        .setNegativeButton("خلّ الأصل", (d, w) -> summary(false))
        .setCancelable(false)
        .show();
  }

  private void requestDelete() {
    if (Build.VERSION.SDK_INT < 30) {
      unknown += originals.size();
      originals.clear();
      summary(false);
      return;
    }
    try {
      PendingIntent consent = MediaStore.createDeleteRequest(getContentResolver(), originals);
      startIntentSenderForResult(consent.getIntentSender(), DELETE, null, 0, 0, 0);
    } catch (Exception e) {
      summary(false);
    }
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (request == DELETE) summary(result == RESULT_OK);
  }

  private void summary(boolean deleted) {
    ArrayList<String> lines = new ArrayList<>();
    if (saved > 0) lines.add("انحفظ في المجلد الآمن: " + saved);
    if (failed > 0)
      lines.add("ما انتقل: " + failed + (firstError == null ? "" : "\n" + firstError));
    if (saved > 0 && !deleted) lines.add("الأصل باقي في الاستديو. احذفه من هناك إذا تبيه يختفي.");
    else if (unknown > 0)
      lines.add("باقي " + unknown + " في الاستديو ما قدرنا نحذفه. احذفه من هناك.");
    finished(
        saved == 0
            ? "ما انتقل شيء"
            : failed > 0 ? "انتقل جزء من الملفات" : deleted ? "تم النقل" : "انحفظت نسخة",
        String.join("\n\n", lines));
  }

  private void finished(String heading, String details) {
    title.setText(heading);
    status.setText(details);
    art.state(saved > 0 ? LockArt.DONE : LockArt.LOCKED);
    bar.setVisibility(View.GONE);
    int delay = 0;
    for (View b : new View[] {title, status, open, close}) {
      b.setVisibility(View.VISIBLE);
      b.setAlpha(0);
      b.setTranslationY(Ui.dp(this, 18));
      b.animate().alpha(1).translationY(0).setStartDelay(delay += 60).setDuration(260);
    }
  }

  @Override
  public void onBackPressed() {
    // Leaving mid-copy would waste the copy; the originals are untouched either way.
    if (Vault.importing) Toast.makeText(this, "انتظر يخلص النقل", Toast.LENGTH_SHORT).show();
    else super.onBackPressed();
  }

  @Override
  protected void onResume() {
    super.onResume();
    resumed = true;
    if (askWhenResumed) askDelete();
  }

  @Override
  protected void onPause() {
    resumed = false;
    super.onPause();
  }

  @Override
  protected void onDestroy() {
    destroyed = true;
    main.removeCallbacksAndMessages(null);
    io.shutdown();
    super.onDestroy();
  }
}
