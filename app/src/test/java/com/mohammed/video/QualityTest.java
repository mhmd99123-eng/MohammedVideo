package com.mohammed.video;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

public class QualityTest {
  private static byte[] picture(int w, int h, int noise, int seed) {
    Random r = new Random(seed);
    byte[] p = new byte[w * h];
    for (int y = 0; y < h; y++)
      for (int x = 0; x < w; x++) {
        int v = (int) (128 + 60 * Math.sin(x / 9.0) * Math.cos(y / 7.0));
        p[y * w + x] = (byte) Math.max(0, Math.min(255, v + r.nextInt(2 * noise + 1) - noise));
      }
    return p;
  }

  @Test
  public void identicalPicturesArePerfectAndNoiseLowersTheScore() {
    byte[] clean = picture(320, 180, 0, 1);
    assertEquals(1, Quality.ssim(clean, clean, 320, 180), 1e-9);
    double little = Quality.ssim(clean, picture(320, 180, 3, 2), 320, 180);
    double lots = Quality.ssim(clean, picture(320, 180, 20, 2), 320, 180);
    assertTrue(little > .95 && little < 1);
    assertTrue(lots < little - .05);
  }

  @Test
  public void aBadSceneIsNotAveragedAway() {
    double even = Quality.score(new double[] {.98, .98, .98, .98});
    double uneven = Quality.score(new double[] {.998, .998, .998, .926});
    assertTrue(uneven < even);
  }

  /** Encoders differ in efficiency and in how much of the requested bitrate they really use. */
  @Test
  public void findsTheBitrateWithinFourTries() {
    for (double slope : new double[] {1, 1.6, 2.2, 3})
      for (double ideal : new double[] {400e3, 2e6, 9e6, 40e6}) {
        List<Quality.Point> points = new ArrayList<>();
        double next = 4e6, score = 0;
        for (int i = 0; i < 4; i++) {
          double octaves = Quality.log2(next / ideal);
          score = Quality.SAME + slope * octaves - .06 * octaves * octaves;
          points.add(new Quality.Point(next, next * .9, score));
          if (Math.abs(score - Quality.SAME) < .35) break;
          next = Quality.bitrateFor(Quality.SAME, points);
        }
        double answer = Quality.bitrateFor(Quality.SAME, points);
        assertEquals("slope " + slope + " ideal " + ideal, 0, Quality.log2(answer / ideal), .35);
      }
  }
}
