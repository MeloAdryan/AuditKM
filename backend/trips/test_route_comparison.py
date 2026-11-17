from django.test import SimpleTestCase

from .route_comparison import assess_point, qualified_segments


def point(latitude, longitude, accuracy, second):
    return {
        "latitude": latitude,
        "longitude": longitude,
        "accuracy_m": accuracy,
        "recorded_at": f"2026-11-15T12:00:{second:02d}+00:00",
    }


class RouteComparisonTests(SimpleTestCase):
    def test_distance_is_measured_against_the_segment(self):
        segments = qualified_segments([
            point("0", "0", "10", 0),
            point("0", "0.01", "10", 30),
        ])
        result = assess_point(point("0", "0.005", "10", 15), segments, True)

        self.assertEqual(result["assessment"], "WITHIN_TOLERANCE")
        self.assertEqual(result["distance_m"], 0)

    def test_uncertainty_and_reference_gaps_prevent_deviation_alert(self):
        segments = qualified_segments([
            point("0", "0", "10", 0),
            point("0", "0.01", "10", 30),
        ])
        far = point("0.002", "0.005", "10", 15)
        inaccurate = point("0.002", "0.005", "38", 15)

        self.assertEqual(assess_point(far, segments, True)["assessment"], "POSSIBLE_DEVIATION")
        self.assertEqual(assess_point(far, segments, False)["assessment"], "INDETERMINATE")
        self.assertEqual(assess_point(inaccurate, segments, True)["assessment"], "INDETERMINATE")
