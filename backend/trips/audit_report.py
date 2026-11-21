from json import dumps, loads
from datetime import datetime

from django.db import transaction
from django.db.models import Count, Max
from rest_framework import serializers
from rest_framework.exceptions import ValidationError

from .geofence import distance_m, evaluate_trip_progress
from .models import Trip, TripAuditReport
from .route_comparison import MAX_POINTS, MAX_GAP_SECONDS, compare_outbound_route, qualified_segments
from .route_reference import serialize_point
from .stops import detect_trip_stops


class AuditReportInput(serializers.Serializer):
    justification = serializers.CharField(
        max_length=2000, required=False, allow_blank=True, default="",
    )


def point_inventory(trip):
    return trip.locations.aggregate(count=Count("pk"), last_id=Max("pk"))


@transaction.atomic
def generate_report(trip_id, actor, justification):
    trip = Trip.objects.select_for_update().get(pk=trip_id)
    if trip.status != Trip.Status.COMPLETED:
        raise ValidationError({"detail": "Finalize a viagem antes de gerar o relatório."})

    inventory = point_inventory(trip)
    progress = evaluate_trip_progress(trip)
    track = []
    if inventory["count"] <= MAX_POINTS:
        track = [
            serialize_point(point)
            for point in trip.locations.order_by("recorded_at", "id").iterator()
        ]

    comparison = compare_outbound_route(trip)
    if comparison["status"] != "COMPARED" and track:
        segments = qualified_segments(track)
        gps_km = round(sum(
            distance_m(left["latitude"], left["longitude"], right["latitude"], right["longitude"])
            for left, right in segments
        ) / 1000, 3) if segments else None
        complete = (
            bool(segments) and len(segments) == len(track) - 1
            and trip.started_at is not None and trip.ended_at is not None
            and 0 <= (datetime.fromisoformat(track[0]["recorded_at"]) - trip.started_at).total_seconds() <= MAX_GAP_SECONDS
            and 0 <= (trip.ended_at - datetime.fromisoformat(track[-1]["recorded_at"])).total_seconds() <= MAX_GAP_SECONDS
        )
        comparison.update({
            "gps_km": gps_km,
            "gps_coverage": "ESTIMATED" if complete else "PARTIAL",
            "km_difference": round(gps_km - trip.traveled_km, 3)
            if complete and gps_km is not None and trip.traveled_km is not None else None,
        })

    snapshot = {
        "origin": trip.origin,
        "destination": trip.destination,
        "vehicle_plate": trip.vehicle.plate,
        "driver": trip.driver.get_username(),
        "start_km": trip.start_km,
        "end_km": trip.end_km,
        "odometer_km": trip.traveled_km,
        "started_at": isoformat(trip.started_at),
        "ended_at": isoformat(trip.ended_at),
        "progress": {
            key: value if key == "status" else isoformat(value)
            for key, value in progress.items()
        },
        "point_inventory": inventory,
        "pending_status": "UNKNOWN",
        "track_omitted": inventory["count"] > MAX_POINTS,
        "track": track,
        "stops": detect_trip_stops(trip) if track else [],
        "photo_names": {
            "start": trip.start_odometer_photo.name or "",
            "end": trip.end_odometer_photo.name or "",
        },
        "comparison": comparison,
    }

    snapshot = loads(dumps(snapshot))
    latest = trip.audit_reports.first()
    if latest and latest.snapshot == snapshot and latest.justification == justification:
        return latest, False

    return TripAuditReport.objects.create(
        trip=trip,
        version=1 if latest is None else latest.version + 1,
        generated_by=actor,
        justification=justification,
        snapshot=snapshot,
    ), True


def isoformat(value):
    return value.isoformat() if value is not None else None


def report_data(report, inventory, include_snapshot=False):
    data = {
        "version": report.version,
        "generated_at": report.generated_at,
        "generated_by": report.generated_by.get_username(),
        "justification": report.justification,
        "received_points": report.snapshot["point_inventory"]["count"],
        "has_new_points": report.snapshot["point_inventory"] != inventory,
    }
    if include_snapshot:
        data["snapshot"] = {
            key: value for key, value in report.snapshot.items() if key != "photo_names"
        }
    return data
