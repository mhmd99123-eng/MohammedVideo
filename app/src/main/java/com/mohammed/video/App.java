package com.mohammed.video;

import android.app.Application;
import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;

/** Saves the last crash so the next launch can show it instead of failing silently. */
public final class App extends Application {
  static File crashFile(android.content.Context c) {
    return new File(c.getFilesDir(), "last-crash.txt");
  }

  private String version() {
    try {
      return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
    } catch (Exception e) {
      return "?";
    }
  }

  @Override
  public void onCreate() {
    super.onCreate();
    Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
    Thread.setDefaultUncaughtExceptionHandler(
        (thread, error) -> {
          try (PrintWriter out = new PrintWriter(new FileWriter(crashFile(this)))) {
            out.println("MohammedVideo " + version() + " · Android " + android.os.Build.VERSION.RELEASE
                + " · " + android.os.Build.MODEL);
            out.println("Thread: " + thread.getName());
            error.printStackTrace(out);
          } catch (Exception ignored) {
          }
          if (previous != null) previous.uncaughtException(thread, error);
        });
  }
}
