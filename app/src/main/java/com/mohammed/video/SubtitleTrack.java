package com.mohammed.video;

import java.util.*;
import java.util.regex.*;

/** Immutable SRT track. End times are exclusive; overlapping cues are retained. */
public final class SubtitleTrack {
  public static final class Cue {
    public final long startMs, endMs;
    public final String text;

    Cue(long start, long end, String text) {
      startMs = start;
      endMs = end;
      this.text = text;
    }
  }

  private static final Pattern TIME =
      Pattern.compile(
          "(\\d{1,3}):([0-5]\\d):([0-5]\\d)[,.](\\d{3})\\s*-->\\s*(\\d{1,3}):([0-5]\\d):([0-5]\\d)[,.](\\d{3})(?:\\s+.*)?");
  public final List<Cue> cues;
  private final long[] maxEnd;

  private SubtitleTrack(List<Cue> items) {
    cues = Collections.unmodifiableList(items);
    maxEnd = new long[items.size()];
    long end = 0;
    for (int i = 0; i < items.size(); i++) {
      end = Math.max(end, items.get(i).endMs);
      maxEnd[i] = end;
    }
  }

  public static SubtitleTrack parse(String source) {
    if (source == null || source.length() > 4_000_000)
      throw new IllegalArgumentException("ملف الترجمة فارغ أو كبير جدًا");
    String normalized =
        source.replace("\uFEFF", "").replace("\r\n", "\n").replace('\r', '\n').trim();
    List<Cue> result = new ArrayList<>();
    if (normalized.isEmpty()) throw new IllegalArgumentException("ملف الترجمة فارغ");
    for (String block : normalized.split("\n[ \\t]*\n+")) {
      String[] lines = block.split("\n", -1);
      int timing = lines[0].trim().matches("\\d+") ? 1 : 0;
      if (timing >= lines.length) throw new IllegalArgumentException("يوجد سطر ترجمة بدون توقيت");
      Matcher m = TIME.matcher(lines[timing].trim());
      if (!m.matches()) throw new IllegalArgumentException("توقيت غير صالح: " + lines[timing]);
      long start = timestamp(m, 1), end = timestamp(m, 5);
      if (end <= start) throw new IllegalArgumentException("نهاية الجملة يجب أن تأتي بعد بدايتها");
      StringBuilder text = new StringBuilder();
      for (int i = timing + 1; i < lines.length; i++) {
        if (text.length() > 0) text.append('\n');
        text.append(lines[i]);
      }
      String clean =
          text.toString()
              .replaceAll("(?i)<br\\s*/?>", "\n")
              .replaceAll("<[^>]*>", "")
              .replace("&amp;", "&")
              .replace("&lt;", "<")
              .replace("&gt;", ">")
              .replace("&nbsp;", " ")
              .trim();
      if (clean.length() > 4000) throw new IllegalArgumentException("إحدى الجمل طويلة جدًا");
      if (!clean.isEmpty()) result.add(new Cue(start, end, clean));
      if (result.size() > 30000)
        throw new IllegalArgumentException("عدد الجمل أكبر من الحد المدعوم");
    }
    if (result.isEmpty()) throw new IllegalArgumentException("لم نجد جملًا صالحة في ملف SRT");
    result.sort(Comparator.comparingLong(c -> c.startMs));
    return new SubtitleTrack(result);
  }

  private static long timestamp(Matcher m, int i) {
    return Long.parseLong(m.group(i)) * 3600000L
        + Long.parseLong(m.group(i + 1)) * 60000L
        + Long.parseLong(m.group(i + 2)) * 1000L
        + Long.parseLong(m.group(i + 3));
  }

  public String at(long videoMs, long offsetMs) {
    long t = videoMs - offsetMs;
    if (t < 0) return "";
    int lo = 0, hi = cues.size();
    while (lo < hi) {
      int mid = (lo + hi) >>> 1;
      if (cues.get(mid).startMs <= t) lo = mid + 1;
      else hi = mid;
    }
    List<String> active = new ArrayList<>();
    for (int i = lo - 1; i >= 0 && maxEnd[i] > t; i--) {
      Cue c = cues.get(i);
      if (c.startMs <= t && t < c.endMs) active.add(c.text);
    }
    Collections.reverse(active);
    return String.join("\n", active);
  }

  public boolean intersects(long durationMs, long offsetMs) {
    for (Cue c : cues) if (c.endMs + offsetMs > 0 && c.startMs + offsetMs < durationMs) return true;
    return false;
  }
}
