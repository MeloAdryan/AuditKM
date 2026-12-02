from datetime import datetime, timedelta, timezone
from django.test import SimpleTestCase
from .stops import detect_stops, detect_gaps


class StopAndGapTests(SimpleTestCase):
    def setUp(self):
        self.start = datetime(2026, 11, 22, 12, tzinfo=timezone.utc)

    def sample(self, seconds, accuracy=8, latitude=-9.97, longitude=-67.81):
        return latitude, longitude, accuracy, self.start + timedelta(seconds=seconds)

    def test_exactly_ten_minutes_qualifies(self):
        stops = detect_stops([self.sample(i) for i in range(0, 601, 10)])
        self.assertEqual(len(stops), 1)
        self.assertEqual(stops[0]["duration_seconds"], 600)
        self.assertEqual(stops[0]["sample_count"], 61)

    def test_less_than_ten_minutes_does_not_qualify(self):
        self.assertEqual(detect_stops([self.sample(i) for i in range(0, 600, 10)]), [])

    def test_two_points_ten_minutes_apart_are_gap_not_stop(self):
        points = [self.sample(0), self.sample(600)]
        self.assertEqual(detect_stops(points), [])
        self.assertEqual(detect_gaps(points)[0]["duration_seconds"], 600)

    def test_bad_accuracy_breaks_continuity(self):
        points = [self.sample(i, accuracy=100 if i == 300 else 8) for i in range(0, 601, 10)]
        self.assertEqual(detect_stops(points), [])

    def test_invalid_coordinate_breaks_continuity(self):
        points = [self.sample(i, latitude=float("nan") if i == 300 else -9.97) for i in range(0, 601, 10)]
        self.assertEqual(detect_stops(points), [])

    def test_displacement_outside_radius_is_not_stop(self):
        points = [self.sample(i, latitude=-9.97 + i * 0.00001) for i in range(0, 601, 10)]
        self.assertEqual(detect_stops(points), [])

    def test_sixty_second_intervals_are_allowed(self):
        self.assertEqual(len(detect_stops([self.sample(i) for i in range(0, 601, 60)])), 1)

    def test_no_points_reports_whole_trip_as_gap(self):
        gaps = detect_gaps([], self.start, self.start + timedelta(minutes=12))
        self.assertEqual(gaps[0]["kind"], "NO_POINTS")
        self.assertEqual(gaps[0]["duration_seconds"], 720)

    def test_reports_initial_internal_and_final_gaps(self):
        points = [self.sample(120), self.sample(240)]
        gaps = detect_gaps(points, self.start, self.start + timedelta(seconds=360))
        self.assertEqual([g["kind"] for g in gaps], ["BEFORE_FIRST_POINT", "BETWEEN_POINTS", "AFTER_LAST_POINT"])
        self.assertEqual(sum(g["duration_seconds"] for g in gaps), 360)

    def test_late_sample_reduces_gap_on_recalculation(self):
        self.assertEqual(len(detect_gaps([self.sample(0), self.sample(120)])), 1)
        self.assertEqual(detect_gaps([self.sample(0), self.sample(60), self.sample(120)]), [])

    def test_stop_end_is_last_observed_sample(self):
        points = [self.sample(i) for i in range(0, 601, 10)]
        self.assertEqual(detect_stops(points)[0]["ended_at"], self.sample(600)[3].isoformat())

    def test_place_label_requires_all_samples_inside(self):
        places = {"origin": {"latitude": -9.97, "longitude": -67.81, "radius_m": 20}}
        points = [self.sample(i, latitude=-9.97 + (0.00015 if i == 300 else 0)) for i in range(0, 601, 10)]
        self.assertIsNone(detect_stops(points, places)[0]["place"])
