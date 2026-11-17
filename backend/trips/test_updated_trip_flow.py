from datetime import datetime, timedelta, timezone
from io import BytesIO
from tempfile import TemporaryDirectory
from uuid import uuid4

from django.core.files.uploadedfile import SimpleUploadedFile
from django.test import SimpleTestCase, override_settings
from django.urls import reverse
from PIL import Image
from rest_framework.test import APITestCase

from accounts.models import User
from vehicles.models import Vehicle
from .models import Trip
from .stops import detect_stops


class StopDetectionTests(SimpleTestCase):
    def test_only_continuous_accurate_samples_confirm_ten_minutes(self):
        start = datetime(2026, 1, 1, tzinfo=timezone.utc)
        samples = [
            (0, 0, 10, start + timedelta(seconds=30 * index))
            for index in range(21)
        ]
        self.assertEqual(detect_stops(samples[:-1]), [])
        self.assertEqual(detect_stops([samples[0], samples[-1]]), [])
        self.assertEqual(detect_stops([(*p[:2], 100, p[3]) for p in samples]), [])
        moving = [
            (0, index * 0.0001, accuracy, recorded_at)
            for index, (_, _, accuracy, recorded_at) in enumerate(samples)
        ]
        self.assertEqual(detect_stops(moving), [])
        self.assertEqual(detect_stops(samples)[0]["duration_seconds"], 600)


class UpdatedTripFlowTests(APITestCase):
    def setUp(self):
        directory = TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        settings = override_settings(MEDIA_ROOT=directory.name)
        settings.enable()
        self.addCleanup(settings.disable)
        self.driver = User.objects.create_user(username="fluxo_motorista", role=User.Role.DRIVER)
        self.client.force_authenticate(self.driver)
        self.planned_vehicle = self.create_vehicle("ABC1D23")
        self.selected_vehicle = self.create_vehicle("XYZ1A23")
        self.trip = Trip.objects.create(
            driver=self.driver,
            vehicle=self.planned_vehicle,
            origin="Empresa A",
            destination="Fazenda A",
        )

    def create_vehicle(self, plate):
        return Vehicle.objects.create(
            plate=plate, brand="Fiat", model="Strada", year=2024, current_km=15000,
        )

    def photo(self):
        buffer = BytesIO()
        Image.new("RGB", (32, 32), color="white").save(buffer, format="JPEG")
        return SimpleUploadedFile("hodometro.jpg", buffer.getvalue(), content_type="image/jpeg")

    def start_trip(self):
        return self.client.post(
            reverse("trip-start", args=[self.trip.pk]),
            {
                "vehicle_id": self.selected_vehicle.pk,
                "start_km": 15000,
                "start_odometer_photo": self.photo(),
            },
            format="multipart",
        )

    def test_available_vehicle_can_replace_the_planned_vehicle(self):
        response = self.client.get(reverse("trip-start-vehicles", args=[self.trip.pk]))
        self.assertEqual(response.status_code, 200)
        self.assertIn(self.selected_vehicle.pk, {row["id"] for row in response.data["results"]})
        self.assertEqual(self.start_trip().status_code, 200)
        self.trip.refresh_from_db()
        self.assertEqual(self.trip.vehicle_id, self.selected_vehicle.pk)

    def test_inactive_vehicle_is_rejected(self):
        self.selected_vehicle.status = Vehicle.Status.INACTIVE
        self.selected_vehicle.save(update_fields=["status"])
        self.assertEqual(self.start_trip().status_code, 400)
        self.trip.refresh_from_db()
        self.assertEqual(self.trip.status, Trip.Status.PLANNED)

    def test_late_batch_creates_one_version_and_retry_creates_none(self):
        self.assertEqual(self.start_trip().status_code, 200)
        response = self.client.post(
            reverse("trip-finish", args=[self.trip.pk]),
            {"end_km": 15020, "end_odometer_photo": self.photo()},
            format="multipart",
        )
        self.assertEqual(response.status_code, 200)
        self.trip.refresh_from_db()
        original = self.trip.audit_reports.get(version=1)
        self.assertNotEqual(original.snapshot["comparison"]["status"], "COMPARED")
        points = [
            {
                "point_id": str(uuid4()),
                "latitude": "0.000000",
                "longitude": "0.000000",
                "accuracy_m": "10.00",
                "recorded_at": self.trip.started_at.isoformat(),
            }
            for _ in range(2)
        ]
        url = f"/api/trips/{self.trip.pk}/locations/batch/"
        for expected in (201, 200):
            response = self.client.post(url, {"points": points}, format="json")
            self.assertEqual(response.status_code, expected, response.data)
        self.assertEqual(self.trip.audit_reports.count(), 2)
        self.assertEqual(self.trip.audit_reports.get(version=2).snapshot["point_inventory"]["count"], 2)
        original.refresh_from_db()
        self.assertEqual(original.snapshot["point_inventory"]["count"], 0)
