from datetime import timedelta
from unittest.mock import patch
from uuid import uuid4

from django.urls import reverse
from django.utils import timezone
from rest_framework.test import APITestCase

from accounts.models import User
from vehicles.models import Vehicle
from .models import Trip, TripLocation


class LiveSummaryTests(APITestCase):
    def setUp(self):
        self.driver = User.objects.create_user(username="home_driver", role="DRIVER")
        self.other = User.objects.create_user(username="home_other", role="DRIVER")
        vehicle = Vehicle.objects.create(plate="HME1A23", brand="Fiat", model="Strada", year=2024, current_km=1000)
        self.now = timezone.now()
        self.start = self.now - timedelta(minutes=15)
        self.trip = Trip.objects.create(driver=self.driver, vehicle=vehicle, origin="Base", destination="Destino",
            status="IN_PROGRESS", start_km=1000, started_at=self.start)
        self.url = reverse("trip-live-summary", args=[self.trip.pk])
        self.client.force_authenticate(self.driver)

    def point(self, seconds, longitude=0, accuracy=5):
        return TripLocation.objects.create(trip=self.trip, point_id=uuid4(), latitude=0, longitude=longitude,
            accuracy_m=accuracy, recorded_at=self.start + timedelta(seconds=seconds))

    def get_summary(self):
        with patch("trips.live_summary.timezone.now", return_value=self.now):
            return self.client.get(self.url)

    def test_without_points_distance_is_unknown_not_zero(self):
        response = self.get_summary()
        self.assertEqual(response.status_code, 200)
        self.assertIsNone(response.data["gps"]["gps_km"])
        self.assertEqual(response.data["elapsed_seconds"], 900)
        self.assertEqual(response["Cache-Control"], "private, no-store")

    def test_qualified_segments_are_distinct_from_full_trip_coverage(self):
        self.point(0)
        self.point(10, ".0001")
        self.point(20, ".0002")
        response = self.get_summary()
        self.assertAlmostEqual(response.data["gps"]["gps_km"], .022, places=3)
        self.assertEqual(response.data["distance_scope"], "SERVER_RECEIVED_POINTS")
        self.assertEqual(response.data["gps"]["coverage_status"], "PARTIAL")
        self.assertEqual(response.data["gps"]["received_points"], 3)

    def test_gap_does_not_become_a_distance_segment(self):
        self.point(0)
        self.point(100, ".01")
        self.assertIsNone(self.get_summary().data["gps"]["gps_km"])

    def test_poor_accuracy_does_not_become_a_distance_segment(self):
        self.point(0, accuracy=100)
        self.point(10, ".0001", accuracy=100)
        self.assertIsNone(self.get_summary().data["gps"]["gps_km"])

    def test_stationary_period_is_not_accumulated_as_gps_drift(self):
        for seconds in range(0, 611, 10):
            self.point(seconds, ".0001" if seconds % 20 else 0)
        response = self.get_summary()
        self.assertEqual(response.data["gps"]["gps_km"], 0)

    def test_future_point_is_not_counted_before_snapshot(self):
        self.point(901, ".01")
        self.assertIsNone(self.get_summary().data["last_point"])

    def test_driver_cannot_read_another_drivers_trip(self):
        self.client.force_authenticate(self.other)
        self.assertEqual(self.get_summary().status_code, 404)

    def test_authentication_is_required(self):
        self.client.force_authenticate(None)
        self.assertEqual(self.get_summary().status_code, 401)

    def test_inactive_account_cannot_read_summary(self):
        self.driver.is_active = False
        self.assertEqual(self.get_summary().status_code, 403)

    def test_summary_considers_more_than_a_track_page(self):
        self.start = self.now - timedelta(seconds=6200)
        self.trip.started_at = self.start
        self.trip.save(update_fields=["started_at"])
        TripLocation.objects.bulk_create([
            TripLocation(trip=self.trip, point_id=uuid4(), latitude=0, longitude=index * .0001,
                accuracy_m=5, recorded_at=self.start + timedelta(seconds=index * 10))
            for index in range(620)
        ])
        response = self.get_summary()
        self.assertEqual(response.data["gps"]["received_points"], 620)
        self.assertGreater(response.data["gps"]["gps_km"], 6)

    def test_impossible_speed_is_excluded(self):
        self.point(0)
        self.point(1, ".1")
        response = self.get_summary()
        self.assertIsNone(response.data["gps"]["gps_km"])
        self.assertEqual(response.data["gps"]["speed_rejected_intervals"], 1)

    def test_elapsed_stops_at_completion(self):
        self.trip.status = "COMPLETED"
        self.trip.ended_at = self.start + timedelta(seconds=60)
        self.trip.end_km = 1001
        self.trip.save(update_fields=["status", "ended_at", "end_km"])
        self.assertEqual(self.get_summary().data["elapsed_seconds"], 60)


    def prepare_progress_places(self):
        self.trip.place_snapshot = {
            "origin": {"id": 1, "name": "Base", "latitude": 0, "longitude": 0, "radius_m": 100},
            "destination": {"id": 2, "name": "Destino", "latitude": 0, "longitude": .01, "radius_m": 100},
        }
        self.trip.save(update_fields=["place_snapshot"])

    def test_live_progress_without_place_reference_is_explicit(self):
        progress = self.get_summary().data["progress"]
        self.assertEqual(progress["status"], "NO_PLACE_REFERENCE")
        self.assertIsNone(progress["departed_at"])
        self.assertIsNone(progress["arrived_at"])
        self.assertIsNone(progress["returned_at"])

    def test_live_progress_requires_destination_stay(self):
        self.prepare_progress_places()
        self.point(0)
        self.point(10, ".005")
        self.point(20, ".01")
        progress = self.get_summary().data["progress"]
        self.assertIsNotNone(progress["departed_at"])
        self.assertIsNone(progress["arrived_at"])
        self.point(50, ".01")
        progress = self.get_summary().data["progress"]
        self.assertIsNotNone(progress["arrived_at"])
        self.assertIsNone(progress["returned_at"])
        self.point(70)
        self.assertIsNotNone(self.get_summary().data["progress"]["returned_at"])

    def test_live_progress_can_confirm_arrival_without_observed_departure(self):
        self.prepare_progress_places()
        self.point(0, ".005")
        self.point(10, ".01")
        self.point(40, ".01")
        progress = self.get_summary().data["progress"]
        self.assertIsNone(progress["departed_at"])
        self.assertIsNotNone(progress["arrived_at"])
