package com.mohammed.video;

import static org.junit.Assert.*;

import java.io.*;
import java.nio.file.Files;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

public class Mp4DateTest {
  @Rule public TemporaryFolder folder = new TemporaryFolder();

  private File mp4(boolean wide) throws Exception {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    DataOutputStream o = new DataOutputStream(bytes);
    o.writeInt(16);
    o.writeBytes("ftypisom");
    o.writeInt(0);
    // A media box with a 64-bit size, as long recordings have.
    o.writeInt(1);
    o.writeBytes("mdat");
    o.writeLong(20);
    o.writeInt(0x11223344);
    int header = wide ? 8 + 4 + 16 + 8 : 8 + 4 + 8 + 8;
    o.writeInt(8 + 12 + header);
    o.writeBytes("moov");
    o.writeInt(12);
    o.writeBytes("free");
    o.writeInt(7);
    o.writeInt(header);
    o.writeBytes("mvhd");
    o.writeInt(wide ? 1 << 24 : 0);
    o.write(new byte[wide ? 16 : 8]);
    o.writeLong(0x5566778899aabbccL);
    File f = folder.newFile();
    Files.write(f.toPath(), bytes.toByteArray());
    return f;
  }

  @Test
  public void changesOnlyTheTwoDates() throws Exception {
    long date = 1_700_000_000_000L, seconds = 1_700_000_000L + 2_082_844_800L;
    for (boolean wide : new boolean[] {false, true}) {
      File f = mp4(wide);
      byte[] before = Files.readAllBytes(f.toPath());
      assertTrue(Mp4Date.set(f, date));
      byte[] after = Files.readAllBytes(f.toPath());
      assertEquals(before.length, after.length);
      int size = wide ? 8 : 4, at = after.length - 8 - 2 * size;
      DataInputStream in = new DataInputStream(new ByteArrayInputStream(after, at, 2 * size));
      for (int i = 0; i < 2; i++)
        assertEquals(seconds, wide ? in.readLong() : in.readInt() & 0xffffffffL);
      for (int i = 0; i < after.length; i++)
        if (i < at || i >= at + 2 * size) assertEquals("byte " + i, before[i], after[i]);
    }
  }

  @Test
  public void leavesOtherFilesAlone() throws Exception {
    File f = folder.newFile();
    byte[] junk = "not a video at all, just text".getBytes();
    Files.write(f.toPath(), junk);
    assertFalse(Mp4Date.set(f, 1_700_000_000_000L));
    assertArrayEquals(junk, Files.readAllBytes(f.toPath()));
  }
}
