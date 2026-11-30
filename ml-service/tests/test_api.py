"""Tests for the existing Fake Product Detection API endpoints."""

from fastapi.testclient import TestClient

from app.main import app


client = TestClient(app)


# Check that the root endpoint returns its documented service message.
def test_root_returns_service_message():
    response = client.get("/")

    assert response.status_code == 200
    assert response.json() == {
        "message": "Fake Product Detection API is running"
    }


# Check that the health endpoint reports the service as healthy.
def test_health_returns_ok():
    response = client.get("/health")

    assert response.status_code == 200
    assert response.json() == {"status": "ok"}


def test_legacy_predict_endpoint_is_not_available():
    response = client.post("/predict", json={})

    assert response.status_code == 404


def test_openapi_does_not_document_legacy_predict_endpoint():
    response = client.get("/openapi.json")

    assert response.status_code == 200
    assert "/predict" not in response.json()["paths"]
