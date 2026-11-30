
package com.example.fakeproductdetection;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import java.io.File;
import java.io.InputStream;
import java.io.FileOutputStream;
import java.io.IOException;

import org.json.JSONArray;
import org.json.JSONObject;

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

    private static final int PICK_IMAGE_REQUEST = 1;

    private ImageView productImage;
    private TextView resultText;
    private Uri selectedImageUri;

    private ApiService apiService;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        LinearLayout scanCard = findViewById(R.id.scanCard);
        productImage = findViewById(R.id.productImage);
        resultText = findViewById(R.id.resultText);

        OkHttpClient client = new OkHttpClient.Builder()
                .connectTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
                .writeTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
                .build();

        Retrofit retrofit = new Retrofit.Builder()
                .baseUrl(BuildConfig.BACKEND_BASE_URL)
                .client(client)
                .build();

        apiService = retrofit.create(ApiService.class);

        scanCard.setOnClickListener(view -> openGallery());
    }

    private void openGallery() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("image/*");
        startActivityForResult(intent, PICK_IMAGE_REQUEST);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == PICK_IMAGE_REQUEST
                && resultCode == RESULT_OK
                && data != null) {

            selectedImageUri = data.getData();

            if (selectedImageUri != null) {
                productImage.setImageURI(selectedImageUri);
                productImage.setVisibility(ImageView.VISIBLE);
                resultText.setText("Analysing product...");
                uploadImage(selectedImageUri);
            }
        }
    }

    private void uploadImage(Uri uri) {
        try {
            File file = createFileFromUri(uri);

            String mimeType = getContentResolver().getType(uri);
            if (mimeType == null) {
                mimeType = "image/jpeg";
            }

            RequestBody requestBody = RequestBody.create(
                    MediaType.parse(mimeType),
                    file
            );

            MultipartBody.Part imagePart = MultipartBody.Part.createFormData(
                    "image",
                    file.getName(),
                    requestBody
            );

            apiService.analyzeProduct(imagePart).enqueue(new Callback<ResponseBody>() {

                @Override
                public void onResponse(Call<ResponseBody> call,
                                       Response<ResponseBody> response) {

                    try {
                        if (response.isSuccessful() && response.body() != null) {
                            String json = response.body().string();
                            displayResult(json);
                        } else {
                            String error = "";

                            if (response.errorBody() != null) {
                                error = response.errorBody().string();
                            }

                            resultText.setText(
                                    "Analysis failed (" + response.code() + ")\n" + error
                            );
                        }
                    } catch (Exception e) {
                        resultText.setText("Error reading analysis result.");
                    }
                }

                @Override
                public void onFailure(Call<ResponseBody> call, Throwable t) {
                    resultText.setText("Connection failed: " + t.getMessage());
                }
            });

        } catch (IOException e) {
            resultText.setText("Could not read image: " + e.getMessage());
        }
    }

    private void displayResult(String json) {
        try {
            JSONObject data = new JSONObject(json);

            String brand = data.optString("brand", "Unknown");
            String product = data.optString("product", "Not identified");
            String status = data.optString("status", "INCONCLUSIVE");
            String explanation = data.optString(
                    "explanation",
                    "No additional explanation available."
            );

            String displayStatus;

            if (status.equalsIgnoreCase("NOT_IDENTIFIED")) {
                displayStatus = "NOT IDENTIFIED";
            } else {
                displayStatus = status.replace("_", " ");
            }

            StringBuilder result = new StringBuilder();

            result.append("ANALYSIS RESULT\n\n");
            result.append("Brand: ").append(brand).append("\n");
            result.append("Product: ").append(product).append("\n\n");

            result.append("Product Identification\n");
            result.append(displayStatus).append("\n\n");

            result.append("Explanation\n");
            result.append(explanation).append("\n\n");

            JSONObject visualDetection = data.optJSONObject("visualDetection");

            if (visualDetection != null) {
                String outcome = visualDetection.optString("outcome", "");

                if (!outcome.isEmpty()) {
                    result.append("Visual Assessment: ")
                            .append(outcome.replace("_", " "))
                            .append("\n\n");
                }
            }

            result.append("Product identification and visual similarity do not prove authenticity.\n\n");

            JSONArray extractedText = data.optJSONArray("extractedText");

            if (extractedText != null && extractedText.length() > 0) {
                result.append("Detected Packaging Text\n");

                int limit = Math.min(extractedText.length(), 6);

                for (int i = 0; i < limit; i++) {
                    JSONObject item = extractedText.optJSONObject(i);

                    if (item != null) {
                        String text = item.optString("text", "");

                        if (!text.isEmpty()) {
                            result.append("• ").append(text).append("\n");
                        }
                    }
                }
            }

            resultText.setText(result.toString());

        } catch (Exception e) {
            resultText.setText("Could not format the analysis result.");
        }
    }

    private File createFileFromUri(Uri uri) throws IOException {
        File file = new File(getCacheDir(), "selected_product.jpg");

        try (InputStream inputStream = getContentResolver().openInputStream(uri);
             FileOutputStream outputStream = new FileOutputStream(file)) {

            if (inputStream == null) {
                throw new IOException("Unable to open image.");
            }

            byte[] buffer = new byte[4096];
            int bytesRead;

            while ((bytesRead = inputStream.read(buffer)) != -1) {
                outputStream.write(buffer, 0, bytesRead);
            }
        }

        return file;
    }
}
