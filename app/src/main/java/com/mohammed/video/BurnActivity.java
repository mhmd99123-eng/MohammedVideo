package com.mohammed.video;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.*;
import java.util.*;
import java.util.concurrent.*;

public final class BurnActivity extends Activity {
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final ExecutorService io = Executors.newSingleThreadExecutor();
  private Uri source;
  private String name;
  private VideoView video;
  private FrameLayout preview;
  private CaptionView caption;
  private SubtitleTrack track;
  private File subtitleFile;
  private MediaInfo info;
  private TextView fileLabel, status, start, open, retryDelete;
  private SeekBar font;
  private EditText offset;
  private CheckBox background, top, remove;
  private Spinner color, quality;
  private ProgressBar progress;
  private boolean destroyed = false, foreground = false;
  private String handled = "";

  @Override
  public void onCreate(Bundle b) {
    super.onCreate(b);
    source = getIntent().getData();
    name = getIntent().getStringExtra("name");
    if (source == null) {
      String saved = BurnService.state(this).getString("source", null);
      if (saved != null) {
        source = Uri.parse(saved);
        name = BurnService.state(this).getString("name", "فيديو");
      }
    }
    if (source == null) {
      finish();
      return;
    }
    if (b != null) handled = b.getString("handled", "");
    build();
    if (Build.VERSION.SDK_INT >= 33 && !getPreferences(0).getBoolean("notificationAsked", false)) {
      getPreferences(0).edit().putBoolean("notificationAsked", true).apply();
      requestPermissions(new String[] {android.Manifest.permission.POST_NOTIFICATIONS}, 30);
    }
    io.execute(
        () -> {
          try {
            MediaInfo found = MediaInfo.read(this, source, false);
            handler.post(
                () -> {
                  if (destroyed) return;
                  info = found;
                  caption.invalidate();
                });
          } catch (Exception e) {
            handler.post(
                () -> {
                  if (!destroyed) status.setText("تعذّر فتح الفيديو: " + e.getMessage());
                });
          }
        });
    video.setOnPreparedListener(
        mp -> {
          mp.setLooping(true);
          caption.invalidate();
        });
    video.setOnErrorListener(
        (p, w, e) -> {
          status.setText("تعذّرت معاينة هذا الفيديو");
          return true;
        });
    video.setVideoURI(source);
    if (b != null) {
      String path = b.getString("srt");
      if (path != null) loadFile(new File(path), b.getString("fileLabel", "ملف SRT"));
      font.setProgress(b.getInt("font", 17));
      background.setChecked(b.getBoolean("background", true));
      top.setChecked(b.getBoolean("top", false));
      remove.setChecked(b.getBoolean("remove", true));
      color.setSelection(b.getInt("color", 0));
      quality.setSelection(b.getInt("quality", 1));
      offset.setText(b.getString("offset", "0"));
    } else if (getIntent().getStringExtra("srt") != null) {
      // The subtitles already chosen in the player, with the timing set there.
      loadFile(new File(getIntent().getStringExtra("srt")), "ترجمة المشغّل");
      int ms = getIntent().getIntExtra("offset", 0);
      if (ms != 0) offset.setText(String.valueOf(ms / 1000.0));
    }
  }

  private void build() {
    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    LinearLayout root = Ui.column(this);
    root.setBackgroundColor(Ui.BG);
    root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
    root.setPadding(Ui.dp(this, 18), Ui.dp(this, 12), Ui.dp(this, 18), Ui.dp(this, 24));
    scroll.addView(root);
    setContentView(scroll);
    LinearLayout header = Ui.row(this);
    header.addView(Ui.button(this, "رجوع", () -> finish()));
    TextView title = Ui.text(this, "حرق الترجمة", 25, Ui.TEXT);
    Ui.bold(title);
    title.setPadding(18, 0, 0, 0);
    header.addView(title);
    root.addView(header);
    TextView hint = Ui.text(this, "SRT جاهز ← معاينة ← فيديو بترجمة ثابتة", 12, Ui.MUTED);
    hint.setPadding(0, 8, 0, 16);
    root.addView(hint);
    preview = new FrameLayout(this);
    preview.setBackgroundColor(Color.BLACK);
    video = new VideoView(this);
    preview.addView(video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
    caption = new CaptionView();
    preview.addView(caption, new FrameLayout.LayoutParams(-1, -1));
    caption.setOnClickListener(
        v -> {
          if (video.isPlaying()) video.pause();
          else video.start();
        });
    root.addView(preview, new LinearLayout.LayoutParams(-1, Ui.dp(this, 230)));
    root.addView(Ui.text(this, "اضغط المعاينة للتشغيل أو الإيقاف", 12, Ui.MUTED));
    root.addView(
        Ui.button(
            this,
            "اختيار ملف SRT",
            () -> {
              Intent i =
                  new Intent(Intent.ACTION_OPEN_DOCUMENT)
                      .setType("*/*")
                      .addCategory(Intent.CATEGORY_OPENABLE);
              startActivityForResult(i, 10);
            }));
    fileLabel = Ui.text(this, "لم تختر ملف ترجمة", 13, Ui.MUTED);
    root.addView(fileLabel);
    root.addView(Ui.text(this, "حجم الخط", 14, Ui.TEXT));
    font = new SeekBar(this);
    font.setMax(40);
    font.setProgress(17);
    font.setOnSeekBarChangeListener(
        new SeekBar.OnSeekBarChangeListener() {
          public void onProgressChanged(SeekBar s, int p, boolean u) {
            if (caption != null) caption.invalidate();
          }

          public void onStartTrackingTouch(SeekBar s) {}

          public void onStopTrackingTouch(SeekBar s) {}
        });
    root.addView(font);
    color = spinner(root, "لون النص", new String[] {"أبيض", "أصفر هادئ", "أزرق فاتح"});
    background = new CheckBox(this);
    background.setText("خلفية داكنة خلف الترجمة");
    background.setTextColor(Ui.TEXT);
    background.setChecked(true);
    root.addView(background);
    top = new CheckBox(this);
    top.setText("عرض الترجمة أعلى الفيديو");
    top.setTextColor(Ui.TEXT);
    root.addView(top);
    background.setOnCheckedChangeListener((b, c) -> caption.invalidate());
    top.setOnCheckedChangeListener((b, c) -> caption.invalidate());
    root.addView(Ui.text(this, "تعديل التوقيت بالثواني (+ يؤخر، − يقدّم)", 13, Ui.TEXT));
    offset = new EditText(this);
    offset.setSingleLine();
    offset.setText("0");
    offset.setTextColor(Ui.TEXT);
    offset.setInputType(
        android.text.InputType.TYPE_CLASS_NUMBER
            | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            | android.text.InputType.TYPE_NUMBER_FLAG_SIGNED);
    root.addView(offset);
    offset.addTextChangedListener(
        new TextWatcher() {
          public void beforeTextChanged(CharSequence s, int st, int c, int a) {}

          public void onTextChanged(CharSequence s, int st, int b, int c) {
            caption.invalidate();
          }

          public void afterTextChanged(Editable e) {}
        });
    quality =
        spinner(
            root,
            "التصدير",
            new String[] {"سريع جدًا · حتى 720p", "سريع · حتى 1080p", "جودة أعلى · حتى 4K"});
    quality.setSelection(1);
    remove = new CheckBox(this);
    remove.setText("حذف الفيديو الأصلي بعد نجاح الحرق");
    remove.setTextColor(Ui.TEXT);
    remove.setChecked(true);
    root.addView(remove);
    TextView warning =
        Ui.text(
            this,
            "نحتفظ بالأصل حتى تُحفظ نسخة جديدة ويكتمل فحصها. قد يطلب النظام موافقتك على الحذف."
                + " الترجمة المحروقة لا يمكن إخفاؤها.",
            12,
            Ui.MUTED);
    root.addView(warning);
    progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
    progress.setMax(100);
    progress.setVisibility(View.GONE);
    root.addView(progress);
    status = Ui.text(this, "", 13, Ui.ACCENT);
    status.setPadding(0, 12, 0, 12);
    root.addView(status);
    start = Ui.button(this, "حرق وحفظ الفيديو", () -> startExport());
    start.setBackground(Ui.shape(Ui.ACCENT, Ui.dp(this, 18)));
    start.setTextColor(Color.WHITE);
    Ui.bold(start);
    root.addView(start);
    root.addView(
        Ui.button(
            this,
            "إلغاء التصدير",
            () -> {
              if (BurnService.active != null)
                startService(new Intent(this, BurnService.class).setAction("cancel"));
            }));
    open = Ui.button(this, "فتح الفيديو الناتج", () -> openOutput());
    open.setVisibility(View.GONE);
    root.addView(open);
    retryDelete =
        Ui.button(
            this,
            "إتمام حذف الفيديو الأصلي",
            () -> requestOriginalDeletion(BurnService.state(this).getString("output", "")));
    retryDelete.setVisibility(View.GONE);
    root.addView(retryDelete);
  }

  private Spinner spinner(LinearLayout parent, String title, String[] choices) {
    parent.addView(Ui.text(this, title, 13, Ui.MUTED));
    Spinner s = new Spinner(this);
    ArrayAdapter<String> a =
        new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, choices);
    s.setAdapter(a);
    parent.addView(s, new LinearLayout.LayoutParams(-1, Ui.dp(this, 48)));
    return s;
  }

  private SubtitleStyle style(boolean strict) {
    long ms = 0;
    try {
      String raw = offset.getText().toString().trim().replace(',', '.').replace('٫', '.');
      StringBuilder normalized = new StringBuilder();
      for (char ch : raw.toCharArray()) {
        int digit = Character.digit(ch, 10);
        normalized.append(digit >= 0 ? (char) ('0' + digit) : ch);
      }
      double n = Double.parseDouble(normalized.toString());
      if (!Double.isFinite(n) || Math.abs(n) > 86400) throw new NumberFormatException();
      ms = Math.round(n * 1000);
    } catch (Exception e) {
      if (strict) throw new IllegalArgumentException("أدخل توقيتًا صالحًا بالثواني");
    }
    int c = color.getSelectedItemPosition();
    return new SubtitleStyle(
        (font.getProgress() + 30) / 1000f,
        c == 1 ? 0xfff4dfa0 : c == 2 ? Ui.ACCENT_SOFT : Color.WHITE,
        background.isChecked(),
        top.isChecked(),
        ms);
  }

  private void loadFile(File file, String label) {
    io.execute(
        () -> {
          try {
            SubtitleTrack parsed =
                SubtitleTrack.parse(
                    new String(
                        java.nio.file.Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
            handler.post(
                () -> {
                  if (destroyed) return;
                  subtitleFile = file;
                  track = parsed;
                  fileLabel.setText(label + " · " + parsed.cues.size() + " جملة");
                  caption.invalidate();
                });
          } catch (Exception e) {
            handler.post(() -> status.setText(e.getMessage()));
          }
        });
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (request == 10 && result == RESULT_OK && data != null && data.getData() != null) {
      Uri uri = data.getData();
      status.setText("جارٍ قراءة ملف الترجمة…");
      io.execute(
          () -> {
            try {
              byte[] bytes;
              try (InputStream in = getContentResolver().openInputStream(uri);
                  ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                if (in == null) throw new IOException("تعذّر فتح الترجمة");
                byte[] b = new byte[8192];
                int n;
                while ((n = in.read(b)) != -1) {
                  out.write(b, 0, n);
                  if (out.size() > 4_000_000) throw new IOException("حجم ملف الترجمة كبير جدًا");
                }
                bytes = out.toByteArray();
              }
              Charset encoding =
                  bytes.length >= 2
                          && ((bytes[0] & 255) == 255 && (bytes[1] & 255) == 254
                              || (bytes[0] & 255) == 254 && (bytes[1] & 255) == 255)
                      ? StandardCharsets.UTF_16
                      : StandardCharsets.UTF_8;
              String text =
                  encoding
                      .newDecoder()
                      .onMalformedInput(CodingErrorAction.REPORT)
                      .decode(java.nio.ByteBuffer.wrap(bytes))
                      .toString();
              SubtitleTrack parsed = SubtitleTrack.parse(text);
              File file = new File(getFilesDir(), "subtitles-" + UUID.randomUUID() + ".srt");
              java.nio.file.Files.write(file.toPath(), text.getBytes(StandardCharsets.UTF_8));
              handler.post(
                  () -> {
                    if (destroyed) return;
                    subtitleFile = file;
                    track = parsed;
                    fileLabel.setText("تم اختيار SRT · " + parsed.cues.size() + " جملة");
                    status.setText("راجع المعاينة والتوقيت قبل الحرق");
                    caption.invalidate();
                  });
            } catch (Exception e) {
              handler.post(() -> status.setText("تعذّرت قراءة SRT: " + e.getMessage()));
            }
          });
    } else if (request == 20) {
      BurnService.state(this)
          .edit()
          .putBoolean("deleteRequested", true)
          .putBoolean("deleted", result == RESULT_OK)
          .commit();
      status.setText(
          result == RESULT_OK
              ? "تم حفظ النسخة المترجمة وحذف الأصل"
              : "تم حفظ النسخة المترجمة؛ لم توافق على حذف الأصل");
    } else if (request == 21 && result == RESULT_OK) {
      try {
        getContentResolver().delete(source, null, null);
        BurnService.state(this).edit().putBoolean("deleted", true).commit();
        status.setText("تم حذف الأصل بعد نجاح الحرق");
      } catch (Exception e) {
        status.setText("الفيديو الجديد محفوظ؛ تعذّر حذف الأصل");
      }
    }
  }

  private void startExport() {
    if (BurnService.active != null) {
      status.setText("توجد عملية تصدير جارية بالفعل");
      return;
    }
    if (track == null || subtitleFile == null) {
      status.setText("اختر ملف ترجمة SRT أولًا");
      return;
    }
    if (info == null) {
      status.setText("انتظر حتى تكتمل قراءة الفيديو");
      return;
    }
    try {
      SubtitleStyle s = style(true);
      if (!track.intersects(info.duration, s.offsetMs)) {
        status.setText("توقيت الترجمة خارج مدة الفيديو");
        return;
      }
      video.pause();
      Intent i =
          new Intent(this, BurnService.class)
              .setData(source)
              .putExtra("name", name)
              .putExtra("srt", subtitleFile.getAbsolutePath())
              .putExtra("size", s.size)
              .putExtra("color", s.color)
              .putExtra("background", s.background)
              .putExtra("top", s.top)
              .putExtra("offset", s.offsetMs)
              .putExtra("delete", remove.isChecked())
              .putExtra("quality", quality.getSelectedItemPosition());
      handled = "";
      startForegroundService(i);
      status.setText("جارٍ بدء التصدير…");
    } catch (Exception e) {
      status.setText(e.getMessage());
    }
  }

  private void openOutput() {
    String output = BurnService.state(this).getString("output", null);
    if (output != null)
      startActivity(
          new Intent(this, PlayerActivity.class)
              .setData(Uri.parse(output))
              .putExtra(
                  "name", BurnService.state(this).getString("outputName", "الفيديو المترجم")));
  }

  private void handleResult() {
    android.content.SharedPreferences prefs = BurnService.state(this);
    if (!source.toString().equals(prefs.getString("source", ""))) return;
    String state = prefs.getString("status", "");
    if ("done".equals(state)) {
      String output = prefs.getString("output", "");
      open.setVisibility(View.VISIBLE);
      retryDelete.setVisibility(
          prefs.getBoolean("delete", false) && !prefs.getBoolean("deleted", false)
              ? View.VISIBLE
              : View.GONE);
      if (!output.equals(handled)) {
        status.setText(
            prefs.getBoolean("deleted", false)
                ? "تم الحرق وحذف الأصل"
                : "تم الحرق وحفظ نسخة سليمة");
      }
      if (!output.equals(handled)) {
        handled = output;
        if (prefs.getBoolean("delete", false) && !prefs.getBoolean("deleteRequested", false)) {
          prefs.edit().putBoolean("deleteRequested", true).commit();
          requestOriginalDeletion(output);
        }
      }
    } else if ("error".equals(state)) {
      status.setText(prefs.getString("error", "فشل التصدير؛ الأصل محفوظ"));
    } else if ("cancelled".equals(state)) status.setText("أُلغي التصدير؛ الفيديو الأصلي محفوظ");
    else if ("working".equals(state) && BurnService.active == null)
      status.setText("توقفت العملية قبل اكتمالها؛ الفيديو الأصلي محفوظ");
  }

  private void requestOriginalDeletion(String output) {
    if (output.isEmpty() || source.toString().equals(output)) return;
    status.setText("جارٍ تأكيد سلامة النسخة الجديدة قبل الحذف…");
    io.execute(
        () -> {
          try {
            MediaInfo before = MediaInfo.read(this, source, false);
            MediaInfo after = MediaInfo.read(this, Uri.parse(output), false);
            MediaInfo.verify(before, after);
            handler.post(
                () -> {
                  if (!destroyed && foreground) showDeletionConsent();
                  else BurnService.state(this).edit().putBoolean("deleteRequested", false).commit();
                });
          } catch (Exception e) {
            handler.post(() -> status.setText("لم نحذف الأصل؛ تعذّر تأكيد سلامة النسخة الجديدة"));
          }
        });
  }

  private void showDeletionConsent() {
    try {
      video.stopPlayback();
      if (Build.VERSION.SDK_INT >= 30) {
        PendingIntent consent =
            MediaStore.createDeleteRequest(getContentResolver(), Collections.singletonList(source));
        startIntentSenderForResult(consent.getIntentSender(), 20, null, 0, 0, 0);
      } else {
        try {
          getContentResolver().delete(source, null, null);
          BurnService.state(this).edit().putBoolean("deleted", true).commit();
          status.setText("تم الحرق وحذف الأصل");
        } catch (RecoverableSecurityException e) {
          startIntentSenderForResult(
              e.getUserAction().getActionIntent().getIntentSender(), 21, null, 0, 0, 0);
        }
      }
    } catch (Exception e) {
      status.setText("الفيديو الجديد محفوظ؛ تعذّر طلب حذف الأصل");
    }
  }

  private final Runnable tick =
      new Runnable() {
        public void run() {
          if (!foreground || caption == null) return;
          caption.invalidate();
          BurnService service = BurnService.active;
          boolean busy = service != null;
          start.setEnabled(!busy);
          start.setAlpha(busy ? .4f : 1);
          progress.setVisibility(busy ? View.VISIBLE : View.GONE);
          if (busy) {
            status.setText(service.stage());
            progress.setIndeterminate(service.progress() < 0);
            progress.setProgress(service.progress());
          } else handleResult();
          handler.postDelayed(this, 180);
        }
      };

  private class CaptionView extends View {
    private final SubtitleRenderer renderer = new SubtitleRenderer();

    CaptionView() {
      super(BurnActivity.this);
    }

    protected void onDraw(Canvas canvas) {
      super.onDraw(canvas);
      if (info == null || track == null || info.width <= 0 || info.height <= 0) return;
      float scale = Math.min(getWidth() / (float) info.width, getHeight() / (float) info.height);
      float dx = (getWidth() - info.width * scale) / 2f,
          dy = (getHeight() - info.height * scale) / 2f;
      SubtitleStyle s = style(false);
      canvas.save();
      canvas.translate(dx, dy);
      canvas.scale(scale, scale);
      renderer.draw(
          canvas, info.width, info.height, track.at(video.getCurrentPosition(), s.offsetMs), s);
      canvas.restore();
    }
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    if (intent.getData() != null && !intent.getData().equals(source)) {
      setIntent(intent);
      recreate();
    }
  }

  @Override
  protected void onResume() {
    super.onResume();
    foreground = true;
    handler.removeCallbacks(tick);
    handler.post(tick);
  }

  @Override
  protected void onPause() {
    foreground = false;
    handler.removeCallbacks(tick);
    if (video != null) video.pause();
    super.onPause();
  }

  @Override
  protected void onSaveInstanceState(Bundle b) {
    super.onSaveInstanceState(b);
    b.putString("handled", handled);
    if (subtitleFile != null) {
      b.putString("srt", subtitleFile.getAbsolutePath());
      b.putString("fileLabel", fileLabel.getText().toString());
    }
    b.putInt("font", font.getProgress());
    b.putBoolean("background", background.isChecked());
    b.putBoolean("top", top.isChecked());
    b.putBoolean("remove", remove.isChecked());
    b.putInt("color", color.getSelectedItemPosition());
    b.putInt("quality", quality.getSelectedItemPosition());
    b.putString("offset", offset.getText().toString());
  }

  @Override
  protected void onDestroy() {
    destroyed = true;
    foreground = false;
    handler.removeCallbacksAndMessages(null);
    if (video != null) video.stopPlayback();
    io.shutdown();
    super.onDestroy();
  }
}
