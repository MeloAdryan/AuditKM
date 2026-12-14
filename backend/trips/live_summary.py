from django.utils import timezone
from rest_framework.response import Response
from rest_framework.exceptions import PermissionDenied

from .gps_views import TripLocationView
from .gps_summary import summarize_gps
from .route_reference import serialize_point
from .stops import detect_stops
from .geofence import evaluate_trip_progress


class TripLiveSummaryView(TripLocationView):
    http_method_names = ["get", "head", "options"]

    def get(self, request, trip_id):
        if not request.user.is_active:
            raise PermissionDenied("Esta conta não está ativa.")
        trip = self.get_trip(request, trip_id)
        snapshot_at = timezone.now()
        period_end = min(trip.ended_at, snapshot_at) if trip.ended_at else snapshot_at
        locations = list(trip.locations.filter(recorded_at__lte=period_end).order_by("recorded_at", "id"))
        stops = detect_stops(
            ((point.latitude, point.longitude, point.accuracy_m, point.recorded_at) for point in locations),
            trip.place_snapshot,
        )
        summary = summarize_gps(
            (serialize_point(point) for point in locations), trip.started_at, period_end,
            trip.traveled_km, stops,
        )
        latest = locations[-1] if locations else None
        elapsed = max(0, int((period_end - trip.started_at).total_seconds())) if trip.started_at else None
        response = Response({
            "trip_id": trip.pk,
            "status": trip.status,
            "started_at": trip.started_at,
            "ended_at": trip.ended_at,
            "start_km": trip.start_km,
            "end_km": trip.end_km,
            "snapshot_at": snapshot_at,
            "elapsed_seconds": elapsed,
            "distance_scope": "SERVER_RECEIVED_POINTS",
            "progress": evaluate_trip_progress(trip),
            "gps": summary,
            "last_point": None if latest is None else {
                "recorded_at": latest.recorded_at,
                "accuracy_m": latest.accuracy_m,
            },
        })
        response["Cache-Control"] = "private, no-store"
        return response
