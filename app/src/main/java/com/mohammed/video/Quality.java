package com.mohammed.video;

import java.util.Arrays;

/**
 * The arithmetic behind "same quality, smallest file": how close two pictures look, and which
 * bitrate gives the closeness asked for. No Android classes, so it can be tested on a computer.
 */
final class Quality {
  /** One test encode: the bitrate asked for, the bitrate that came out, and how close it looked. */
  static final class Point {
    final double asked, actual, score;

    Point(double asked, double actual, double score) {
      this.asked = asked;
      this.actual = actual;
      this.score = score;
    }
  }

  /** Looks the same as the original. Measured against VMAF: 94–97 on most footage. */
  static final double SAME = 20.5;

  /** Hard to tell apart unless the two are put side by side. */
  static final double BALANCED = 19;

  /** Slightly softer if you look for it; still about 98 on VMAF's phone scale. */
  static final double SMALLER = 17.5;

  private Quality() {}

  /** Structural similarity of two half-size brightness pictures (1 = identical), over 8×8 blocks. Half size, so
   * that camera noise nobody sees does not count as lost detail.
   */
  static double ssim(byte[] a, byte[] b, int width, int height) {
    double sum = 0;
    long blocks = 0;
    for (int by = 0; by + 8 <= height; by += 8)
      for (int bx = 0; bx + 8 <= width; bx += 8) {
        int sa = 0, sb = 0, saa = 0, sbb = 0, sab = 0;
        for (int y = by; y < by + 8; y++) {
          int o = y * width + bx;
          for (int x = 0; x < 8; x++) {
            int p = a[o + x] & 255, q = b[o + x] & 255;
            sa += p;
            sb += q;
            saa += p * p;
            sbb += q * q;
            sab += p * q;
          }
        }
        double ma = sa / 64.0, mb = sb / 64.0;
        double va = saa / 64.0 - ma * ma, vb = sbb / 64.0 - mb * mb, cov = sab / 64.0 - ma * mb;
        sum +=
            (2 * ma * mb + 6.5025)
                * (2 * cov + 58.5225)
                / ((ma * ma + mb * mb + 6.5025) * (va + vb + 58.5225));
        blocks++;
      }
    return blocks == 0 ? 1 : sum / blocks;
  }

  /** Decibels, because they rise in a nearly straight line as the bitrate doubles. */
  static double decibels(double ssim) {
    return -10 * Math.log10(Math.max(1e-6, 1 - ssim));
  }

  /** The average, pulled toward the worst picture so one hard scene is not averaged away. */
  static double score(double[] ssims) {
    double sum = 0, worst = 1;
    for (double s : ssims) {
      sum += s;
      worst = Math.min(worst, s);
    }
    return decibels(.7 * sum / ssims.length + .3 * worst);
  }

  /** The bitrate expected to reach {@code target}, from the test encodes made so far. */
  static double bitrateFor(double target, java.util.List<Point> points) {
    Point[] p = points.toArray(new Point[0]);
    Arrays.sort(p, (x, y) -> Double.compare(Math.abs(x.score - target), Math.abs(y.score - target)));
    Point near = p[0];
    double slope = 1.6;
    for (int i = 1; i < p.length; i++) {
      double octaves = log2(p[i].asked / near.asked);
      if (Math.abs(octaves) < .1) continue;
      slope = Math.max(.7, Math.min(4, (p[i].score - near.score) / octaves));
      break;
    }
    double octaves = Math.max(-2, Math.min(2, (target - near.score) / slope));
    return near.asked * Math.pow(2, octaves);
  }

  /** 0–1, the way people read it: 20.5 dB is 99.1% alike. */
  static double alike(double decibels) {
    return 1 - Math.pow(10, -decibels / 10);
  }

  static double log2(double v) {
    return Math.log(v) / Math.log(2);
  }
}
