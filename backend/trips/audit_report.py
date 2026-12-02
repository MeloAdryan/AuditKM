from json import dumps, loads

from django.db import transaction
from django.db.models import Count, Max
from rest_framework import serializers
from rest_framework.exceptions import ValidationError

from .geofence import evaluate_trip_progress
from .models import Trip, TripAuditReport, RouteReference
from .route_comparison import compare_outbound_route
from .route_reference import serialize_point
from .gps_summary import summarize_trip_gps
from .stops import detect_trip_stops, detect_trip_gaps, STOP_DETECTION_VERSION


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
    track = [
        serialize_point(point)
        for point in trip.locations.order_by("recorded_at", "id").iterator(chunk_size=1000)
    ]
    comparison = compare_outbound_route(trip, preloaded_points=track)
    if comparison.get("status") == "COMPARED":
        reference = RouteReference.objects.select_related("approved_by").filter(pk=comparison["reference_id"]).first()
        if reference is not None:
            comparison["reference_approved_at"] = reference.approved_at.isoformat()
            comparison["reference_approved_by"] = reference.approved_by.get_username()

    stops = detect_trip_stops(trip)
    gps_audit = summarize_trip_gps(trip, stops)
    comparison.update({
        "gps_km": gps_audit["gps_km"],
        "gps_coverage": gps_audit["coverage_status"],
        "km_difference": gps_audit["difference_km"],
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
        "track_omitted": False,
        "track": track,
        "stops": stops,
        "gps_audit": gps_audit,
        "gps_gaps": detect_trip_gaps(trip),
        "stop_detection": {
            "version": STOP_DETECTION_VERSION,
            "minimum_seconds": 600,
            "maximum_sample_gap_seconds": 60,
            "maximum_accuracy_m": 40,
            "radius_m": 40,
        },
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
