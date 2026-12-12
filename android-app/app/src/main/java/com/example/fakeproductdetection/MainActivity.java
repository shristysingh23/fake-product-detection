package com.example.fakeproductdetection;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.media.ExifInterface;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.button.MaterialButton;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.RequestBody;
import okhttp3.ResponseBody;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;
import retrofit2.Retrofit;

public class MainActivity extends AppCompatActivity {

    private static final String TAG = "VerifyX";
    private static final String HISTORY_PREFS = "verifyx_history";
    private static final String HISTORY_KEY = "items";
    private static final int MAX_HISTORY_ITEMS = 30;
    private static final int BLUE = Color.rgb(36, 87, 214);
    private static final int NAVY = Color.rgb(20, 33, 61);
    private static final int MUTED = Color.rgb(100, 116, 139);
    private static final int SURFACE = Color.rgb(246, 248, 252);
    private static final int BORDER = Color.rgb(229, 234, 242);
    private static final int SOFT_BLUE = Color.rgb(234, 241, 255);

    private enum Screen {
        HOME, SCAN, HISTORY, PRODUCTS, PROFILE, RESULT, PRODUCT_DETAIL
    }

    private final ArrayDeque<Screen> navigationStack = new ArrayDeque<>();
    private final ArrayList<JSONObject> products = new ArrayList<>();
    private final Set<Long> requestedVersions = new HashSet<>();
    private final Map<Long, JSONArray> versionsByProduct = new HashMap<>();
    private final Map<Long, String> versionErrors = new HashMap<>();
    private final Map<Long, Long> referenceImageByProduct = new HashMap<>();
    private final Map<Long, Bitmap> referenceBitmaps = new HashMap<>();
    private final Set<Long> requestedProductImages = new HashSet<>();

    private ApiService apiService;
    private ActivityResultLauncher<String> galleryPicker;
    private ActivityResultLauncher<Intent> cameraLauncher;
    private BottomNavigationView bottomNavigation;
    private FrameLayout screenContainer;
    private LinearLayout screenContent;
    private LinearLayout historyList;
    private LinearLayout productList;
    private ImageView productDetailImage;
    private OnBackPressedCallback backCallback;

    private Screen currentScreen = Screen.HOME;
    private int activeTab = R.id.navigation_home;
    private String selectedImagePath;
    private String selectedMimeType = "image/jpeg";
    private String analysisStatus;
    private boolean analysisRunning;
    private String currentResponse;
    private String currentScanPath;
    private JSONObject selectedProduct;
    private JSONArray scanHistory;
    private String historySearch = "";
    private String historyFilter = "All results";
    private String productSearch = "";
    private String brandFilter = "All brands";
    private boolean productsLoaded;
    private boolean productsLoading;
    private String productLoadError;
    private boolean referenceInventoryLoaded;
    private boolean referenceInventoryLoading;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setContentView(R.layout.activity_main);
        screenContainer = findViewById(R.id.screenContainer);
        bottomNavigation = findViewById(R.id.bottomNavigation);
        scanHistory = readHistory();
        galleryPicker = registerForActivityResult(
                new ActivityResultContracts.GetContent(), this::handleGalleryResult);
        cameraLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(), this::handleCameraResult);

        OkHttpClient client = new OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .writeTimeout(120, TimeUnit.SECONDS)
                .build();
        Retrofit retrofit = new Retrofit.Builder()
                .baseUrl(BuildConfig.BACKEND_BASE_URL)
                .client(client)
                .build();
        apiService = retrofit.create(ApiService.class);

        bottomNavigation.setOnItemSelectedListener(item -> {
            activeTab = item.getItemId();
            navigationStack.clear();
            if (activeTab == R.id.navigation_scan) {
                currentScreen = Screen.SCAN;
            } else if (activeTab == R.id.navigation_history) {
                currentScreen = Screen.HISTORY;
            } else if (activeTab == R.id.navigation_products) {
                currentScreen = Screen.PRODUCTS;
            } else if (activeTab == R.id.navigation_profile) {
                currentScreen = Screen.PROFILE;
            } else {
                currentScreen = Screen.HOME;
            }
            renderScreen();
            updateBackCallback();
            return true;
        });

        backCallback = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                if (!navigationStack.isEmpty()) {
                    currentScreen = navigationStack.pop();
                    renderScreen();
                    updateBackCallback();
                }
            }
        };
        getOnBackPressedDispatcher().addCallback(this, backCallback);
        renderScreen();
    }

    private void updateBackCallback() {
        backCallback.setEnabled(!navigationStack.isEmpty());
    }

    private void navigate(Screen screen) {
        navigationStack.push(currentScreen);
        currentScreen = screen;
        renderScreen();
        updateBackCallback();
    }

    private void renderScreen() {
        screenContainer.removeAllViews();
        View page;
        switch (currentScreen) {
            case SCAN:
                page = renderScan();
                break;
            case HISTORY:
                page = renderHistory();
                break;
            case PRODUCTS:
                page = renderProducts();
                break;
            case PROFILE:
                page = renderProfile();
                break;
            case RESULT:
                page = renderResult();
                break;
            case PRODUCT_DETAIL:
                page = renderProductDetail();
                break;
            case HOME:
            default:
                page = renderHome();
                break;
        }
        screenContainer.addView(page);
        if (currentScreen == Screen.PRODUCTS && !productsLoaded && !productsLoading
                && productLoadError == null) {
            loadProducts(0);
        }
    }

    private View renderHome() {
        LinearLayout page = createPage("Your everyday product check",
                "Identify packaging with a little more confidence.");

        LinearLayout welcome = card();
        addText(welcome, greeting() + ",", 15, MUTED, false);
        addText(welcome, "Welcome to VerifyX", 24, NAVY, true);
        addText(welcome, "Compare product packaging with available reference information.",
                14, MUTED, false);
        screenContent.addView(welcome, withBottomMargin(16));

        addButton(screenContent, "Scan a product", true,
                () -> selectTab(R.id.navigation_scan));

        LinearLayout metrics = new LinearLayout(this);
        metrics.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout scans = card();
        addText(scans, String.valueOf(getTotalScans()), 24, NAVY, true);
        addText(scans, "Total scans", 13, MUTED, false);
        LinearLayout saved = card();
        addText(saved, String.valueOf(scanHistory.length()), 24, NAVY, true);
        addText(saved, "Recent activity", 13, MUTED, false);
        LinearLayout.LayoutParams metricParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        metricParams.setMarginEnd(dp(8));
        metrics.addView(scans, metricParams);
        LinearLayout.LayoutParams secondMetric = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        secondMetric.setMarginStart(dp(8));
        metrics.addView(saved, secondMetric);
        screenContent.addView(metrics, withBottomMargin(24));

        addSectionTitle(screenContent, "Recently scanned");
        if (scanHistory.length() == 0) {
            addEmptyState(screenContent, "Your scans will appear here",
                    "Choose an image to start your first product check.");
        } else {
            int limit = Math.min(3, scanHistory.length());
            for (int i = 0; i < limit; i++) {
                JSONObject record = scanHistory.optJSONObject(i);
                if (record != null) {
                    addHistoryCard(screenContent, record);
                }
            }
            addTextButton(screenContent, "View scan history",
                    () -> selectTab(R.id.navigation_history));
        }

        addSectionTitle(screenContent, "Explore the catalog");
        LinearLayout catalogCard = card();
        addText(catalogCard, "Supported products", 17, NAVY, true);
        addText(catalogCard, "Browse product references available from VerifyX.",
                13, MUTED, false);
        addButton(catalogCard, "Browse products", false,
                () -> selectTab(R.id.navigation_products));
        screenContent.addView(catalogCard, withBottomMargin(16));

        LinearLayout infoCard = card();
        addText(infoCard, "What a scan can tell you", 16, NAVY, true);
        addText(infoCard,
                "VerifyX helps identify a product from packaging text and visual references. "
                        + "A match or visual assessment is not proof of authenticity.",
                13, MUTED, false);
        screenContent.addView(infoCard, withBottomMargin(12));
        return page;
    }

    private View renderScan() {
        LinearLayout page = createPage("Scan a product",
                "Choose a clear photo of the product packaging.");

        LinearLayout instructions = card();
        addText(instructions, "For the clearest results", 16, NAVY, true);
        addText(instructions,
                "Keep the brand and product name in focus, use good lighting, and include "
                        + "the full front of the package when possible.",
                13, MUTED, false);
        screenContent.addView(instructions, withBottomMargin(16));

        if (selectedImagePath != null) {
            ImageView preview = new ImageView(this);
            preview.setScaleType(ImageView.ScaleType.CENTER_CROP);
            preview.setImageBitmap(BitmapFactory.decodeFile(selectedImagePath));
            preview.setBackground(background(Color.WHITE, 20, BORDER));
            preview.setClipToOutline(true);
            screenContent.addView(preview, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(230)));

            LinearLayout actions = new LinearLayout(this);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            MaterialButton replace = button("Replace image", false, this::showImageChoices);
            MaterialButton remove = button("Remove", false, () -> {
                selectedImagePath = null;
                analysisStatus = null;
                renderScreen();
            });
            LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, dp(50), 1f);
            half.setMarginEnd(dp(6));
            actions.addView(replace, half);
            LinearLayout.LayoutParams halfSecond = new LinearLayout.LayoutParams(0, dp(50), 1f);
            halfSecond.setMarginStart(dp(6));
            actions.addView(remove, halfSecond);
            screenContent.addView(actions, withBottomMargin(12));
            addButton(screenContent, analysisRunning ? "Analyzing packaging..." : "Analyze product",
                    true, this::uploadSelectedImage);
            if (analysisRunning) {
                ProgressBar progress = new ProgressBar(this);
                LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(
                        dp(32), dp(32));
                progressParams.gravity = Gravity.CENTER_HORIZONTAL;
                progressParams.topMargin = dp(12);
                screenContent.addView(progress, progressParams);
            }
        } else {
            LinearLayout chooser = card();
            chooser.setGravity(Gravity.CENTER);
            ImageView imageIcon = new ImageView(this);
            imageIcon.setImageResource(R.drawable.ic_scan);
            imageIcon.setImageTintList(android.content.res.ColorStateList.valueOf(BLUE));
            chooser.addView(imageIcon, new LinearLayout.LayoutParams(dp(42), dp(42)));
            addText(chooser, "Add a product photo", 18, NAVY, true);
            addText(chooser, "Take a picture or choose one from your gallery.",
                    13, MUTED, false);
            screenContent.addView(chooser, withBottomMargin(12));
            addButton(screenContent, "Take photo", true, this::takePhoto);
            addButton(screenContent, "Choose from gallery", false, this::openGallery);
        }

        if (analysisStatus != null && !analysisStatus.isEmpty()) {
            TextView status = text(analysisStatus, 13,
                    analysisRunning ? MUTED : getColor(R.color.warning), false);
            status.setPadding(dp(4), dp(10), dp(4), dp(8));
            screenContent.addView(status);
        }
        return page;
    }

    private View renderResult() {
        JSONObject data = parseJson(currentResponse);
        LinearLayout page = createPage("Analysis result",
                "Product identification and visual evidence");
        if (data == null) {
            addEmptyState(screenContent, "No analysis to show",
                    "Scan a product image to view its analysis.");
            addButton(screenContent, "Scan a product", true,
                    () -> selectTab(R.id.navigation_scan));
            return page;
        }

        addEvidenceImage(data.optJSONObject("visualEvidence"));

        String brand = valueOr(data.optString("brand"), "Unknown brand");
        String product = valueOr(data.optString("product"), "Not identified");
        String status = valueOr(data.optString("status"), "INCONCLUSIVE");
        String readableStatus = status.replace('_', ' ');

        LinearLayout identification = card();
        addEyebrow(identification, "PRODUCT IDENTIFICATION");
        addText(identification, product, 20, NAVY, true);
        addText(identification, brand, 14, MUTED, false);
        TextView statusText = text(readableStatus, 13,
                "IDENTIFIED".equalsIgnoreCase(status) ? getColor(R.color.success) : BLUE, true);
        statusText.setPadding(dp(12), dp(8), dp(12), dp(8));
        statusText.setBackground(background(SOFT_BLUE, 14, SOFT_BLUE));
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusParams.topMargin = dp(12);
        identification.addView(statusText, statusParams);
        screenContent.addView(identification, withBottomMargin(12));

        JSONObject visual = data.optJSONObject("visualDetection");
        if (visual != null) {
            LinearLayout visualCard = card();
            addEyebrow(visualCard, "VISUAL ASSESSMENT");
            String outcome = valueOr(visual.optString("outcome"), "INCONCLUSIVE")
                    .replace('_', ' ');
            addText(visualCard, outcome, 18, NAVY, true);
            String explanation = visual.optString("explanation", "");
            if (!explanation.isEmpty()) {
                addText(visualCard, explanation, 13, MUTED, false);
            }
            JSONArray matches = data.optJSONArray("visualMatches");
            if (matches != null && matches.length() > 0) {
                JSONObject match = matches.optJSONObject(0);
                if (match != null && !match.isNull("similarityScore")) {
                    double similarity = match.optDouble("similarityScore", Double.NaN);
                    if (!Double.isNaN(similarity)) {
                        addText(visualCard,
                                "Visual similarity (cosine): "
                                        + String.format(Locale.getDefault(), "%.2f", similarity),
                                13, NAVY, false);
                    }
                }
            }
            screenContent.addView(visualCard, withBottomMargin(12));
        }

        LinearLayout warning = card();
        warning.setBackground(background(Color.rgb(255, 248, 235), 18,
                Color.rgb(255, 234, 199)));
        addText(warning, "Important", 15, Color.rgb(125, 75, 0), true);
        addText(warning,
                "Product identification and visual similarity do not verify authenticity. "
                        + "Treat this result as preliminary information.",
                13, Color.rgb(125, 75, 0), false);
        screenContent.addView(warning, withBottomMargin(12));

        String generalExplanation = data.optString("explanation", "");
        if (!generalExplanation.isEmpty()) {
            LinearLayout explanationCard = card();
            addEyebrow(explanationCard, "EXPLANATION");
            addText(explanationCard, generalExplanation, 14, NAVY, false);
            screenContent.addView(explanationCard, withBottomMargin(12));
        }

        addVisualEvidenceCards(data.optJSONObject("visualEvidence"),
                data.optJSONArray("extractedText"));
        addWarnings(data);
        addButton(screenContent, "Scan another product", true,
                () -> selectTab(R.id.navigation_scan));
        return page;
    }

    private void addDetectedText(JSONArray extractedText) {
        if (extractedText == null || extractedText.length() == 0) {
            return;
        }
        LinearLayout textCard = card();
        addEyebrow(textCard, "PACKAGING TEXT");
        int limit = Math.min(extractedText.length(), 8);
        for (int i = 0; i < limit; i++) {
            JSONObject item = extractedText.optJSONObject(i);
            if (item != null) {
                String detected = item.optString("text", "");
                if (!detected.isEmpty()) {
                    addText(textCard, detected, 14, NAVY, false);
                }
            }
        }
        screenContent.addView(textCard, withBottomMargin(12));
    }

    private void addWarnings(JSONObject data) {
        JSONArray errors = data.optJSONArray("processingErrors");
        if (errors == null || errors.length() == 0) {
            return;
        }
        LinearLayout errorCard = card();
        addEyebrow(errorCard, "PROCESSING NOTES");
        for (int i = 0; i < errors.length(); i++) {
            String error = errors.optString(i, "");
            if (!error.isEmpty()) {
                addText(errorCard, error, 13, MUTED, false);
            }
        }
        screenContent.addView(errorCard, withBottomMargin(12));
    }

    private void addEvidenceImage(JSONObject evidence) {
        if (currentScanPath == null || !new File(currentScanPath).exists()) {
            addEmptyState(screenContent, "Scanned image unavailable",
                    "The saved image could not be loaded for visual inspection.");
            return;
        }
        Bitmap bitmap = loadOrientedBitmap(currentScanPath);
        if (bitmap == null) {
            addEmptyState(screenContent, "Scanned image unavailable",
                    "The saved image could not be decoded.");
            return;
        }

        AnalysisImageView imageView = new AnalysisImageView(this);
        imageView.setPadding(dp(6), dp(6), dp(6), dp(6));
        imageView.setBackground(background(Color.WHITE, 18, BORDER));
        imageView.setBitmap(bitmap);
        List<AnalysisImageView.EvidenceBox> boxes = evidenceBoxes(evidence);
        imageView.setEvidence(boxes);
        screenContent.addView(imageView, withHeight(250, 8));

        TextView selectedEvidence = text(
                boxes.isEmpty()
                        ? "No regions could be highlighted from the available evidence."
                        : "Tap a highlighted region to inspect its evidence.",
                13, MUTED, false);
        selectedEvidence.setPadding(dp(4), dp(5), dp(4), dp(8));
        imageView.setOnEvidenceSelectedListener(item -> selectedEvidence.setText(
                item.label + (item.details.isEmpty() ? "" : "\n" + item.details)));
        screenContent.addView(selectedEvidence);
        addEvidenceToggles(imageView);
    }

    private Bitmap loadOrientedBitmap(String path) {
        Bitmap bitmap = BitmapFactory.decodeFile(path);
        if (bitmap == null) {
            return null;
        }
        try {
            ExifInterface exif = new ExifInterface(path);
            int orientation = exif.getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            Matrix transform = new Matrix();
            switch (orientation) {
                case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                    transform.setScale(-1, 1);
                    break;
                case ExifInterface.ORIENTATION_ROTATE_180:
                    transform.setRotate(180);
                    break;
                case ExifInterface.ORIENTATION_FLIP_VERTICAL:
                    transform.setScale(1, -1);
                    break;
                case ExifInterface.ORIENTATION_TRANSPOSE:
                    transform.setRotate(90);
                    transform.postScale(-1, 1);
                    break;
                case ExifInterface.ORIENTATION_ROTATE_90:
                    transform.setRotate(90);
                    break;
                case ExifInterface.ORIENTATION_TRANSVERSE:
                    transform.setRotate(270);
                    transform.postScale(-1, 1);
                    break;
                case ExifInterface.ORIENTATION_ROTATE_270:
                    transform.setRotate(270);
                    break;
                default:
                    return bitmap;
            }
            return Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(),
                    bitmap.getHeight(), transform, true);
        } catch (IOException exception) {
            Log.w(TAG, "Could not read the scan image orientation", exception);
            return bitmap;
        }
    }

    private List<AnalysisImageView.EvidenceBox> evidenceBoxes(JSONObject evidence) {
        List<AnalysisImageView.EvidenceBox> boxes = new ArrayList<>();
        if (evidence == null) {
            return boxes;
        }
        JSONObject dimensions = evidence.optJSONObject("imageDimensions");
        JSONObject ocr = evidence.optJSONObject("ocr");
        addEvidenceBoxes(boxes, ocr == null ? null : ocr.optJSONArray("regions"),
                dimensions, AnalysisImageView.OCR, "text");
        JSONObject barcode = evidence.optJSONObject("barcode");
        addEvidenceBoxes(boxes, barcode == null ? null : barcode.optJSONArray("detections"),
                dimensions, AnalysisImageView.BARCODE, "value");
        JSONObject logo = evidence.optJSONObject("logo");
        addEvidenceBoxes(boxes, logo == null ? null : logo.optJSONArray("detections"),
                dimensions, AnalysisImageView.LOGO, "findings");
        JSONObject packaging = evidence.optJSONObject("packaging");
        addEvidenceBoxes(boxes,
                packaging == null ? null : packaging.optJSONArray("differenceRegions"),
                dimensions, AnalysisImageView.PACKAGING, "description");
        return boxes;
    }

    private void addEvidenceBoxes(List<AnalysisImageView.EvidenceBox> boxes,
            JSONArray regions, JSONObject dimensions, String layer, String labelKey) {
        if (regions == null) {
            return;
        }
        for (int index = 0; index < regions.length(); index++) {
            JSONObject region = regions.optJSONObject(index);
            if (region == null) {
                continue;
            }
            RectF bounds = normalizedBounds(region, dimensions);
            if (bounds == null) {
                continue;
            }
            String label = region.optString(labelKey, "");
            if (AnalysisImageView.LOGO.equals(layer)) {
                label = "Logo";
            }
            String details;
            if (AnalysisImageView.OCR.equals(layer)) {
                double confidence = region.optDouble("confidence", Double.NaN);
                details = Double.isNaN(confidence)
                        ? "OCR text region"
                        : String.format(Locale.getDefault(), "OCR confidence: %.0f%%",
                                confidence * 100.0);
            } else if (AnalysisImageView.BARCODE.equals(layer)) {
                details = region.optString("type", "Barcode") + " - "
                        + region.optString("catalogueMatch", "NOT_AVAILABLE");
            } else if (AnalysisImageView.LOGO.equals(layer)) {
                if (region.has("detectedText")) {
                    details = "OCR localized brand text: "
                            + region.optString("detectedText")
                            + ". The graphic logo was not compared.";
                } else {
                    details = "Reference image "
                            + region.optString("referenceImageId", "unavailable")
                            + ", similarity "
                            + region.optString("structuralSimilarity", "unavailable");
                }
            } else {
                details = region.optString("severity", "Difference")
                        + " - " + region.optString("referenceImageId", "Reference unavailable");
            }
            boxes.add(new AnalysisImageView.EvidenceBox(layer, bounds, label, details));
        }
    }

    private RectF normalizedBounds(JSONObject region, JSONObject dimensions) {
        JSONObject box = region.optJSONObject("normalizedBox");
        if (box == null && region.has("x") && region.has("y")) {
            box = region;
        }
        float x;
        float y;
        float width;
        float height;
        if (box != null && box.has("width") && box.has("height")) {
            x = (float) box.optDouble("x", -1);
            y = (float) box.optDouble("y", -1);
            width = (float) box.optDouble("width", -1);
            height = (float) box.optDouble("height", -1);
        } else {
            JSONObject pixels = region.optJSONObject("boundingBox");
            if (pixels == null || dimensions == null) {
                return null;
            }
            float imageWidth = (float) dimensions.optDouble("width", 0);
            float imageHeight = (float) dimensions.optDouble("height", 0);
            if (imageWidth <= 0 || imageHeight <= 0) {
                return null;
            }
            x = (float) pixels.optDouble("x", -1) / imageWidth;
            y = (float) pixels.optDouble("y", -1) / imageHeight;
            width = (float) pixels.optDouble("width", -1) / imageWidth;
            height = (float) pixels.optDouble("height", -1) / imageHeight;
        }
        if (x < 0 || y < 0 || width <= 0 || height <= 0
                || x + width > 1.01f || y + height > 1.01f) {
            return null;
        }
        return new RectF(x, y, Math.min(1f, x + width), Math.min(1f, y + height));
    }

    private void addEvidenceToggles(AnalysisImageView imageView) {
        String[] layers = {
                AnalysisImageView.OCR,
                AnalysisImageView.BARCODE,
                AnalysisImageView.LOGO,
                AnalysisImageView.PACKAGING
        };
        String[] titles = {"OCR", "Barcode", "Logo", "Packaging differences"};
        boolean[] visible = {true, true, true, true};
        for (int row = 0; row < 2; row++) {
            LinearLayout toggleRow = new LinearLayout(this);
            for (int column = 0; column < 2; column++) {
                int index = row * 2 + column;
                MaterialButton toggle = button(titles[index] + ": ON", false, () -> { });
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                        0, dp(44), 1f);
                if (column == 1) {
                    params.setMarginStart(dp(8));
                }
                toggleRow.addView(toggle, params);
                toggle.setOnClickListener(view -> {
                    visible[index] = !visible[index];
                    toggle.setText(titles[index] + (visible[index] ? ": ON" : ": OFF"));
                    imageView.setLayerVisible(layers[index], visible[index]);
                });
            }
            screenContent.addView(toggleRow, withBottomMargin(5));
        }
        boolean[] overlaysVisible = {true};
        MaterialButton originalToggle = button("View original image", false, () -> { });
        originalToggle.setOnClickListener(view -> {
            overlaysVisible[0] = !overlaysVisible[0];
            imageView.setOverlaysVisible(overlaysVisible[0]);
            originalToggle.setText(overlaysVisible[0]
                    ? "View original image" : "Show analysis overlays");
        });
        screenContent.addView(originalToggle, withHeight(52, 4));
    }

    private void addVisualEvidenceCards(JSONObject evidence, JSONArray legacyText) {
        if (evidence == null) {
            addDetectedText(legacyText);
            addEmptyState(screenContent, "Visual evidence unavailable",
                    "This scan response did not include visual analysis details.");
            return;
        }
        JSONObject ocr = evidence.optJSONObject("ocr");
        LinearLayout ocrCard = card();
        addEyebrow(ocrCard, "OCR ANALYSIS");
        JSONArray regions = ocr == null ? null : ocr.optJSONArray("regions");
        addText(ocrCard, "Status: " + evidenceStatus(ocr), 13, MUTED, false);
        addText(ocrCard, "Detected text regions: "
                + (regions == null ? 0 : regions.length()), 13, NAVY, false);
        if (regions != null) {
            for (int index = 0; index < regions.length(); index++) {
                JSONObject region = regions.optJSONObject(index);
                if (region != null) {
                    double confidence = region.optDouble("confidence", Double.NaN);
                    String suffix = Double.isNaN(confidence) ? ""
                            : String.format(Locale.getDefault(), " (%.0f%%)",
                                    confidence * 100.0);
                    addText(ocrCard, region.optString("text", "") + suffix,
                            13, NAVY, false);
                }
            }
        } else {
            addDetectedText(legacyText);
        }
        JSONArray fields = ocr == null ? null : ocr.optJSONArray("fieldComparisons");
        if (fields != null) {
            for (int index = 0; index < fields.length(); index++) {
                JSONObject item = fields.optJSONObject(index);
                if (item != null) {
                    addText(ocrCard, item.optString("field", "Reference field")
                        + ": " + item.optString("status", "NOT_AVAILABLE")
                        + " (expected " + item.optString("expected", "unavailable")
                        + "; observed " + item.optString("observed", "unavailable") + ")",
                            12, MUTED, false);
                }
            }
        }
        screenContent.addView(ocrCard, withBottomMargin(12));

        JSONObject barcode = evidence.optJSONObject("barcode");
        LinearLayout barcodeCard = card();
        addEyebrow(barcodeCard, "BARCODE ANALYSIS");
        addText(barcodeCard, "Status: " + evidenceStatus(barcode), 13, MUTED, false);
        JSONArray barcodeItems = barcode == null ? null : barcode.optJSONArray("detections");
        if (barcodeItems != null) {
            for (int index = 0; index < barcodeItems.length(); index++) {
                JSONObject item = barcodeItems.optJSONObject(index);
                if (item != null) {
                    addText(barcodeCard, item.optString("value", "Value unavailable")
                            + " - " + item.optString("type", "Format unavailable"),
                            14, NAVY, true);
                    addText(barcodeCard, "Catalogue comparison: "
                            + item.optString("catalogueMatch", "NOT_AVAILABLE"),
                            12, MUTED, false);
                }
            }
        }
        if (barcodeItems == null || barcodeItems.length() == 0) {
            addText(barcodeCard, evidence.optJSONObject("barcode") == null
                    ? "Barcode analysis unavailable."
                    : barcode.optString("message", "No barcode was detected."),
                    13, MUTED, false);
        }
        screenContent.addView(barcodeCard, withBottomMargin(12));

        JSONObject logo = evidence.optJSONObject("logo");
        LinearLayout logoCard = card();
        addEyebrow(logoCard, "LOGO ANALYSIS");
        addText(logoCard, "Status: " + evidenceStatus(logo), 13, MUTED, false);
        JSONArray logoItems = logo == null ? null : logo.optJSONArray("detections");
        if (logoItems != null && logoItems.length() > 0) {
            JSONObject item = logoItems.optJSONObject(0);
            if (item != null) {
                if (item.has("detectedText")) {
                    addText(logoCard, "Located brand text: "
                            + item.optString("detectedText"), 13, NAVY, false);
                    addText(logoCard, "Graphic logo comparison was not performed.",
                            12, MUTED, false);
                } else {
                    addText(logoCard, "Reference image: "
                            + item.optString("referenceImageId", "unavailable"),
                            13, NAVY, false);
                    addText(logoCard, "Similarity (SSIM): "
                            + item.optString("structuralSimilarity", "not computed"),
                            13, NAVY, false);
                }
                JSONArray findings = item.optJSONArray("findings");
                if (findings != null) {
                    for (int index = 0; index < findings.length(); index++) {
                        addText(logoCard, findings.optString(index), 12, MUTED, false);
                    }
                }
            }
        } else {
            addText(logoCard, logo == null ? "Logo analysis unavailable."
                    : logo.optString("reason", "No reliable logo region was found."),
                    13, MUTED, false);
        }
        screenContent.addView(logoCard, withBottomMargin(12));

        JSONObject packaging = evidence.optJSONObject("packaging");
        LinearLayout packagingCard = card();
        addEyebrow(packagingCard, "PACKAGING ANALYSIS");
        addText(packagingCard, "Status: " + evidenceStatus(packaging), 13, MUTED, false);
        if (packaging != null) {
            addText(packagingCard, "Reference version: "
                    + packaging.optString("referenceVersionId", "unavailable"),
                    13, NAVY, false);
            addText(packagingCard, packaging.optString("metricName", "Similarity")
                    + ": " + packaging.optString("similarity", "not computed"),
                    13, NAVY, false);
            JSONArray differences = packaging.optJSONArray("differenceRegions");
            if (differences != null) {
                for (int index = 0; index < differences.length(); index++) {
                    JSONObject difference = differences.optJSONObject(index);
                    if (difference != null) {
                        addText(packagingCard, difference.optString("description",
                                "Structural difference detected"),
                                12, MUTED, false);
                    }
                }
            }
            if (packaging.optString("reason", "").length() > 0) {
                addText(packagingCard, packaging.optString("reason"), 12, MUTED, false);
            }
        }
        screenContent.addView(packagingCard, withBottomMargin(12));
    }

    private String evidenceStatus(JSONObject evidence) {
        return evidence == null ? "UNAVAILABLE"
                : evidence.optString("status", "UNAVAILABLE").replace('_', ' ');
    }

    private View renderHistory() {
        LinearLayout page = createPage("Scan history",
                "Your recent scans are saved on this device.");
        EditText search = searchField("Search products or brands");
        search.setText(historySearch);
        screenContent.addView(search, withBottomMargin(10));

        Spinner filter = spinner(new String[]{"All results", "Identified", "Other"});
        filter.setSelection(Math.max(0, indexOf(new String[]{"All results", "Identified", "Other"},
                historyFilter)));
        screenContent.addView(filter, withBottomMargin(12));
        historyList = new LinearLayout(this);
        historyList.setOrientation(LinearLayout.VERTICAL);
        screenContent.addView(historyList);

        search.addTextChangedListener(new SimpleTextWatcher() {
            @Override
            public void afterTextChanged(Editable editable) {
                historySearch = editable.toString();
                updateHistoryList();
            }
        });
        filter.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                historyFilter = (String) parent.getItemAtPosition(position);
                updateHistoryList();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
                historyFilter = "All results";
            }
        });
        updateHistoryList();
        return page;
    }

    private void updateHistoryList() {
        if (historyList == null || currentScreen != Screen.HISTORY) {
            return;
        }
        historyList.removeAllViews();
        int shown = 0;
        String query = historySearch.trim().toLowerCase(Locale.ROOT);
        for (int i = 0; i < scanHistory.length(); i++) {
            JSONObject record = scanHistory.optJSONObject(i);
            if (record == null || !matchesHistory(record, query)) {
                continue;
            }
            String status = record.optString("status", "");
            boolean identified = "IDENTIFIED".equalsIgnoreCase(status)
                    || "MULTIPLE_MATCHES".equalsIgnoreCase(status);
            if (("Identified".equals(historyFilter) && !identified)
                    || ("Other".equals(historyFilter) && identified)) {
                continue;
            }
            addHistoryCard(historyList, record);
            shown++;
        }
        if (shown == 0) {
            String title = scanHistory.length() == 0
                    ? "No scans yet" : "No matching scans";
            String subtitle = scanHistory.length() == 0
                    ? "Your completed product checks will appear here."
                    : "Try another search or result filter.";
            addEmptyState(historyList, title, subtitle);
        }
    }

    private boolean matchesHistory(JSONObject record, String query) {
        if (query.isEmpty()) {
            return true;
        }
        return record.optString("product", "").toLowerCase(Locale.ROOT).contains(query)
                || record.optString("brand", "").toLowerCase(Locale.ROOT).contains(query);
    }

    private void addHistoryCard(LinearLayout parent, JSONObject record) {
        LinearLayout item = card();
        item.setClickable(true);
        item.setFocusable(true);
        addText(item, valueOr(record.optString("product"), "Product not identified"),
                16, NAVY, true);
        addText(item, valueOr(record.optString("brand"), "Unknown brand"),
                13, MUTED, false);
        String status = valueOr(record.optString("status"), "INCONCLUSIVE").replace('_', ' ');
        addText(item, status + "  |  " + formatDate(record.optLong("createdAt")),
                12, BLUE, false);
        item.setOnClickListener(view -> {
            currentResponse = record.optString("response", null);
            currentScanPath = record.optString("imagePath", null);
            navigate(Screen.RESULT);
        });
        parent.addView(item, withBottomMargin(10));
    }

    private View renderProducts() {
        LinearLayout page = createPage("Product database",
                "Browse supported products and available reference details.");
        EditText search = searchField("Search by product or brand");
        search.setText(productSearch);
        screenContent.addView(search, withBottomMargin(10));

        Spinner brands = spinner(brandOptions());
        brands.setSelection(Math.max(0, indexOf(brandOptions(), brandFilter)));
        screenContent.addView(brands, withBottomMargin(12));

        productList = new LinearLayout(this);
        productList.setOrientation(LinearLayout.VERTICAL);
        screenContent.addView(productList);
        search.addTextChangedListener(new SimpleTextWatcher() {
            @Override
            public void afterTextChanged(Editable editable) {
                productSearch = editable.toString();
                updateProductList();
            }
        });
        brands.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                brandFilter = (String) parent.getItemAtPosition(position);
                updateProductList();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
                brandFilter = "All brands";
            }
        });
        updateProductList();
        return page;
    }

    private String[] brandOptions() {
        TreeSet<String> brands = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (JSONObject product : products) {
            String brand = product.optString("brand", "");
            if (!brand.isEmpty()) {
                brands.add(brand);
            }
        }
        ArrayList<String> options = new ArrayList<>();
        options.add("All brands");
        options.addAll(brands);
        return options.toArray(new String[0]);
    }

    private void updateProductList() {
        if (productList == null || currentScreen != Screen.PRODUCTS) {
            return;
        }
        productList.removeAllViews();
        if (productsLoading && products.isEmpty()) {
            addEmptyState(productList, "Loading products", "Connecting to the product catalog...");
            ProgressBar progress = new ProgressBar(this);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(32), dp(32));
            params.gravity = Gravity.CENTER_HORIZONTAL;
            productList.addView(progress, params);
            return;
        }
        if (productLoadError != null && products.isEmpty()) {
            addEmptyState(productList, "Catalog unavailable", productLoadError);
            addButton(productList, "Try again", false, this::retryProducts);
            return;
        }
        int shown = 0;
        String query = productSearch.trim().toLowerCase(Locale.ROOT);
        for (JSONObject product : products) {
            String brand = product.optString("brand", "");
            String name = product.optString("productName", "Product");
            if (!"All brands".equals(brandFilter) && !brandFilter.equals(brand)) {
                continue;
            }
            if (!query.isEmpty() && !name.toLowerCase(Locale.ROOT).contains(query)
                    && !brand.toLowerCase(Locale.ROOT).contains(query)) {
                continue;
            }
            addProductCard(productList, product);
            shown++;
        }
        if (shown == 0) {
            String message = products.isEmpty()
                    ? "No supported products are available yet."
                    : "Try another product name or brand.";
            addEmptyState(productList, "No products found", message);
        }
        if (productLoadError != null) {
            addEmptyState(productList, "Catalog partially loaded", productLoadError);
            addButton(productList, "Retry catalog", false, this::retryProducts);
        }
        if (productsLoading) {
            TextView more = text("Loading more products...", 12, MUTED, false);
            more.setGravity(Gravity.CENTER);
            productList.addView(more, withBottomMargin(10));
        }
    }

    private void addProductCard(LinearLayout parent, JSONObject product) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(15), dp(14), dp(15), dp(14));
        row.setBackground(background(Color.WHITE, 18, BORDER));
        row.setClickable(true);
        row.setFocusable(true);

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_products);
        icon.setImageTintList(android.content.res.ColorStateList.valueOf(BLUE));
        icon.setPadding(dp(13), dp(13), dp(13), dp(13));
        icon.setBackground(background(SOFT_BLUE, 14, SOFT_BLUE));
        row.addView(icon, new LinearLayout.LayoutParams(dp(54), dp(54)));

        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(dp(12), 0, 0, 0);
        addText(labels, product.optString("productName", "Product"), 15, NAVY, true);
        addText(labels, valueOr(product.optString("brand"), "Brand unavailable"),
                13, MUTED, false);
        String category = product.optString("category", "");
        if (!category.isEmpty()) {
            addText(labels, category, 12, MUTED, false);
        }
        row.addView(labels, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView arrow = text("›", 26, MUTED, false);
        row.addView(arrow);
        row.setOnClickListener(view -> {
            selectedProduct = product;
            navigate(Screen.PRODUCT_DETAIL);
        });
        parent.addView(row, withBottomMargin(10));
    }

    private View renderProductDetail() {
        String productName = selectedProduct == null
                ? "Product details" : selectedProduct.optString("productName", "Product");
        LinearLayout page = createPage(productName,
                "Available catalog and reference information.");
        if (selectedProduct == null) {
            addEmptyState(screenContent, "Product unavailable",
                    "Return to the catalog and choose a product.");
            return page;
        }

        productDetailImage = new ImageView(this);
        productDetailImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        productDetailImage.setBackground(background(SOFT_BLUE, 18, BORDER));
        productDetailImage.setImageResource(R.drawable.ic_products);
        productDetailImage.setImageTintList(android.content.res.ColorStateList.valueOf(BLUE));
        productDetailImage.setPadding(dp(70), dp(70), dp(70), dp(70));
        screenContent.addView(productDetailImage, withHeight(220, 14));
        long productId = selectedProduct.optLong("id", -1);
        if (productId > 0) {
            loadProductReferenceImage(productId);
            loadProductVersions(productId);
        }

        LinearLayout overview = card();
        addEyebrow(overview, "PRODUCT OVERVIEW");
        addDetailLine(overview, "Brand", selectedProduct.optString("brand", ""));
        addDetailLine(overview, "Category", selectedProduct.optString("category", ""));
        addDetailLine(overview, "Variant", selectedProduct.optString("subcategory", ""));
        addDetailLine(overview, "Barcode", selectedProduct.optString("barcode", ""));
        screenContent.addView(overview, withBottomMargin(12));

        String expectedText = selectedProduct.optString("expectedText", "");
        if (!expectedText.isEmpty()) {
            LinearLayout reference = card();
            addEyebrow(reference, "AVAILABLE REFERENCE TEXT");
            addText(reference, expectedText, 14, NAVY, false);
            screenContent.addView(reference, withBottomMargin(12));
        }

        LinearLayout versionsCard = card();
        addEyebrow(versionsCard, "PACKAGING VERSIONS");
        JSONArray versions = versionsByProduct.get(productId);
        if (versions == null && !versionErrors.containsKey(productId)) {
            addText(versionsCard, "Loading reference details...", 13, MUTED, false);
        } else if (versionErrors.containsKey(productId)) {
            addText(versionsCard, versionErrors.get(productId), 13, MUTED, false);
        } else if (versions == null || versions.length() == 0) {
            addText(versionsCard, "No packaging versions are listed.", 13, MUTED, false);
        } else {
            for (int i = 0; i < versions.length(); i++) {
                JSONObject version = versions.optJSONObject(i);
                if (version != null) {
                    addText(versionsCard, valueOr(version.optString("versionName"),
                            version.optString("versionCode", "Version")), 15, NAVY, true);
                    addDetailLine(versionsCard, "Market", version.optString("market", ""));
                    addDetailLine(versionsCard, "Net weight", version.optString("netWeight", ""));
                    addDetailLine(versionsCard, "Packaging",
                            version.optString("packagingDetails", ""));
                }
            }
        }
        screenContent.addView(versionsCard, withBottomMargin(12));

        LinearLayout note = card();
        addText(note,
                "Reference information is provided for comparison only and does not establish "
                        + "the authenticity of a product.",
                13, MUTED, false);
        screenContent.addView(note, withBottomMargin(12));
        return page;
    }

    private View renderProfile() {
        LinearLayout page = createPage("Profile & settings",
                "Your VerifyX app information and preferences.");
        LinearLayout guest = card();
        ImageView avatar = new ImageView(this);
        avatar.setImageResource(R.drawable.ic_profile);
        avatar.setImageTintList(android.content.res.ColorStateList.valueOf(BLUE));
        avatar.setPadding(dp(13), dp(13), dp(13), dp(13));
        avatar.setBackground(background(SOFT_BLUE, 28, SOFT_BLUE));
        LinearLayout.LayoutParams avatarParams = new LinearLayout.LayoutParams(dp(56), dp(56));
        avatarParams.bottomMargin = dp(12);
        guest.addView(avatar, avatarParams);
        addText(guest, "Guest profile", 18, NAVY, true);
        addText(guest, "No account is connected to this app.", 13, MUTED, false);
        screenContent.addView(guest, withBottomMargin(14));

        addSettingsCard("App preferences", "Scan history is stored locally on this device. "
                + "No sign-in or account settings are available.");
        addSettingsCard("Privacy", "Selected product images are sent to the configured VerifyX "
                + "backend only when you choose Analyze. Completed scan summaries are saved "
                + "locally for your history.");
        addSettingsCard("About VerifyX", "VerifyX supports product identification using "
                + "packaging information and available reference images. It does not certify "
                + "product authenticity.");
        addSettingsCard("Help & support", "For better results, photograph the full package in "
                + "good light and keep its text in focus. If a scan fails, check your connection "
                + "to the configured backend and try again.");
        return page;
    }

    private void addSettingsCard(String title, String message) {
        LinearLayout setting = card();
        addText(setting, title, 16, NAVY, true);
        addText(setting, message, 13, MUTED, false);
        screenContent.addView(setting, withBottomMargin(12));
    }

    private void addDetailLine(LinearLayout parent, String label, String value) {
        if (value == null || value.trim().isEmpty()) {
            return;
        }
        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setPadding(0, dp(5), 0, dp(5));
        addText(line, label, 13, MUTED, false);
        TextView detail = text(value, 13, NAVY, true);
        detail.setGravity(Gravity.END);
        line.addView(detail, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        parent.addView(line);
    }

    private LinearLayout createPage(String title, String subtitle) {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(SURFACE);

        LinearLayout brandBar = new LinearLayout(this);
        brandBar.setGravity(Gravity.CENTER_VERTICAL);
        brandBar.setPadding(dp(22), dp(15), dp(22), dp(12));
        TextView mark = text("V", 17, Color.WHITE, true);
        mark.setGravity(Gravity.CENTER);
        mark.setBackground(background(BLUE, 11, BLUE));
        brandBar.addView(mark, new LinearLayout.LayoutParams(dp(34), dp(34)));
        TextView brand = text("VerifyX", 17, NAVY, true);
        LinearLayout.LayoutParams brandParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brandParams.setMarginStart(dp(9));
        brandBar.addView(brand, brandParams);
        TextView label = text("PRODUCT CHECK", 10, MUTED, true);
        label.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        brandBar.addView(label, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        page.addView(brandBar);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        screenContent = new LinearLayout(this);
        screenContent.setOrientation(LinearLayout.VERTICAL);
        screenContent.setPadding(dp(22), dp(12), dp(22), dp(24));
        scroll.addView(screenContent);
        page.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        addText(screenContent, title, 24, NAVY, true);
        TextView description = text(subtitle, 14, MUTED, false);
        description.setPadding(0, dp(3), 0, dp(17));
        screenContent.addView(description);
        historyList = null;
        productList = null;
        return page;
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(17), dp(16), dp(17), dp(16));
        card.setBackground(background(Color.WHITE, 18, BORDER));
        return card;
    }

    private GradientDrawable background(int color, int radius, int strokeColor) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        if (strokeColor != color) {
            drawable.setStroke(dp(1), strokeColor);
        }
        return drawable;
    }

    private TextView text(String value, int sizeSp, int color, boolean bold) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(sizeSp);
        text.setTextColor(color);
        text.setTypeface(Typeface.create("sans-serif", bold
                ? Typeface.BOLD : Typeface.NORMAL));
        text.setLineSpacing(dp(2), 1f);
        return text;
    }

    private void addText(LinearLayout parent, String value, int size, int color, boolean bold) {
        TextView label = text(value, size, color, bold);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(5);
        parent.addView(label, params);
    }

    private void addEyebrow(LinearLayout parent, String value) {
        TextView label = text(value, 10, MUTED, true);
        label.setLetterSpacing(0.08f);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(8);
        parent.addView(label, params);
    }

    private void addSectionTitle(LinearLayout parent, String value) {
        TextView title = text(value, 18, NAVY, true);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(5);
        params.bottomMargin = dp(12);
        parent.addView(title, params);
    }

    private void addEmptyState(LinearLayout parent, String title, String message) {
        LinearLayout empty = card();
        empty.setGravity(Gravity.CENTER);
        addText(empty, title, 16, NAVY, true);
        addText(empty, message, 13, MUTED, false);
        parent.addView(empty, withBottomMargin(12));
    }

    private void addButton(LinearLayout parent, String label, boolean primary, Runnable action) {
        MaterialButton button = button(label, primary, action);
        parent.addView(button, withHeight(52, 10));
    }

    private MaterialButton button(String label, boolean primary, Runnable action) {
        MaterialButton button = new MaterialButton(this);
        button.setText(label);
        button.setTextSize(14);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setCornerRadius(dp(15));
        button.setInsetTop(0);
        button.setInsetBottom(0);
        if (primary) {
            button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(BLUE));
            button.setTextColor(Color.WHITE);
        } else {
            button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
            button.setTextColor(NAVY);
            button.setStrokeColor(android.content.res.ColorStateList.valueOf(BORDER));
            button.setStrokeWidth(dp(1));
        }
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private void addTextButton(LinearLayout parent, String label, Runnable action) {
        TextView button = text(label, 14, BLUE, true);
        button.setPadding(0, dp(8), 0, dp(14));
        button.setOnClickListener(view -> action.run());
        parent.addView(button);
    }

    private EditText searchField(String hint) {
        EditText search = new EditText(this);
        search.setSingleLine(true);
        search.setTextSize(14);
        search.setHint(hint);
        search.setTextColor(NAVY);
        search.setHintTextColor(MUTED);
        search.setPadding(dp(14), 0, dp(14), 0);
        search.setBackground(background(Color.WHITE, 14, BORDER));
        return search;
    }

    private Spinner spinner(String[] options) {
        Spinner spinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, options);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setPadding(dp(12), 0, dp(12), 0);
        spinner.setBackground(background(Color.WHITE, 14, BORDER));
        return spinner;
    }

    private LinearLayout.LayoutParams withBottomMargin(int margin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(margin);
        return params;
    }

    private LinearLayout.LayoutParams withHeight(int height, int bottomMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(height));
        params.bottomMargin = dp(bottomMargin);
        return params;
    }

    private void selectTab(int itemId) {
        if (bottomNavigation.getSelectedItemId() == itemId) {
            activeTab = itemId;
            navigationStack.clear();
            currentScreen = screenForTab(itemId);
            renderScreen();
            updateBackCallback();
        } else {
            bottomNavigation.setSelectedItemId(itemId);
        }
    }

    private Screen screenForTab(int itemId) {
        if (itemId == R.id.navigation_scan) {
            return Screen.SCAN;
        }
        if (itemId == R.id.navigation_history) {
            return Screen.HISTORY;
        }
        if (itemId == R.id.navigation_products) {
            return Screen.PRODUCTS;
        }
        if (itemId == R.id.navigation_profile) {
            return Screen.PROFILE;
        }
        return Screen.HOME;
    }

    private void showImageChoices() {
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Choose an image")
                .setItems(new String[]{"Take photo", "Choose from gallery"},
                        (dialog, which) -> {
                            if (which == 0) {
                                takePhoto();
                            } else {
                                openGallery();
                            }
                        })
                .show();
    }

    private void takePhoto() {
        Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        try {
            cameraLauncher.launch(intent);
        } catch (ActivityNotFoundException exception) {
            analysisStatus = "No camera app is available on this device.";
            renderScreen();
        }
    }

    private void openGallery() {
        galleryPicker.launch("image/*");
    }

    private void handleGalleryResult(Uri uri) {
        if (uri == null) {
            return;
        }
        try {
            selectedMimeType = getContentResolver().getType(uri);
            if (selectedMimeType == null || !selectedMimeType.startsWith("image/")) {
                selectedMimeType = "image/jpeg";
            }
            selectedImagePath = copyUriToAppStorage(uri, selectedMimeType);
            onImageReady();
        } catch (IOException exception) {
            Log.e(TAG, "Unable to save selected image", exception);
            onImageError("Could not read the selected image. Please choose another one.");
        }
    }

    private void handleCameraResult(ActivityResult result) {
        if (result.getResultCode() != RESULT_OK) {
            return;
        }
        Intent data = result.getData();
        Object thumbnail = data == null || data.getExtras() == null
                ? null : data.getExtras().get("data");
        if (thumbnail instanceof Bitmap) {
            try {
                selectedMimeType = "image/jpeg";
                selectedImagePath = saveCameraImage((Bitmap) thumbnail);
                onImageReady();
            } catch (IOException exception) {
                Log.e(TAG, "Unable to save camera image", exception);
                onImageError("Could not save the camera image. Please try again.");
            }
        } else {
            onImageError("The camera did not return an image. Please try again.");
        }
    }

    private void onImageReady() {
        analysisStatus = null;
        analysisRunning = false;
        if (currentScreen != Screen.SCAN) {
            selectTab(R.id.navigation_scan);
        } else {
            renderScreen();
        }
    }

    private void onImageError(String message) {
        analysisStatus = message;
        renderScreen();
    }

    private String copyUriToAppStorage(Uri uri, String mimeType) throws IOException {
        File directory = scanDirectory();
        String extension = "image/png".equals(mimeType) ? ".png"
                : "image/webp".equals(mimeType) ? ".webp" : ".jpg";
        File image = new File(directory, "scan_" + System.currentTimeMillis() + extension);
        try (InputStream input = getContentResolver().openInputStream(uri);
             FileOutputStream output = new FileOutputStream(image)) {
            if (input == null) {
                throw new IOException("Unable to open image.");
            }
            byte[] buffer = new byte[8192];
            int bytesRead;
            while ((bytesRead = input.read(buffer)) != -1) {
                output.write(buffer, 0, bytesRead);
            }
        }
        return image.getAbsolutePath();
    }

    private String saveCameraImage(Bitmap bitmap) throws IOException {
        File image = new File(scanDirectory(), "scan_" + System.currentTimeMillis() + ".jpg");
        try (FileOutputStream output = new FileOutputStream(image)) {
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 92, output)) {
                throw new IOException("Unable to encode camera image.");
            }
        }
        return image.getAbsolutePath();
    }

    private File scanDirectory() throws IOException {
        File directory = new File(getFilesDir(), "scans");
        if (!directory.exists() && !directory.mkdirs()) {
            throw new IOException("Unable to create scan storage.");
        }
        return directory;
    }

    private void uploadSelectedImage() {
        if (analysisRunning) {
            return;
        }
        if (selectedImagePath == null) {
            analysisStatus = "Choose or take a product photo first.";
            renderScreen();
            return;
        }
        File file = new File(selectedImagePath);
        if (!file.isFile()) {
            analysisStatus = "The selected image is no longer available. Choose it again.";
            renderScreen();
            return;
        }

        analysisRunning = true;
        analysisStatus = null;
        renderScreen();
        RequestBody requestBody = RequestBody.create(MediaType.parse(selectedMimeType), file);
        MultipartBody.Part imagePart = MultipartBody.Part.createFormData(
                "image", file.getName(), requestBody);
        apiService.analyzeProduct(imagePart).enqueue(new Callback<ResponseBody>() {
            @Override
            public void onResponse(Call<ResponseBody> call, Response<ResponseBody> response) {
                analysisRunning = false;
                try {
                    if (response.isSuccessful() && response.body() != null) {
                        currentResponse = response.body().string();
                        currentScanPath = selectedImagePath;
                        saveScan(currentResponse, currentScanPath);
                        analysisStatus = null;
                        navigate(Screen.RESULT);
                    } else {
                        String detail = response.errorBody() == null
                                ? "" : response.errorBody().string();
                        Log.w(TAG, "Analysis request failed with HTTP " + response.code()
                                + ": " + detail);
                        analysisStatus = "Analysis failed (HTTP " + response.code()
                                + "). Check your connection and try again.";
                        renderScreen();
                    }
                } catch (IOException exception) {
                    Log.e(TAG, "Unable to read analysis response", exception);
                    analysisStatus = "Could not read the analysis result. Please try again.";
                    renderScreen();
                }
            }

            @Override
            public void onFailure(Call<ResponseBody> call, Throwable throwable) {
                analysisRunning = false;
                Log.e(TAG, "Analysis request could not reach the backend", throwable);
                analysisStatus = connectionFailureMessage();
                renderScreen();
            }
        });
    }

    private String connectionFailureMessage() {
        String configuredHost = Uri.parse(BuildConfig.BACKEND_BASE_URL).getHost();
        if ("10.0.2.2".equals(configuredHost)) {
            return "Connection failed. This build targets the Android emulator. For a physical "
                    + "device, rebuild with -PVERIFYX_BACKEND_URL=http://<computer LAN IP>:8080/ "
                    + "while both devices are on the same network.";
        }
        return "Connection failed. Check that the backend is running and reachable at "
                + BuildConfig.BACKEND_BASE_URL + ".";
    }

    private void saveScan(String response, String imagePath) {
        JSONObject data = parseJson(response);
        if (data == null) {
            return;
        }
        JSONObject record = new JSONObject();
        try {
            record.put("response", response);
            record.put("imagePath", imagePath);
            record.put("brand", data.optString("brand", "Unknown brand"));
            record.put("product", data.optString("product", "Not identified"));
            record.put("status", data.optString("status", "INCONCLUSIVE"));
            record.put("createdAt", System.currentTimeMillis());
            JSONArray updated = new JSONArray();
            updated.put(record);
            for (int i = 0; i < scanHistory.length() && updated.length() < MAX_HISTORY_ITEMS; i++) {
                JSONObject previous = scanHistory.optJSONObject(i);
                if (previous != null) {
                    updated.put(previous);
                }
            }
            scanHistory = updated;
            SharedPreferences preferences = getSharedPreferences(HISTORY_PREFS, MODE_PRIVATE);
            preferences.edit()
                    .putString(HISTORY_KEY, scanHistory.toString())
                    .putInt("total_scans", preferences.getInt("total_scans", 0) + 1)
                    .apply();
        } catch (JSONException exception) {
            Log.e(TAG, "Unable to store scan history entry", exception);
        }
    }

    private JSONArray readHistory() {
        String saved = getSharedPreferences(HISTORY_PREFS, MODE_PRIVATE)
                .getString(HISTORY_KEY, "[]");
        try {
            return new JSONArray(saved);
        } catch (JSONException exception) {
            Log.e(TAG, "Saved scan history is unreadable", exception);
            return new JSONArray();
        }
    }

    private int getTotalScans() {
        return getSharedPreferences(HISTORY_PREFS, MODE_PRIVATE)
                .getInt("total_scans", scanHistory.length());
    }

    private void loadProducts(int page) {
        if (page == 0) {
            products.clear();
            productLoadError = null;
        }
        productsLoading = true;
        if (currentScreen == Screen.PRODUCTS) {
            updateProductList();
        }
        apiService.getProducts(page, 100, "id", "ASC").enqueue(new Callback<ResponseBody>() {
            @Override
            public void onResponse(Call<ResponseBody> call, Response<ResponseBody> response) {
                productsLoading = false;
                if (!response.isSuccessful() || response.body() == null) {
                    productLoadError = "Could not load products (HTTP " + response.code() + ").";
                    Log.w(TAG, "Product catalog request failed with HTTP " + response.code());
                    if (currentScreen == Screen.PRODUCTS) {
                        renderScreen();
                    }
                    return;
                }
                try {
                    JSONObject result = new JSONObject(response.body().string());
                    JSONArray content = result.optJSONArray("content");
                    if (content != null) {
                        for (int i = 0; i < content.length(); i++) {
                            JSONObject product = content.optJSONObject(i);
                            if (product != null) {
                                products.add(product);
                            }
                        }
                    }
                    boolean lastPage = result.optBoolean("last", true);
                    if (!lastPage) {
                        productsLoading = true;
                        loadProducts(page + 1);
                    } else {
                        productsLoaded = true;
                        productLoadError = null;
                        if (currentScreen == Screen.PRODUCTS) {
                            renderScreen();
                        }
                    }
                } catch (JSONException | IOException exception) {
                    productLoadError = "The product catalog response could not be read.";
                    Log.e(TAG, "Unable to parse product catalog response", exception);
                    if (currentScreen == Screen.PRODUCTS) {
                        renderScreen();
                    }
                }
            }

            @Override
            public void onFailure(Call<ResponseBody> call, Throwable throwable) {
                productsLoading = false;
                productLoadError = "Check your connection and try loading the catalog again.";
                Log.e(TAG, "Product catalog request failed", throwable);
                if (currentScreen == Screen.PRODUCTS) {
                    renderScreen();
                }
            }
        });
    }

    private void retryProducts() {
        productsLoaded = false;
        loadProducts(0);
    }

    private void loadProductVersions(long productId) {
        if (requestedVersions.contains(productId) || versionsByProduct.containsKey(productId)
                || versionErrors.containsKey(productId)) {
            return;
        }
        requestedVersions.add(productId);
        apiService.getProductVersions(productId).enqueue(new Callback<ResponseBody>() {
            @Override
            public void onResponse(Call<ResponseBody> call, Response<ResponseBody> response) {
                if (!response.isSuccessful() || response.body() == null) {
                    versionErrors.put(productId,
                            "Reference versions are unavailable (HTTP " + response.code() + ").");
                } else {
                    try {
                        versionsByProduct.put(productId, new JSONArray(response.body().string()));
                    } catch (JSONException | IOException exception) {
                        Log.e(TAG, "Unable to parse product versions", exception);
                        versionErrors.put(productId, "Reference versions could not be read.");
                    }
                }
                if (currentScreen == Screen.PRODUCT_DETAIL && selectedProduct != null
                        && selectedProduct.optLong("id") == productId) {
                    renderScreen();
                }
            }

            @Override
            public void onFailure(Call<ResponseBody> call, Throwable throwable) {
                Log.e(TAG, "Product version request failed", throwable);
                versionErrors.put(productId, "Could not connect to load reference versions.");
                if (currentScreen == Screen.PRODUCT_DETAIL && selectedProduct != null
                        && selectedProduct.optLong("id") == productId) {
                    renderScreen();
                }
            }
        });
    }

    private void loadProductReferenceImage(long productId) {
        Bitmap cached = referenceBitmaps.get(productId);
        if (cached != null) {
            productDetailImage.setImageBitmap(cached);
            productDetailImage.setPadding(0, 0, 0, 0);
            return;
        }
        if (referenceImageByProduct.containsKey(productId)) {
            fetchReferenceBitmap(productId);
            return;
        }
        if (referenceInventoryLoaded || referenceInventoryLoading) {
            return;
        }
        referenceInventoryLoading = true;
        apiService.getVerifiedReferenceImages().enqueue(new Callback<ResponseBody>() {
            @Override
            public void onResponse(Call<ResponseBody> call, Response<ResponseBody> response) {
                referenceInventoryLoading = false;
                referenceInventoryLoaded = true;
                if (response.isSuccessful() && response.body() != null) {
                    try {
                        JSONArray references = new JSONArray(response.body().string());
                        for (int i = 0; i < references.length(); i++) {
                            JSONObject reference = references.optJSONObject(i);
                            if (reference != null && reference.optBoolean("available", false)) {
                                long id = reference.optLong("productId", -1);
                                long imageId = reference.optLong("referenceImageId", -1);
                                if (id > 0 && imageId > 0 && !referenceImageByProduct.containsKey(id)) {
                                    referenceImageByProduct.put(id, imageId);
                                }
                            }
                        }
                        fetchReferenceBitmap(productId);
                    } catch (JSONException | IOException exception) {
                        Log.e(TAG, "Unable to parse verified reference inventory", exception);
                    }
                } else {
                    Log.w(TAG, "Verified reference inventory unavailable: HTTP "
                            + response.code());
                }
            }

            @Override
            public void onFailure(Call<ResponseBody> call, Throwable throwable) {
                referenceInventoryLoading = false;
                referenceInventoryLoaded = true;
                Log.e(TAG, "Verified reference inventory request failed", throwable);
            }
        });
    }

    private void fetchReferenceBitmap(long productId) {
        Long imageId = referenceImageByProduct.get(productId);
        if (imageId == null || requestedProductImages.contains(productId)) {
            return;
        }
        requestedProductImages.add(productId);
        apiService.getVerifiedReferenceImage(imageId).enqueue(new Callback<ResponseBody>() {
            @Override
            public void onResponse(Call<ResponseBody> call, Response<ResponseBody> response) {
                if (!response.isSuccessful() || response.body() == null) {
                    Log.w(TAG, "Reference image request failed with HTTP " + response.code());
                    return;
                }
                try {
                    byte[] bytes = response.body().bytes();
                    Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                    if (bitmap != null) {
                        referenceBitmaps.put(productId, bitmap);
                        if (currentScreen == Screen.PRODUCT_DETAIL && selectedProduct != null
                                && selectedProduct.optLong("id") == productId
                                && productDetailImage != null) {
                            productDetailImage.setImageBitmap(bitmap);
                            productDetailImage.setPadding(0, 0, 0, 0);
                        }
                    }
                } catch (IOException exception) {
                    Log.e(TAG, "Unable to read verified reference image", exception);
                }
            }

            @Override
            public void onFailure(Call<ResponseBody> call, Throwable throwable) {
                Log.e(TAG, "Verified reference image request failed", throwable);
            }
        });
    }

    private JSONObject parseJson(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return new JSONObject(raw);
        } catch (JSONException exception) {
            Log.e(TAG, "Analysis response is not valid JSON", exception);
            return null;
        }
    }

    private String greeting() {
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (hour < 12) {
            return "Good morning";
        }
        return hour < 18 ? "Good afternoon" : "Good evening";
    }

    private String formatDate(long timestamp) {
        if (timestamp <= 0) {
            return "Date unavailable";
        }
        return new SimpleDateFormat("MMM d, yyyy  h:mm a", Locale.getDefault())
                .format(new Date(timestamp));
    }

    private String valueOr(String value, String fallback) {
        return value == null || value.trim().isEmpty() ? fallback : value;
    }

    private int indexOf(String[] values, String expected) {
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(expected)) {
                return i;
            }
        }
        return 0;
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private abstract static class SimpleTextWatcher implements TextWatcher {
        @Override
        public void beforeTextChanged(CharSequence value, int start, int count, int after) {
        }

        @Override
        public void onTextChanged(CharSequence value, int start, int before, int count) {
        }
    }
}
