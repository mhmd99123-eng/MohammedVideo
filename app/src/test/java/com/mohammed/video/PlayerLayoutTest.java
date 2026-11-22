package com.mohammed.video;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class PlayerLayoutTest {
  @Test
  public void fitUsesEntireWidthForLandscapeVideoOnPortraitScreen() {
    assertArrayEquals(new int[] {1080, 608}, PlayerLayout.videoSize(1080, 2400, 1920, 1080, false));
  }

  @Test
  public void portraitVideoFitsWithoutDistortion() {
    assertArrayEquals(
        new int[] {1080, 1920}, PlayerLayout.videoSize(1080, 2400, 1080, 1920, false));
  }

  @Test
  public void cropFillsDisplayAndKeepsVideoAspectRatio() {
    assertArrayEquals(new int[] {4267, 2400}, PlayerLayout.videoSize(1080, 2400, 1920, 1080, true));
  }

  @Test
  public void longSeekDeltasStayWithinVideo() {
    assertEquals(0, PlayerLayout.clampPosition(-10000, 6000));
    assertEquals(6000, PlayerLayout.clampPosition((long) Integer.MAX_VALUE + 10000, 6000));
  }
}
