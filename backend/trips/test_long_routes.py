from datetime import datetime, timedelta, timezone
from random import Random
from types import SimpleNamespace
from unittest.mock import patch
from uuid import uuid4

from django.test import SimpleTestCase, TestCase
from accounts.models import User
from vehicles.models import Vehicle
from .audit_report import generate_report
from .models import Trip, TripLocation
from .route_comparison import assess_point, compare_outbound_route, distance_to_segment, qualified_segments
from .segment_index import SegmentIndex


START = datetime(2026, 11, 29, 12, tzinfo=timezone.utc)


def point(index, latitude=-9.97, longitude=-67.81, accuracy=8):
    return {"latitude": latitude, "longitude": longitude, "accuracy_m": accuracy,
            "recorded_at": (START + timedelta(seconds=index * 10)).isoformat()}


class SegmentIndexTests(SimpleTestCase):
    def test_index_matches_original_full_search(self):
        random = Random(547)
        points = [point(i, -9.97 + random.random() * .02,
                        -67.81 + random.random() * .02, random.randrange(1, 38)) for i in range(300)]
        segments = qualified_segments(points)
        index = SegmentIndex(segments, distance_to_segment)
        for i in range(50):
            query = point(i, -9.98 + random.random() * .04, -67.82 + random.random() * .04)
            for complete in (True, False):
                self.assertEqual(assess_point(query, segments, complete),
                                 assess_point(query, segments, complete, index))

    def test_antimeridian_uses_safe_fallback(self):
        segments = qualified_segments([point(0, 0, 179.99), point(1, 0, -179.99)])
        query = point(0, 0.001, 180)
        self.assertEqual(assess_point(query, segments, True),
                         assess_point(query, segments, True, SegmentIndex(segments, distance_to_segment)))

    def test_missing_reference_coverage_keeps_indeterminate_assessment(self):
        segments = qualified_segments([point(0), point(1, longitude=-67.80)])
        query = point(1, latitude=-9.95)
        result = assess_point(query, segments, False, SegmentIndex(segments, distance_to_segment))
        self.assertEqual(result["assessment"], "INDETERMINATE")

    def test_index_avoids_distant_segments_when_bounds_prove_unnecessary(self):
        segments = qualified_segments([point(i, 0, i * .001) for i in range(1000)])
        calls = []
        def distance(query, start, end):
            calls.append(1)
            return distance_to_segment(query, start, end)
        query = point(0, 0, .5005)
        result = assess_point(query, segments, True, SegmentIndex(segments, distance))
        self.assertEqual(result["assessment"], "WITHIN_TOLERANCE")
        self.assertLess(len(calls), len(segments))

    def test_non_finite_coordinate_is_indeterminate(self):
        segments = qualified_segments([point(0), point(1, longitude=-67.80)])
        result = assess_point(point(0, latitude=float("nan")), segments, True, SegmentIndex(segments, distance_to_segment))
        self.assertEqual(result["assessment"], "INDETERMINATE")

    def test_comparison_accepts_more_than_1500_points_in_trip_and_reference(self):
        points = [point(i, latitude=-9.97 + i * .000001) for i in range(1801)]
        trip = SimpleNamespace(status=Trip.Status.COMPLETED, origin_place_id=1,
            destination_place_id=2, place_snapshot={"test": True}, pk=1,
            started_at=START, ended_at=START + timedelta(seconds=18000), traveled_km=1)
        reference = SimpleNamespace(points=points, pk=2, source_trip_id=3)
        with patch("trips.route_comparison.RouteReference.objects.filter") as query, patch(
            "trips.route_comparison.evaluate_trip_progress",
            return_value={"departed_at": trip.started_at, "arrived_at": trip.ended_at},
        ):
            query.return_value.exclude.return_value.order_by.return_value.first.return_value = reference
            result = compare_outbound_route(trip, preloaded_points=points)
        self.assertEqual(result["status"], "COMPARED")
        self.assertEqual(result["analyzed_points"], 1801)
        self.assertEqual(result["reference_point_count"], 1801)
        self.assertEqual(len(result["outbound_points"]), 1801)


class LongReportTests(TestCase):
    @classmethod
    def setUpTestData(cls):
        cls.driver = User.objects.create_user(username="long_driver", role=User.Role.DRIVER)
        cls.manager = User.objects.create_user(username="long_manager", role=User.Role.MANAGER)
        vehicle = Vehicle.objects.create(plate="LNG1A23", brand="Fiat", model="Strada", year=2024, current_km=100)
        cls.trip = Trip.objects.create(driver=cls.driver, vehicle=vehicle,
            origin="Origem", destination="Destino", status=Trip.Status.COMPLETED,
            start_km=100, end_km=100, started_at=START,
            ended_at=START + timedelta(seconds=16990),
            start_odometer_photo="tests/start.jpg", end_odometer_photo="tests/end.jpg")
        TripLocation.objects.bulk_create([
            TripLocation(trip=cls.trip, point_id=uuid4(), latitude="-9.9700000",
                longitude="-67.8100000", accuracy_m="8.00", recorded_at=START + timedelta(seconds=i * 10))
            for i in range(1700)
        ], batch_size=500)

    def test_snapshot_preserves_all_points_after_previous_limit(self):
        report, _ = generate_report(self.trip.pk, self.manager, "")
        self.assertFalse(report.snapshot["track_omitted"])
        self.assertEqual(len(report.snapshot["track"]), 1700)
        self.assertEqual(report.snapshot["gps_audit"]["received_points"], 1700)

    def test_late_point_creates_new_version_without_changing_previous_snapshot(self):
        original, _ = generate_report(self.trip.pk, self.manager, "")
        TripLocation.objects.create(trip=self.trip, point_id=uuid4(), latitude="-9.9700000",
            longitude="-67.8100000", accuracy_m="8.00", recorded_at=START + timedelta(seconds=5))
        updated, created = generate_report(self.trip.pk, self.manager, "")
        original.refresh_from_db()
        self.assertTrue(created)
        self.assertEqual(updated.version, original.version + 1)
        self.assertEqual(len(original.snapshot["track"]), 1700)
        self.assertEqual(len(updated.snapshot["track"]), 1701)
