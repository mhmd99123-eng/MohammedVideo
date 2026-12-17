package com.mohammed.video;

import static org.junit.Assert.*;

import java.nio.charset.*;
import org.junit.Test;

public class SubtitlesTest {
  private static final String SRT = "1\n00:00:01,000 --> 00:00:02,000\nمرحبا بكم\n";

  @Test
  public void readsUtf8Utf16AndOldArabicFiles() {
    for (String name : new String[] {"UTF-8", "UTF-16", "windows-1256"}) {
      String text = Subtitles.decode(SRT.getBytes(Charset.forName(name)));
      assertEquals(name, "مرحبا بكم", SubtitleTrack.parse(text).at(1500, 0));
    }
  }
}
