package com.example.fakeproductdetection;

import static org.junit.Assert.assertArrayEquals;

import org.junit.Test;

public class OverlayGeometryTest {

    @Test
    public void mapsNormalizedEvidenceWithinLetterboxedImageBounds() {
        float[] image = OverlayGeometry.fitCenterBounds(100, 200, 0, 0, 300, 200);
        float[] region = OverlayGeometry.mapNormalizedBounds(image, 0.25f, 0.5f, 0.5f, 0.25f);

        assertArrayEquals(new float[] {100, 0, 200, 200}, image, 0.001f);
        assertArrayEquals(new float[] {125, 100, 175, 150}, region, 0.001f);
    }
}
