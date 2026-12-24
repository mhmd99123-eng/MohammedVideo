package com.mohammed.video;

import static org.junit.Assert.*;

import org.junit.Test;

public class CompressOptionsTest {
  @Test
  public void shrinksByTheShortSideAndNeverEnlarges() {
    assertArrayEquals(new int[] {1920, 1080}, CompressOptions.fit(3840, 2160, 1080));
    assertArrayEquals(new int[] {1080, 1920}, CompressOptions.fit(2160, 3840, 1080));
    assertArrayEquals(new int[] {1280, 720}, CompressOptions.fit(1280, 720, 1080));
    assertArrayEquals(new int[] {1919, 1079}, CompressOptions.fit(1919, 1079, 0));
    int[] odd = CompressOptions.fit(2340, 1080, 480);
    assertEquals(480, odd[1]);
    assertEquals(0, odd[0] % 2);
  }
}
