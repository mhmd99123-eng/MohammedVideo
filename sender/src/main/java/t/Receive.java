package t;
import android.app.Activity; import android.content.*; import android.database.Cursor; import android.net.Uri; import android.os.Bundle; import java.io.InputStream; import java.security.MessageDigest; import java.util.*;
public class Receive extends Activity {
  protected void onCreate(Bundle b) { super.onCreate(b);
    ArrayList<Uri> u = Intent.ACTION_SEND.equals(getIntent().getAction()) ? new ArrayList<>(List.of((Uri) getIntent().getParcelableExtra(Intent.EXTRA_STREAM))) : getIntent().getParcelableArrayListExtra(Intent.EXTRA_STREAM);
    for (Uri x : u) try (InputStream in = getContentResolver().openInputStream(x); Cursor c = getContentResolver().query(x, null, null, null, null)) {
      c.moveToFirst(); MessageDigest d = MessageDigest.getInstance("SHA-256"); byte[] k = new byte[65536]; for (int n; (n = in.read(k)) > 0;) d.update(k, 0, n);
      StringBuilder h = new StringBuilder(); for (byte y : d.digest()) h.append(String.format("%02x", y));
      android.util.Log.i("FAKE", "received " + c.getString(0) + " " + getContentResolver().getType(x) + " " + h);
    } catch (Exception e) { android.util.Log.i("FAKE", "receive failed " + e); }
  } }
