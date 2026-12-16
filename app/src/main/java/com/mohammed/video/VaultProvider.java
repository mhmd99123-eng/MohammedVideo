package com.mohammed.video;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.FileNotFoundException;

/** Read-only door used when sharing. Not exported: an app sees only a file shared with it. */
public final class VaultProvider extends ContentProvider {
  @Override
  public boolean onCreate() {
    return true;
  }

  private Vault.Entry entry(Uri uri) {
    return uri.getPathSegments().size() == 1
        ? Vault.find(getContext(), uri.getLastPathSegment())
        : null;
  }

  @Override
  public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
    Vault.Entry e = entry(uri);
    if (e == null) throw new FileNotFoundException("Not found");
    if (!"r".equals(mode)) throw new SecurityException("Read only");
    return ParcelFileDescriptor.open(e.file, ParcelFileDescriptor.MODE_READ_ONLY);
  }

  @Override
  public String getType(Uri uri) {
    Vault.Entry e = entry(uri);
    return e == null ? null : e.mime;
  }

  @Override
  public Cursor query(Uri uri, String[] columns, String where, String[] args, String order) {
    Vault.Entry e = entry(uri);
    if (columns == null) columns = new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
    MatrixCursor c = new MatrixCursor(columns, 1);
    if (e == null) return c;
    Object[] row = new Object[columns.length];
    for (int i = 0; i < columns.length; i++)
      switch (columns[i]) {
        case OpenableColumns.DISPLAY_NAME -> row[i] = e.name;
        case OpenableColumns.SIZE -> row[i] = e.size;
        case "mime_type" -> row[i] = e.mime;
        default -> row[i] = null;
      }
    c.addRow(row);
    return c;
  }

  @Override
  public Uri insert(Uri uri, ContentValues values) {
    throw new UnsupportedOperationException();
  }

  @Override
  public int delete(Uri uri, String where, String[] args) {
    throw new UnsupportedOperationException();
  }

  @Override
  public int update(Uri uri, ContentValues values, String where, String[] args) {
    throw new UnsupportedOperationException();
  }
}
