package com.mohammed.video;

import static org.junit.Assert.*;

import java.io.*;
import java.util.Random;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

public class VaultTest {
  @Rule public TemporaryFolder folder = new TemporaryFolder();

  private static byte[] sample(int seed) {
    byte[] b = new byte[3_000_017];
    new Random(seed).nextBytes(b);
    return b;
  }

  private Vault.Entry store(byte[] data, long expected) throws Exception {
    return Vault.store(
        folder.getRoot(), new ByteArrayInputStream(data), expected, "مقطع.mp4", "video/mp4", 5, null);
  }

  @Test
  public void keepsExactContentAndDescription() throws Exception {
    byte[] data = sample(1);
    Vault.Entry e = store(data, data.length);
    assertArrayEquals(data, java.nio.file.Files.readAllBytes(e.file.toPath()));
    Vault.Entry listed = Vault.list(folder.getRoot()).get(0);
    assertEquals("مقطع.mp4", listed.name);
    assertEquals("video/mp4", listed.mime);
    assertEquals(5, listed.taken);
  }

  @Test
  public void refusesShortCopyAndLeavesNothing() throws Exception {
    byte[] data = sample(2);
    assertThrows(Exception.class, () -> store(data, data.length + 1));
    assertEquals(0, folder.getRoot().list().length);
  }

  @Test
  public void refusesBrokenStreamAndLeavesNothing() {
    InputStream broken =
        new InputStream() {
          int n;

          @Override
          public int read() throws IOException {
            if (n++ > 100) throw new IOException("x");
            return 1;
          }

          @Override
          public int read(byte[] b, int o, int l) throws IOException {
            if (n++ > 2) throw new IOException("x");
            return l;
          }
        };
    assertThrows(
        Exception.class,
        () -> Vault.store(folder.getRoot(), broken, 0, "a", "video/mp4", 0, null));
    assertEquals(0, folder.getRoot().list().length);
  }

  @Test
  public void sameFileTwiceIsKeptOnce() throws Exception {
    byte[] data = sample(3);
    String first = store(data, data.length).id;
    assertEquals(first, store(data, data.length).id);
    assertEquals(1, Vault.list(folder.getRoot()).size());
  }

  @Test
  public void damagedOldCopyIsNotTrustedAsDuplicate() throws Exception {
    byte[] data = sample(4);
    Vault.Entry old = store(data, data.length);
    try (RandomAccessFile f = new RandomAccessFile(old.file, "rw")) {
      f.write(data[0] ^ 1);
    }
    assertNotEquals(old.id, store(data, data.length).id);
  }

  @Test
  public void cleanUpKeepsFinishedFilesEvenWithoutDescription() throws Exception {
    byte[] data = sample(5);
    Vault.Entry e = store(data, data.length);
    assertTrue(new File(e.file.getPath() + ".json").delete());
    assertTrue(new File(folder.getRoot(), "x.part").createNewFile());
    Vault.cleanUp(folder.getRoot());
    assertEquals(1, folder.getRoot().list().length);
    assertEquals(1, Vault.list(folder.getRoot()).size());
  }

  @Test
  public void idsCannotEscapeTheFolder() {
    assertFalse(Vault.validId("../last-crash.txt"));
    assertFalse(Vault.validId("a.json"));
    assertTrue(Vault.validId(java.util.UUID.randomUUID().toString()));
  }
}
