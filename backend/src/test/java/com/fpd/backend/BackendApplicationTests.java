package com.fpd.backend;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.nio.charset.StandardCharsets;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = {"VERIFYX_REVIEW_USERNAME=reviewer",
				"VERIFYX_REVIEW_PASSWORD=test-only-review-password"})
class BackendApplicationTests {

	@LocalServerPort
	private int port;

	@Test
	void contextLoads() {
	}

	@Test
	void swaggerUiAndOpenApiDocumentsAreAvailable() throws Exception {
		HttpClient client = HttpClient.newHttpClient();
		HttpResponse<String> swagger = client.send(
				HttpRequest.newBuilder(URI.create(
						"http://localhost:" + port + "/swagger-ui/index.html")).GET().build(),
				HttpResponse.BodyHandlers.ofString());
		HttpResponse<String> apiDocs = client.send(
				HttpRequest.newBuilder(URI.create(
						"http://localhost:" + port + "/v3/api-docs")).GET().build(),
				HttpResponse.BodyHandlers.ofString());

		org.junit.jupiter.api.Assertions.assertEquals(200, swagger.statusCode());
		org.junit.jupiter.api.Assertions.assertEquals(200, apiDocs.statusCode());
		org.junit.jupiter.api.Assertions.assertTrue(apiDocs.body().contains("/api/products"));
		org.junit.jupiter.api.Assertions.assertTrue(apiDocs.body().contains("/api/products/{id}"));
		org.junit.jupiter.api.Assertions.assertTrue(apiDocs.body().contains("/api/ml/analyze"));
		org.junit.jupiter.api.Assertions.assertTrue(apiDocs.body().contains("/api/ml/health"));
		org.junit.jupiter.api.Assertions.assertTrue(apiDocs.body().contains("/api/brands"));
		org.junit.jupiter.api.Assertions.assertTrue(apiDocs.body().contains("/api/brands/{id}"));
		org.junit.jupiter.api.Assertions.assertTrue(apiDocs.body().contains("/api/products/{productId}/versions"));
		org.junit.jupiter.api.Assertions.assertTrue(apiDocs.body().contains("/api/versions/{versionId}"));
		org.junit.jupiter.api.Assertions.assertTrue(apiDocs.body().contains("/api/images/{imageId}"));
		org.junit.jupiter.api.Assertions.assertTrue(
				apiDocs.body().contains("/api/versions/{versionId}/images"));
		org.junit.jupiter.api.Assertions.assertTrue(apiDocs.body().contains("multipart/form-data"));
		org.junit.jupiter.api.Assertions.assertTrue(apiDocs.body().contains("Adidas"));
	}

	@Test
	void protectsReviewGalleryAndApiWithReviewerCredentials() throws Exception {
		HttpClient client = HttpClient.newHttpClient();
		URI galleryUri = URI.create("http://localhost:" + port + "/admin/reference-images.html");
		HttpResponse<String> unauthenticated = client.send(
				HttpRequest.newBuilder(galleryUri).GET().build(),
				HttpResponse.BodyHandlers.ofString());
		HttpResponse<String> authenticated = client.send(
				reviewerRequest("GET", "/api/admin/reference-images", null).build(),
				HttpResponse.BodyHandlers.ofString());

		org.junit.jupiter.api.Assertions.assertEquals(401, unauthenticated.statusCode());
		org.junit.jupiter.api.Assertions.assertEquals(200, authenticated.statusCode());
		org.junit.jupiter.api.Assertions.assertTrue(authenticated.body().startsWith("["));
	}

	@Test
	void requiresCsrfForReviewDecisionsAndLeavesProductApiAvailable() throws Exception {
		HttpClient client = HttpClient.newHttpClient();
		HttpResponse<String> forbidden = client.send(
				reviewerRequest("PUT", "/api/admin/reference-images/1/review",
						"{\"decision\":\"APPROVE\"}")
						.header("Content-Type", "application/json")
						.build(),
				HttpResponse.BodyHandlers.ofString());
		HttpResponse<String> products = client.send(
				HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/products"))
						.GET().build(),
				HttpResponse.BodyHandlers.ofString());

		org.junit.jupiter.api.Assertions.assertEquals(403, forbidden.statusCode());
		org.junit.jupiter.api.Assertions.assertEquals(200, products.statusCode());

		HttpResponse<String> csrfResponse = client.send(
				reviewerRequest("GET", "/api/admin/reference-images/csrf", null).build(),
				HttpResponse.BodyHandlers.ofString());
		Matcher tokenMatch = Pattern.compile("\"token\":\"([^\"]+)\"")
				.matcher(csrfResponse.body());
		org.junit.jupiter.api.Assertions.assertEquals(200, csrfResponse.statusCode());
		org.junit.jupiter.api.Assertions.assertTrue(tokenMatch.find());
		String csrfToken = tokenMatch.group(1);
		String csrfCookie = csrfResponse.headers().firstValue("Set-Cookie")
				.orElseThrow().split(";", 2)[0];
		HttpResponse<String> authorizedDecision = client.send(
				reviewerRequest("PUT", "/api/admin/reference-images/99999/review",
						"{\"decision\":\"APPROVE\"}")
						.header("Content-Type", "application/json")
						.header("Cookie", csrfCookie)
						.header("X-XSRF-TOKEN", csrfToken)
						.build(),
				HttpResponse.BodyHandlers.ofString());
		org.junit.jupiter.api.Assertions.assertEquals(404, authorizedDecision.statusCode());
	}

	private HttpRequest.Builder reviewerRequest(String method, String path, String body) {
		HttpRequest.Builder request = HttpRequest.newBuilder(
						URI.create("http://localhost:" + port + path))
				.header("Authorization", "Basic " + Base64.getEncoder().encodeToString(
						"reviewer:test-only-review-password".getBytes(StandardCharsets.UTF_8)));
		if ("PUT".equals(method)) {
			request.PUT(HttpRequest.BodyPublishers.ofString(body));
		}
		else {
			request.GET();
		}
		return request;
	}

}
