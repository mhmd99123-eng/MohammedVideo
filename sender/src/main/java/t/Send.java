package t;
import android.app.Activity; import android.content.*; import android.database.Cursor; import android.net.Uri; import android.os.Bundle; import android.provider.MediaStore; import java.util.*;
public class Send extends Activity {
  protected void onCreate(Bundle b) { super.onCreate(b);
    ArrayList<Uri> u = new ArrayList<>();
    for (Uri t : new Uri[]{MediaStore.Video.Media.EXTERNAL_CONTENT_URI, MediaStore.Images.Media.EXTERNAL_CONTENT_URI})
      try (Cursor c = getContentResolver().query(t, new String[]{"_id"}, "_display_name LIKE 'share%'", null, null)) { while (c.moveToNext()) u.add(ContentUris.withAppendedId(t, c.getLong(0))); }
    android.util.Log.i("FAKE", "sending " + u);
    startActivity(new Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*").setClassName("com.mohammed.video", "com.mohammed.video.ImportActivity").putParcelableArrayListExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
    finish(); } }
