package com.mohammed.video;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.media.ThumbnailUtils;
import android.net.Uri;
import android.os.*;
import android.text.TextUtils;
import android.util.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;

/** The private folder screen: opens with the fingerprint or screen lock. */
public class VaultActivity extends Activity {
  private static final String DRIVE = "com.google.android.apps.docs";
  private final Handler main = new Handler(Looper.getMainLooper());
  private final ExecutorService io = Executors.newSingleThreadExecutor();
  private final ExecutorService thumbs = Executors.newFixedThreadPool(2);
  private final LruCache<String, Bitmap> cache =
      new LruCache<String, Bitmap>(24 * 1024 * 1024) {
        protected int sizeOf(String k, Bitmap b) {
          return b.getAllocationByteCount();
        }
      };
  private final ArrayList<Vault.Entry> items = new ArrayList<>();
  private final LinkedHashSet<String> picked = new LinkedHashSet<>();
  private final Adapter adapter = new Adapter();
  private LinearLayout content, lockScreen, actions;
  private TextView count, empty, compressing, lockText;
  private boolean asking, autoAsk = true, destroyed, working, revealing;
  private CancellationSignal prompt;
  private LockArt lock;

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    hideFromRecents(this);
    FrameLayout root = new FrameLayout(this);
    root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
    root.setBackgroundColor(Ui.BG);
    Ui.insets(root);
    root.addView(buildContent(), new FrameLayout.LayoutParams(-1, -1));
    root.addView(buildLock(), new FrameLayout.LayoutParams(-1, -1));
    setContentView(root);
    show();
  }

  /** Keeps the folder's contents out of the recent apps screen. */
  static void hideFromRecents(Activity a) {
    if (Build.VERSION.SDK_INT >= 33) a.setRecentsScreenshotEnabled(false);
    else a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
  }

  private View buildLock() {
    lockScreen = Ui.column(this);
    lockScreen.setGravity(Gravity.CENTER);
    int pad = Ui.dp(this, 28);
    lockScreen.setPadding(pad, pad, pad, pad);
    lock = new LockArt(this);
    LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(Ui.dp(this, 150), Ui.dp(this, 150));
    ap.bottomMargin = Ui.dp(this, 22);
    lockScreen.addView(lock, ap);
    TextView title = Ui.text(this, "المجلد الآمن مقفل", 24, Ui.TEXT);
    Ui.bold(title);
    title.setGravity(Gravity.CENTER);
    lockScreen.addView(title, new LinearLayout.LayoutParams(-1, -2));
    lockText = Ui.text(this, "", 15, Ui.MUTED);
    lockText.setGravity(Gravity.CENTER);
    lockText.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 22));
    lockScreen.addView(lockText, new LinearLayout.LayoutParams(-1, -2));
    lockScreen.addView(
        Ui.button(this, "افتح بالبصمة أو رمز الجوال", this::authenticate),
        new LinearLayout.LayoutParams(-1, Ui.dp(this, 52)));
    return lockScreen;
  }

  private View buildContent() {
    content = Ui.column(this);
    content.setPadding(Ui.dp(this, 18), Ui.dp(this, 16), Ui.dp(this, 18), 0);
    LinearLayout heading = Ui.row(this);
    TextView title = Ui.text(this, "المجلد الآمن", 30, Ui.TEXT);
    Ui.bold(title);
    heading.addView(title, new LinearLayout.LayoutParams(0, Ui.dp(this, 62), 1));
    compressing =
        Ui.button(this, "الضغط", () -> startActivity(CompressActivity.queue(this, true)));
    LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-2, -2);
    hp.setMarginEnd(Ui.dp(this, 8));
    heading.addView(compressing, hp);
    heading.addView(Ui.button(this, "رجوع", this::finish));
    content.addView(heading);
    count = Ui.text(this, "", 13, Ui.MUTED);
    content.addView(count);

    FrameLayout body = new FrameLayout(this);
    GridView grid = new GridView(this);
    grid.setNumColumns(2);
    grid.setHorizontalSpacing(Ui.dp(this, 10));
    grid.setVerticalSpacing(Ui.dp(this, 14));
    grid.setClipToPadding(false);
    grid.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 20));
    grid.setSelector(android.R.color.transparent);
    grid.setAdapter(adapter);
    grid.setOnItemClickListener(
        (p, v, pos, id) -> {
          if (picked.isEmpty()) open(items.get(pos), ((ViewGroup) v).getChildAt(0));
          else toggle(items.get(pos));
        });
    grid.setOnItemLongClickListener(
        (p, v, pos, id) -> {
          toggle(items.get(pos));
          return true;
        });
    body.addView(grid, new FrameLayout.LayoutParams(-1, -1));
    empty =
        Ui.text(
            this,
            "المجلد فاضي\n\nافتح الاستديو، حدد الملفات،\nثم مشاركة ← مشغّل محمد",
            16,
            Ui.MUTED);
    empty.setGravity(Gravity.CENTER);
    body.addView(empty, new FrameLayout.LayoutParams(-1, -1));
    content.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));

    actions = Ui.column(this);
    actions.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 12));
    LinearLayout first = Ui.row(this), second = Ui.row(this);
    action(first, "ارفع على Drive", () -> share(true));
    action(first, "مشاركة", () -> share(false));
    action(first, "ضغط", this::compress);
    action(second, "رجّعه للاستديو", this::confirmRestore);
    action(second, "حذف", this::confirmDelete);
    action(second, "الكل", this::pickAll);
    actions.addView(first);
    actions.addView(second);
    content.addView(actions);
    return content;
  }

  private void action(LinearLayout row, String label, Runnable run) {
    TextView b =
        Ui.button(
            this,
            label,
            () -> {
              if (!working) run.run();
            });
    b.setSingleLine();
    b.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 6), 0);
    LinearLayout.LayoutParams p =
        new LinearLayout.LayoutParams(0, Ui.dp(this, 50), label.length() > 8 ? 1.6f : 1);
    p.setMargins(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
    row.addView(b, p);
  }

  // ---- Lock ----

  private void show() {
    if (revealing) return;
    if (!Vault.unlocked) lock.state(LockArt.LOCKED);
    boolean open = Vault.unlocked;
    content.setVisibility(open ? View.VISIBLE : View.GONE);
    lockScreen.setVisibility(open ? View.GONE : View.VISIBLE);
    if (open) load();
    else {
      picked.clear();
      items.clear();
      adapter.notifyDataSetChanged();
    }
  }

  /** The padlock swings open, then the files rise into view. */
  private void reveal() {
    if (lockScreen.getVisibility() != View.VISIBLE) {
      show();
      return;
    }
    revealing = true;
    lock.state(LockArt.OPEN);
    lockScreen
        .animate()
        .alpha(0)
        .scaleX(1.12f)
        .scaleY(1.12f)
        .setStartDelay(360)
        .setDuration(200)
        .withEndAction(
            () -> {
              revealing = false;
              lockScreen.setAlpha(1);
              lockScreen.setScaleX(1);
              lockScreen.setScaleY(1);
              show();
              if (!Vault.unlocked) return;
              content.setAlpha(0);
              content.setTranslationY(Ui.dp(this, 40));
              content
                  .animate()
                  .alpha(1)
                  .translationY(0)
                  .setDuration(320)
                  .setInterpolator(new android.view.animation.DecelerateInterpolator(2));
            });
  }

  private void authenticate() {
    if (asking) return;
    if (!getSystemService(KeyguardManager.class).isDeviceSecure()) {
      lockText.setText("حط رمز قفل أو بصمة للجوال من الإعدادات أول، عشان يكون المجلد محمي فعلًا.");
      return;
    }
    lockText.setText("");
    BiometricPrompt.Builder b =
        new BiometricPrompt.Builder(this).setTitle("المجلد الآمن").setSubtitle("أكّد إنه أنت");
    if (Build.VERSION.SDK_INT >= 30)
      b.setAllowedAuthenticators(
          BiometricManager.Authenticators.BIOMETRIC_STRONG
              | BiometricManager.Authenticators.DEVICE_CREDENTIAL);
    else b.setDeviceCredentialAllowed(true);
    asking = true;
    prompt = new CancellationSignal();
    b.build()
        .authenticate(
            prompt,
            getMainExecutor(),
            new BiometricPrompt.AuthenticationCallback() {
              @Override
              public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) {
                asking = false;
                if (destroyed) return;
                Vault.unlocked = true;
                reveal();
              }

              @Override
              public void onAuthenticationError(int code, CharSequence message) {
                asking = false;
              }
            });
  }

  @Override
  protected void onResume() {
    super.onResume();
    show();
    if (!Vault.unlocked && autoAsk) {
      autoAsk = false;
      authenticate();
    }
  }

  @Override
  protected void onStop() {
    // The phone's own PIN screen also stops us; asking again after it would loop.
    if (!asking) autoAsk = true;
    super.onStop();
  }

  // ---- List ----

  private void load() {
    io.execute(
        () -> {
          Vault.cleanUp(Vault.dir(this));
          ArrayList<Vault.Entry> found = Vault.list(this);
          main.post(
              () -> {
                if (destroyed || !Vault.unlocked) return;
                items.clear();
                items.addAll(found);
                HashSet<String> ids = new HashSet<>();
                for (Vault.Entry e : found) ids.add(e.id);
                picked.retainAll(ids);
                refresh();
              });
        });
  }

  private void refresh() {
    long bytes = 0;
    for (Vault.Entry e : items) bytes += e.size;
    count.setText(
        !picked.isEmpty()
            ? "محدد " + picked.size() + " من " + items.size()
            : items.isEmpty()
                ? ""
                : items.size() + " ملف · " + Vault.size(bytes) + " · اضغط مطوّل للتحديد");
    empty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
    compressing.setVisibility(
        CompressQueue.list(this, true).isEmpty() ? View.GONE : View.VISIBLE);
    boolean acting = !picked.isEmpty();
    if (acting && actions.getVisibility() != View.VISIBLE) {
      actions.setAlpha(0);
      actions.setTranslationY(Ui.dp(this, 40));
      actions.animate().alpha(1).translationY(0).setDuration(220);
    }
    actions.setVisibility(acting ? View.VISIBLE : View.GONE);
    adapter.notifyDataSetChanged();
  }

  private void toggle(Vault.Entry e) {
    if (working) return;
    if (!picked.remove(e.id)) picked.add(e.id);
    refresh();
  }

  private void pickAll() {
    if (picked.size() == items.size()) picked.clear();
    else for (Vault.Entry e : items) picked.add(e.id);
    refresh();
  }

  private ArrayList<Vault.Entry> chosen() {
    ArrayList<Vault.Entry> out = new ArrayList<>();
    for (Vault.Entry e : items) if (picked.contains(e.id)) out.add(e);
    return out;
  }

  private void open(Vault.Entry e, View from) {
    ArrayList<PlayQueue.Item> list = new ArrayList<>();
    for (Vault.Entry i : items)
      if (i.video()) list.add(new PlayQueue.Item(Uri.fromFile(i.file), i.name));
    if (e.video()) PlayQueue.set(list);
    Intent show =
        new Intent(this, e.video() ? PlayerActivity.class : ImageActivity.class)
            .setData(Uri.fromFile(e.file))
            .putExtra("name", e.name)
            .putExtra("vault", true);
    show.setSourceBounds(Ui.bounds(from));
    startActivity(
        show,
        Ui.growFrom(from));
  }

  // ---- Actions ----

  static Intent shareIntent(Context c, List<Vault.Entry> files) {
    ArrayList<Uri> uris = new ArrayList<>();
    boolean video = true, image = true;
    ClipData clip = null;
    for (Vault.Entry e : files) {
      Uri u = e.shareUri();
      uris.add(u);
      if (e.video()) image = false;
      else video = false;
      if (clip == null) clip = new ClipData("", new String[] {"*/*"}, new ClipData.Item(u));
      else clip.addItem(new ClipData.Item(u));
    }
    Intent send = new Intent(uris.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE);
    if (uris.size() == 1) send.putExtra(Intent.EXTRA_STREAM, uris.get(0));
    else send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
    send.setType(uris.size() == 1 ? files.get(0).mime : video ? "video/*" : image ? "image/*" : "*/*");
    send.setClipData(clip);
    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    return send;
  }

  private void share(boolean drive) {
    ArrayList<Vault.Entry> files = chosen();
    if (files.isEmpty()) return;
    Intent send = shareIntent(this, files);
    if (drive)
      try {
        startActivity(new Intent(send).setPackage(DRIVE));
        return;
      } catch (ActivityNotFoundException | SecurityException e) {
        toast("ما لقينا تطبيق Drive. اختر من القائمة.");
      }
    // Our own import screen is left out: the files are already here.
    startActivity(
        Intent.createChooser(send, null)
            .putExtra(
                Intent.EXTRA_EXCLUDE_COMPONENTS,
                new ComponentName[] {new ComponentName(this, ImportActivity.class)}));
  }

  private void compress() {
    ArrayList<Uri> videos = new ArrayList<>();
    for (Vault.Entry e : chosen()) if (e.video()) videos.add(Uri.fromFile(e.file));
    if (videos.isEmpty()) toast("حدد فيديو واحد على الأقل");
    else startActivity(CompressActivity.open(this, videos, true));
  }

  private void confirmRestore() {
    ArrayList<Vault.Entry> files = chosen();
    new AlertDialog.Builder(this)
        .setTitle("ترجع للاستديو؟")
        .setMessage("بيظهر في الاستديو من جديد، وينحذف من المجلد الآمن. العدد: " + files.size())
        .setPositiveButton(
            "رجّعه",
            (d, w) ->
                work(
                    files,
                    "يرجّع",
                    e -> {
                      Vault.restore(this, e);
                      return true;
                    },
                    "رجع للاستديو"))
        .setNegativeButton("إلغاء", null)
        .show();
  }

  private void confirmDelete() {
    ArrayList<Vault.Entry> files = chosen();
    new AlertDialog.Builder(this)
        .setTitle("حذف نهائي؟")
        .setMessage("ما فيه سلة محذوفات للمجلد الآمن، فما تقدر ترجّعه بعدين. العدد: " + files.size())
        .setPositiveButton(
            "احذف نهائيًا", (d, w) -> work(files, "يحذف", e -> Vault.delete(this, e), "انحذف"))
        .setNegativeButton("إلغاء", null)
        .show();
  }

  private interface Job {
    boolean run(Vault.Entry e) throws Exception;
  }

  private void work(List<Vault.Entry> files, String doing, Job job, String done) {
    working = true;
    io.execute(
        () -> {
          int ok = 0;
          String error = null;
          for (int i = 0; i < files.size(); i++) {
            int number = i + 1;
            main.post(() -> count.setText(doing + " " + number + " من " + files.size() + "…"));
            try {
              if (job.run(files.get(i))) ok++;
            } catch (Exception e) {
              error = e.getMessage();
            }
          }
          String result =
              done
                  + ": "
                  + ok
                  + (ok == files.size()
                      ? ""
                      : " · ما اكتمل: "
                          + (files.size() - ok)
                          + (error == null ? "" : "\n" + error));
          main.post(
              () -> {
                working = false;
                if (destroyed) return;
                toast(result);
                picked.clear();
                show();
              });
        });
  }

  private void toast(String s) {
    Toast.makeText(this, s, Toast.LENGTH_LONG).show();
  }

  private final class Adapter extends BaseAdapter {
    public int getCount() {
      return items.size();
    }

    public Object getItem(int p) {
      return items.get(p);
    }

    public long getItemId(int p) {
      return items.get(p).id.hashCode();
    }

    public View getView(int p, View tile, ViewGroup parent) {
      VaultActivity a = VaultActivity.this;
      Holder h;
      if (tile == null) {
        h = new Holder();
        LinearLayout box = Ui.column(a);
        FrameLayout frame = new FrameLayout(a);
        frame.setBackground(Ui.shape(Ui.CARD, Ui.dp(a, 16)));
        frame.setClipToOutline(true);
        h.image = new ImageView(a);
        h.image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        frame.addView(h.image, new FrameLayout.LayoutParams(-1, -1));
        h.badge = Ui.text(a, "", 11, Color.WHITE);
        h.badge.setPadding(10, 4, 10, 4);
        h.badge.setBackground(Ui.shape(0xc0000000, 10));
        FrameLayout.LayoutParams bp =
            new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.RIGHT);
        bp.setMargins(8, 8, 8, 8);
        frame.addView(h.badge, bp);
        h.check = Ui.text(a, "✓", 26, Color.WHITE);
        h.check.setGravity(Gravity.CENTER);
        h.check.setBackgroundColor(0x993d8bff);
        frame.addView(h.check, new FrameLayout.LayoutParams(-1, -1));
        int width = (getResources().getDisplayMetrics().widthPixels - Ui.dp(a, 46)) / 2;
        box.addView(frame, new LinearLayout.LayoutParams(-1, width));
        h.name = Ui.text(a, "", 12, Ui.TEXT);
        h.name.setSingleLine();
        h.name.setEllipsize(TextUtils.TruncateAt.END);
        h.name.setPadding(2, Ui.dp(a, 7), 2, 0);
        box.addView(h.name);
        h.watched = new Ui.Watched(a);
        frame.addView(h.watched, new FrameLayout.LayoutParams(-1, Ui.dp(a, 3), Gravity.BOTTOM));
        Ui.pressEffect(box);
        Ui.enter(box, p);
        box.setTag(h);
        tile = box;
      } else h = (Holder) tile.getTag();
      Vault.Entry e = items.get(p);
      boolean on = picked.contains(e.id);
      h.name.setText(e.name);
      h.badge.setText(e.video() ? Ui.time(e.duration) : "صورة");
      if (on && h.check.getVisibility() != View.VISIBLE && e.id.equals(h.check.getTag()))
        Ui.pop(h.check);
      h.check.setTag(e.id);
      h.check.setVisibility(on ? View.VISIBLE : View.GONE);
      tile.setContentDescription(e.name + (on ? "، محدد" : ""));
      h.image.setTag(e.id);
      Bitmap b = cache.get(e.id);
      h.watched.set(
          e.video()
              ? getSharedPreferences("playback", 0).getInt(Uri.fromFile(e.file).toString(), 0)
              : 0,
          e.duration);
      h.image.animate().cancel();
      h.image.setAlpha(1f);
      h.image.setImageBitmap(b);
      if (b == null) {
        ImageView target = h.image;
        thumbs.execute(
            () -> {
              if (!e.id.equals(target.getTag()) && cache.get(e.id) != null) return;
              Bitmap thumb;
              try {
                Size size = new Size(360, 360);
                thumb =
                    e.video()
                        ? ThumbnailUtils.createVideoThumbnail(e.file, size, null)
                        : ImageActivity.decode(e.file, 360);
              } catch (Exception | OutOfMemoryError x) {
                return;
              }
              if (thumb == null) return;
              cache.put(e.id, thumb);
              main.post(
                  () -> {
                    if (!destroyed && e.id.equals(target.getTag())) Ui.fadeIn(target, thumb);
                  });
            });
      }
      return tile;
    }
  }

  private static final class Holder {
    ImageView image;
    TextView name, badge, check;
    Ui.Watched watched;
  }

  @Override
  public void onBackPressed() {
    if (Vault.unlocked && !picked.isEmpty()) {
      picked.clear();
      refresh();
    } else super.onBackPressed();
  }

  @Override
  protected void onDestroy() {
    destroyed = true;
    if (prompt != null && asking) prompt.cancel();
    main.removeCallbacksAndMessages(null);
    io.shutdown();
    thumbs.shutdownNow();
    super.onDestroy();
  }
}
