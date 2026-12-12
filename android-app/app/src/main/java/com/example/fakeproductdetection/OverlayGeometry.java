package com.example.fakeproductdetection;

public final class OverlayGeometry {

    private OverlayGeometry() {
    }

    public static float[] fitCenterBounds(
            float imageWidth, float imageHeight,
            float contentLeft, float contentTop,
            float contentWidth, float contentHeight) {
        float scale = Math.min(contentWidth / imageWidth, contentHeight / imageHeight);
        float width = imageWidth * scale;
        float height = imageHeight * scale;
        float left = contentLeft + (contentWidth - width) / 2f;
        float top = contentTop + (contentHeight - height) / 2f;
        return new float[] {left, top, left + width, top + height};
    }

    public static float[] mapNormalizedBounds(
            float[] imageBounds, float x, float y, float width, float height) {
        float imageWidth = imageBounds[2] - imageBounds[0];
        float imageHeight = imageBounds[3] - imageBounds[1];
        return new float[] {
                imageBounds[0] + x * imageWidth,
                imageBounds[1] + y * imageHeight,
                imageBounds[0] + (x + width) * imageWidth,
                imageBounds[1] + (y + height) * imageHeight
        };
    }
}
