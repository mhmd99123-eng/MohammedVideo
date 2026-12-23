package com.mohammed.video;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;

/** Writes the original recording date into a new MP4, so the gallery keeps it in its old place. */
final class Mp4Date {
  /** MP4 counts seconds from 1904, not 1970. */
  private static final long EPOCH = 2_082_844_800L;

  private Mp4Date() {}

  /** Changes numbers in place only; nothing in the file moves. False if there is no header. */
  static boolean set(File file, long millis) throws IOException {
    if (millis <= 0) return false;
    try (RandomAccessFile f = new RandomAccessFile(file, "rw")) {
      long[] moov = find(f, 0, f.length(), "moov");
      long[] mvhd = moov == null ? null : find(f, moov[0], moov[1], "mvhd");
      if (mvhd == null) return false;
      long seconds = millis / 1000 + EPOCH;
      f.seek(mvhd[0]);
      boolean wide = f.readByte() == 1;
      f.seek(mvhd[0] + 4);
      for (int i = 0; i < 2; i++)
        if (wide) f.writeLong(seconds);
        else f.writeInt((int) seconds);
      return true;
    }
  }

  /** The start and end of what is inside the first box of this type, or null. */
  private static long[] find(RandomAccessFile f, long from, long to, String type)
      throws IOException {
    while (from + 8 <= to) {
      f.seek(from);
      long size = f.readInt() & 0xffffffffL;
      byte[] name = new byte[4];
      f.readFully(name);
      long header = 8;
      if (size == 1) {
        size = f.readLong();
        header = 16;
      } else if (size == 0) size = to - from;
      if (size < header || from + size > to) return null;
      if (type.equals(new String(name, java.nio.charset.StandardCharsets.ISO_8859_1)))
        return new long[] {from + header, from + size};
      from += size;
    }
    return null;
  }
}
