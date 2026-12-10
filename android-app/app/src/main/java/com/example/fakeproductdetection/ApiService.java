
package com.example.fakeproductdetection;

import okhttp3.MultipartBody;
import okhttp3.ResponseBody;
import retrofit2.Call;
import retrofit2.http.GET;
import retrofit2.http.Multipart;
import retrofit2.http.POST;
import retrofit2.http.Path;
import retrofit2.http.Part;
import retrofit2.http.Query;

public interface ApiService {

    @Multipart
    @POST("api/ml/analyze")
    Call<ResponseBody> analyzeProduct(
            @Part MultipartBody.Part image
    );

    @GET("api/products")
    Call<ResponseBody> getProducts(
            @Query("page") int page,
            @Query("size") int size,
            @Query("sortBy") String sortBy,
            @Query("direction") String direction
    );

    @GET("api/products/{productId}/versions")
    Call<ResponseBody> getProductVersions(@Path("productId") long productId);

    @GET("api/ml/reference-images")
    Call<ResponseBody> getVerifiedReferenceImages();

    @GET("api/ml/reference-images/{imageId}/content")
    Call<ResponseBody> getVerifiedReferenceImage(@Path("imageId") long imageId);
}

