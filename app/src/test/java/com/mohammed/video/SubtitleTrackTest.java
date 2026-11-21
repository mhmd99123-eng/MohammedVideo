package com.mohammed.video;

import static org.junit.Assert.*;

import org.junit.Test;

public class SubtitleTrackTest {
  @Test
  public void boundariesOffsetAndArabic() {
    SubtitleTrack t =
        SubtitleTrack.parse(
            "\uFEFF1\r\n"
                + "00:00:01,250 --> 00:00:02,000\r\n"
                + "مرحبًا بالعالم\r\n\r\n"
                + "2\r\n"
                + "00:00:03.000 --> 00:00:04.000\r\n"
                + "<b>Hello</b>");
    assertEquals("", t.at(1249, 0));
    assertEquals("مرحبًا بالعالم", t.at(1250, 0));
    assertEquals("", t.at(2000, 0));
    assertEquals("مرحبًا بالعالم", t.at(1750, 500));
    assertEquals("Hello", t.at(3000, 0));
    assertEquals("", t.at(3000, 500));
  }

  @Test
  public void overlappingAndUnsorted() {
    SubtitleTrack t =
        SubtitleTrack.parse(
            "2\n00:00:02,000 --> 00:00:03,000\nB\n\n1\n00:00:01,000 --> 00:00:04,000\nA");
    assertEquals("A\nB", t.at(2500, 0));
    assertEquals("A", t.at(3500, 0));
    assertEquals("", t.at(4000, 0));
  }

  @Test
  public void noCuesWithinClip() {
    SubtitleTrack t = SubtitleTrack.parse("1\n00:01:00,000 --> 00:01:02,000\nA");
    assertFalse(t.intersects(5000, 0));
    assertTrue(t.intersects(5000, -60000));
  }

  @Test(expected = IllegalArgumentException.class)
  public void invalidEndRejected() {
    SubtitleTrack.parse("1\n00:00:03,000 --> 00:00:01,000\nA");
  }

  @Test(expected = IllegalArgumentException.class)
  public void badTimeRejected() {
    SubtitleTrack.parse("1\n00:90:03,000 --> 00:91:01,000\nA");
  }

  @Test(expected = IllegalArgumentException.class)
  public void emptyRejected() {
    SubtitleTrack.parse("");
  }
}
