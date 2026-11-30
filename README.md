# VerifyX
Android, Spring Boot and FastAPI application for analysing product images using OCR, barcode/QR detection and visual comparison with stored references. Identification and visual similarity are evidence for finding candidate products; they do not prove authenticity.

## Android backend URL

The Android app reads its backend URL from the Gradle property
`VERIFYX_BACKEND_URL`. The default, `http://10.0.2.2:8080/`, is suitable for the
Android emulator when Spring Boot runs on the development computer.

For a physical phone, connect the phone and computer to the same network and
build with the computer's LAN address:

```powershell
cd android-app
.\gradlew.bat :app:assembleDebug -PVERIFYX_BACKEND_URL=http://your-computer-ip:8080/
```

Replace `192.168.1.50` with the computer's current LAN IPv4 address (find it
with `ipconfig`) and allow incoming connections to port 8080 in the computer's
firewall. The same property can be set once in the user's
`%USERPROFILE%\.gradle\gradle.properties` file to avoid repeating the command
line option. The LAN address is not stored in application source.

## Backend Product Management API

The Spring Boot backend exposes product reference data under `/api/products`.

### Endpoints

| Method | Path | Description | Success |
| --- | --- | --- | --- |
| `POST` | `/api/products` | Create a product | `201 Created` |
| `GET` | `/api/products` | List products with pagination and sorting | `200 OK` |
| `GET` | `/api/products/{id}` | Get a product by ID | `200 OK` |
| `PUT` | `/api/products/{id}` | Replace all editable product fields | `200 OK` |
| `DELETE` | `/api/products/{id}` | Delete a product | `204 No Content` |

Product creation and full updates require non-blank `brand` (up to 120 characters), `productName` (up to 200), and `category` (up to 100). Optional `barcode` is limited to 64 characters and optional `expectedText` to 5,000 characters.

### Pagination and sorting

`GET /api/products` supports these query parameters:

| Parameter | Default | Rules |
| --- | --- | --- |
| `page` | `0` | Zero or greater |
| `size` | `10` | From 1 to 100 |
| `sortBy` | `id` | `id`, `brand`, `productName`, `category`, `barcode`, or `expectedText` |
| `direction` | `ASC` | `ASC` or `DESC` |

Examples:

```text
GET http://localhost:8080/api/products
GET http://localhost:8080/api/products?page=1&size=5
GET http://localhost:8080/api/products?page=0&size=10&sortBy=brand&direction=ASC
GET http://localhost:8080/api/products?page=0&size=10&sortBy=category&direction=DESC
```

The list response is a Spring Data page with a `content` array and pagination metadata such as `number`, `size`, `totalElements`, and `totalPages`.

### Example requests

Create a product:

```http
POST /api/products
Content-Type: application/json

{
  "brand": "Acme",
  "productName": "Cereal",
  "category": "Food",
  "barcode": "0012345678905",
  "expectedText": "Genuine package text"
}
```

Replace a product:

```http
PUT /api/products/42
Content-Type: application/json

{
  "brand": "Acme",
  "productName": "Cereal",
  "category": "Food",
  "barcode": "0012345678905",
  "expectedText": "Genuine package text"
}
```

Retrieve or delete a product with `GET /api/products/42` or `DELETE /api/products/42`.

### Error responses

Errors use the same JSON structure. Validation and invalid pagination/query parameters return `400 Bad Request`; a missing product returns `404 Not Found`.

```json
{
  "status": 400,
  "error": "Bad Request",
  "message": "brand must not be blank"
}
```
