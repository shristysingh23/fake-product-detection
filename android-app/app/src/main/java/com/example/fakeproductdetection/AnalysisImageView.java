package com.example.fakeproductdetection;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

public final class AnalysisImageView extends View {

    public static final String OCR = "OCR";
    public static final String BARCODE = "BARCODE";
    public static final String LOGO = "LOGO";
    public static final String PACKAGING = "PACKAGING";

    public static final class EvidenceBox {
        public final String layer;
        public final RectF normalizedBounds;
        public final String label;
        public final String details;

        public EvidenceBox(String layer, RectF normalizedBounds,
                String label, String details) {
            this.layer = layer;
            this.normalizedBounds = new RectF(normalizedBounds);
            this.label = label;
            this.details = details;
        }
    }

    public interface OnEvidenceSelectedListener {
        void onEvidenceSelected(EvidenceBox evidence);
    }

    private final Paint imagePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final List<EvidenceBox> boxes = new ArrayList<>();
    private final RectF imageBounds = new RectF();
    private Bitmap bitmap;
    private boolean showOverlays = true;
    private boolean showOcr = true;
    private boolean showBarcode = true;
    private boolean showLogo = true;
    private boolean showPackaging = true;
    private EvidenceBox selected;
    private OnEvidenceSelectedListener selectionListener;

    public AnalysisImageView(Context context) {
        super(context);
        setLayerType(View.LAYER_TYPE_SOFTWARE, null);
        setContentDescription("Scanned product with visual evidence overlays");
        labelPaint.setColor(Color.WHITE);
        labelPaint.setTextSize(34);
        labelPaint.setShadowLayer(3, 1, 1, Color.BLACK);
    }

    public void setBitmap(Bitmap bitmap) {
        this.bitmap = bitmap;
        invalidate();
    }

    public void setEvidence(List<EvidenceBox> evidence) {
        boxes.clear();
        if (evidence != null) {
            boxes.addAll(evidence);
        }
        selected = null;
        invalidate();
    }

    public void setLayerVisible(String layer, boolean visible) {
        if (OCR.equals(layer)) {
            showOcr = visible;
        } else if (BARCODE.equals(layer)) {
            showBarcode = visible;
        } else if (LOGO.equals(layer)) {
            showLogo = visible;
        } else if (PACKAGING.equals(layer)) {
            showPackaging = visible;
        }
        invalidate();
    }

    public void setOverlaysVisible(boolean visible) {
        showOverlays = visible;
        invalidate();
    }

    public void setOnEvidenceSelectedListener(OnEvidenceSelectedListener listener) {
        selectionListener = listener;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(Color.WHITE);
        if (bitmap == null || bitmap.isRecycled()) {
            return;
        }

        float availableWidth = getWidth() - getPaddingLeft() - getPaddingRight();
        float availableHeight = getHeight() - getPaddingTop() - getPaddingBottom();
        float[] fittedBounds = OverlayGeometry.fitCenterBounds(
                bitmap.getWidth(), bitmap.getHeight(),
                getPaddingLeft(), getPaddingTop(), availableWidth, availableHeight);
        imageBounds.set(fittedBounds[0], fittedBounds[1], fittedBounds[2], fittedBounds[3]);
        canvas.drawBitmap(bitmap, null, imageBounds, imagePaint);

        if (!showOverlays) {
            return;
        }
        for (EvidenceBox box : boxes) {
            if (!isVisible(box.layer)) {
                continue;
            }
            RectF bounds = toViewBounds(box.normalizedBounds);
            int color = colorFor(box.layer);
            fillPaint.setColor((color & 0x00ffffff) | 0x30000000);
            fillPaint.setStyle(Paint.Style.FILL);
            canvas.drawRect(bounds, fillPaint);
            strokePaint.setColor(color);
            strokePaint.setStyle(Paint.Style.STROKE);
            float density = getResources().getDisplayMetrics().density;
            strokePaint.setStrokeWidth(density * (box == selected ? 3f : 2f));
            canvas.drawRect(bounds, strokePaint);
            if (box == selected && box.label != null && !box.label.isEmpty()) {
                canvas.drawText(box.label, bounds.left + 5, bounds.top + 34, labelPaint);
            }
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() != MotionEvent.ACTION_UP || !showOverlays) {
            return true;
        }
        for (int index = boxes.size() - 1; index >= 0; index--) {
            EvidenceBox box = boxes.get(index);
            if (isVisible(box.layer) && toViewBounds(box.normalizedBounds)
                    .contains(event.getX(), event.getY())) {
                selected = box;
                invalidate();
                if (selectionListener != null) {
                    selectionListener.onEvidenceSelected(box);
                }
                performClick();
                return true;
            }
        }
        return true;
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    private RectF toViewBounds(RectF normalized) {
        float[] bounds = OverlayGeometry.mapNormalizedBounds(
                new float[] {imageBounds.left, imageBounds.top, imageBounds.right, imageBounds.bottom},
                normalized.left, normalized.top, normalized.width(), normalized.height());
        return new RectF(bounds[0], bounds[1], bounds[2], bounds[3]);
    }

    private boolean isVisible(String layer) {
        return (OCR.equals(layer) && showOcr)
                || (BARCODE.equals(layer) && showBarcode)
                || (LOGO.equals(layer) && showLogo)
                || (PACKAGING.equals(layer) && showPackaging);
    }

    private int colorFor(String layer) {
        if (OCR.equals(layer)) {
            return Color.rgb(40, 160, 80);
        }
        if (BARCODE.equals(layer)) {
            return Color.rgb(40, 105, 220);
        }
        if (LOGO.equals(layer)) {
            return Color.rgb(238, 145, 35);
        }
        return Color.rgb(145, 80, 190);
    }
}
