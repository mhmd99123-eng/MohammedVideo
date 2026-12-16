package com.mohammed.video;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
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

  /** Closes the private folder as soon as none of our screens is visible. */
  private static final class AutoLock implements ActivityLifecycleCallbacks {
    private int visible;

    @Override
    public void onActivityStarted(Activity a) {
      visible++;
    }

    @Override
    public void onActivityStopped(Activity a) {
      visible--;
      if (visible <= 0 && !a.isChangingConfigurations()) Vault.unlocked = false;
    }

    @Override
    public void onActivityCreated(Activity a, Bundle b) {}

    @Override
    public void onActivityResumed(Activity a) {}

    @Override
    public void onActivityPaused(Activity a) {}

    @Override
    public void onActivitySaveInstanceState(Activity a, Bundle b) {}

    @Override
    public void onActivityDestroyed(Activity a) {}
  }

  @Override
  public void onCreate() {
    super.onCreate();
    registerActivityLifecycleCallbacks(new AutoLock());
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
