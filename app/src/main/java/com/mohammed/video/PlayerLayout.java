package com.mohammed.video;

final class PlayerLayout {
  private PlayerLayout() {}

  static int[] videoSize(
      int viewportWidth, int viewportHeight, int width, int height, boolean crop) {
    double widthScale = viewportWidth / (double) width;
    double heightScale = viewportHeight / (double) height;
    double scale = crop ? Math.max(widthScale, heightScale) : Math.min(widthScale, heightScale);
    return new int[] {
      Math.max(1, (int) Math.round(width * scale)), Math.max(1, (int) Math.round(height * scale))
    };
  }

  static int clampPosition(long position, int duration) {
    return (int) Math.max(0L, Math.min(Math.max(0, duration), position));
  }
}
