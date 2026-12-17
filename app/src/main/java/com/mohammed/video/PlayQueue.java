package com.mohammed.video;

import android.net.Uri;
import java.util.ArrayList;

/** The videos around the one being played, in the order the list showed them. Memory only. */
final class PlayQueue {
  static final class Item {
    final Uri uri;
    final String name;

    Item(Uri uri, String name) {
      this.uri = uri;
      this.name = name;
    }
  }

  private static ArrayList<Item> items = new ArrayList<>();

  private PlayQueue() {}

  static void set(ArrayList<Item> list) {
    items = list;
  }

  /** The video {@code step} places away from this one, or null at either end. */
  static Item near(Uri current, int step) {
    for (int i = 0; i < items.size(); i++)
      if (items.get(i).uri.equals(current))
        return i + step >= 0 && i + step < items.size() ? items.get(i + step) : null;
    return null;
  }
}
