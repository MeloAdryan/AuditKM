from datetime import datetime, timedelta, timezone
from django.test import SimpleTestCase
from .gps_summary import summarize_gps


class GpsSummaryTests(SimpleTestCase):
    def setUp(self):
        self.start = datetime(2026, 11, 22, 12, tzinfo=timezone.utc)

    def point(self, seconds, latitude=-9.97, accuracy=8):
        return {"latitude": latitude, "longitude": -67.81, "accuracy_m": accuracy,
                "recorded_at": (self.start + timedelta(seconds=seconds)).isoformat()}

    def summary(self, points, seconds=60, odometer=1, stops=()):
        return summarize_gps(points, self.start, self.start + timedelta(seconds=seconds), odometer, stops)

    def test_no_points_is_not_zero_distance(self):
        result = self.summary([])
        self.assertIsNone(result["gps_km"])
        self.assertEqual(result["coverage_percent"], 0)
        self.assertIsNone(result["difference_km"])

    def test_continuous_points_allow_comparison(self):
        result = self.summary([self.point(i, -9.97 + i * 0.00001) for i in range(0, 61, 10)])
        self.assertEqual(result["comparison_status"], "AVAILABLE")
        self.assertEqual(result["coverage_percent"], 100)
        self.assertAlmostEqual(result["gps_km"], 0.067, places=3)
        self.assertAlmostEqual(result["difference_km"], -0.933, places=3)

    def test_gap_does_not_create_an_invented_segment(self):
        result = self.summary([self.point(0), self.point(10), self.point(120)], seconds=120)
        self.assertEqual(result["comparison_status"], "PARTIAL_DATA")
        self.assertEqual(result["covered_seconds"], 10)
        self.assertIsNone(result["difference_km"])

    def test_bad_accuracy_breaks_both_adjacent_segments(self):
        result = self.summary([self.point(0), self.point(10, accuracy=100), self.point(20)], seconds=20)
        self.assertIsNone(result["gps_km"])

    def test_known_stop_suppresses_stationary_jitter(self):
        points = [self.point(i, -9.97 + (0.00001 if i % 20 else 0)) for i in range(0, 601, 10)]
        stop = {"started_at": self.start.isoformat(), "ended_at": (self.start + timedelta(seconds=600)).isoformat()}
        result = self.summary(points, seconds=600, odometer=0, stops=[stop])
        self.assertEqual(result["gps_km"], 0)
        self.assertEqual(result["coverage_percent"], 100)
        self.assertIsNone(result["difference_percent"])

    def test_large_jump_is_flagged_and_excluded(self):
        result = self.summary([self.point(0), self.point(10, latitude=-8)], seconds=10)
        self.assertEqual(result["speed_rejected_intervals"], 1)
        self.assertIsNone(result["gps_km"])

    def test_more_than_1500_points_are_summarized(self):
        result = self.summary((self.point(i) for i in range(0, 16010, 10)), seconds=16000)
        self.assertEqual(result["received_points"], 1601)
        self.assertEqual(result["qualified_intervals"], 1600)

    def test_missing_odometer_does_not_prevent_gps_summary(self):
        result = self.summary([self.point(0), self.point(60)], odometer=None)
        self.assertEqual(result["gps_km"], 0)
        self.assertEqual(result["comparison_status"], "NO_ODOMETER")

    def test_start_and_end_margins_are_counted_as_uncovered_time(self):
        result = self.summary([self.point(10), self.point(50)])
        self.assertEqual(result["coverage_percent"], 66.67)
        self.assertEqual(result["uncovered_seconds"], 20)

    def test_duplicate_timestamp_does_not_inflate_covered_time(self):
        result = self.summary([self.point(0), self.point(0), self.point(60)])
        self.assertEqual(result["covered_seconds"], 60)
        self.assertEqual(result["comparison_status"], "PARTIAL_DATA")
