from datetime import timedelta
from io import BytesIO
from tempfile import TemporaryDirectory
from uuid import uuid4

from django.core.files.uploadedfile import SimpleUploadedFile
from django.test import override_settings
from django.urls import reverse
from django.utils import timezone
from PIL import Image
from rest_framework.test import APITestCase

from accounts.models import User
from vehicles.models import Vehicle
from .models import Trip


class OfflineFinishReceiptTests(APITestCase):
    def setUp(self):
        directory = TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        settings = override_settings(MEDIA_ROOT=directory.name)
        settings.enable()
        self.addCleanup(settings.disable)
        self.driver = User.objects.create_user(username="offline_driver", role=User.Role.DRIVER)
        self.vehicle = Vehicle.objects.create(plate="ABC1D23", brand="Fiat", model="Strada", year=2024, current_km=100)
        self.trip = Trip.objects.create(driver=self.driver, vehicle=self.vehicle, origin="Origem", destination="Destino")
        self.client.force_authenticate(self.driver)
        response = self.client.post(reverse("trip-start", args=[self.trip.pk]),
            {"start_km": 100, "start_odometer_photo": self.photo()}, format="multipart")
        self.assertEqual(response.status_code, 200, response.data)
        self.trip.refresh_from_db()
        self.operation = str(uuid4())
        self.captured_at = timezone.now()

    def photo(self):
        buffer = BytesIO()
        Image.new("RGB", (16, 16), "white").save(buffer, format="JPEG")
        return SimpleUploadedFile("km.jpg", buffer.getvalue(), content_type="image/jpeg")

    def finish(self, **changes):
        payload = {"end_km": 120, "end_odometer_photo": self.photo(),
            "finish_operation_id": self.operation, "captured_at": self.captured_at.isoformat()}
        payload.update(changes)
        return self.client.post(reverse("trip-finish", args=[self.trip.pk]), payload, format="multipart")

    def test_retries_preserve_photo_receipt_time_and_report(self):
        self.assertEqual(self.finish().status_code, 200)
        self.trip.refresh_from_db()
        original_photo = self.trip.end_odometer_photo.name
        self.assertEqual(self.trip.ended_at, self.captured_at)
        self.assertEqual(self.finish().status_code, 200)
        self.trip.refresh_from_db()
        self.assertEqual(self.trip.end_odometer_photo.name, original_photo)
        self.assertEqual(self.trip.audit_reports.count(), 1)
        self.assertEqual(self.finish(end_km=121).status_code, 400)
        self.assertEqual(self.finish(finish_operation_id=str(uuid4())).status_code, 400)

    def test_invalid_clock_does_not_finalize(self):
        for captured_at in (self.trip.started_at - timedelta(seconds=1), timezone.now() + timedelta(minutes=5)):
            response = self.finish(captured_at=captured_at.isoformat())
            self.assertEqual(response.status_code, 400, response.data)
        self.trip.refresh_from_db()
        self.assertEqual(self.trip.status, Trip.Status.IN_PROGRESS)
        self.assertEqual(self.trip.audit_reports.count(), 0)

    def test_original_report_survives_late_points(self):
        self.assertEqual(self.finish().status_code, 200)
        original = self.trip.audit_reports.get(version=1)
        payload = {"points": [{
            "point_id": str(uuid4()), "latitude": "0", "longitude": "0",
            "accuracy_m": "10", "recorded_at": self.trip.started_at.isoformat(),
        }]}
        endpoint = reverse("trip-locations-batch", args=[self.trip.pk])
        self.assertEqual(self.client.post(endpoint, payload, format="json").status_code, 201)
        self.assertEqual(self.client.post(endpoint, payload, format="json").status_code, 200)
        original.refresh_from_db()
        self.assertEqual(original.snapshot["point_inventory"]["count"], 0)
        self.assertEqual(self.trip.audit_reports.count(), 2)

    def test_end_time_cannot_cut_off_a_received_point(self):
        payload = {"point_id": str(uuid4()), "latitude": "0", "longitude": "0",
            "accuracy_m": "10", "recorded_at": (self.trip.started_at + timedelta(seconds=1)).isoformat()}
        response = self.client.post(reverse("trip-locations", args=[self.trip.pk]), payload, format="json")
        self.assertEqual(response.status_code, 201)
        self.assertEqual(self.finish(captured_at=self.trip.started_at.isoformat()).status_code, 400)

    def test_finish_response_contains_the_operation_receipt(self):
        response = self.finish()
        self.assertEqual(response.status_code, 200, response.data)
        self.assertEqual(str(response.data["finish_operation_id"]), self.operation)
