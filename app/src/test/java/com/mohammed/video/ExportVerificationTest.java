package com.mohammed.video;

import org.junit.Test;

public class ExportVerificationTest {
  private MediaInfo clip(long ms, int w, int h, boolean audio) {
    MediaInfo i = new MediaInfo();
    i.duration = ms;
    i.width = w;
    i.height = h;
    i.audio = audio;
    return i;
  }

  @Test
  public void scaledVideoRetainsDurationAndAudio() throws Exception {
    MediaInfo.verify(clip(60000, 3840, 2160, true), clip(60030, 1920, 1080, true));
  }

  @Test(expected = Exception.class)
  public void truncatedOutputCannotPass() throws Exception {
    MediaInfo.verify(clip(60000, 1920, 1080, true), clip(50000, 1920, 1080, true));
  }

  @Test(expected = Exception.class)
  public void missingAudioCannotPass() throws Exception {
    MediaInfo.verify(clip(60000, 1920, 1080, true), clip(60000, 1920, 1080, false));
  }

  @Test(expected = Exception.class)
  public void wrongOrientationCannotPass() throws Exception {
    MediaInfo.verify(clip(60000, 1920, 1080, false), clip(60000, 1080, 1920, false));
  }
}
