from datetime import datetime
from math import cos, hypot, radians

from .geofence import EARTH_RADIUS_M, distance_m, evaluate_trip_progress
from .models import RouteReference, Trip
from .route_reference import serialize_point


MAX_ACCURACY_M = 37
DEVIATION_TOLERANCE_M = 100
MAX_GAP_SECONDS = 60
MAX_POINTS = 1500


def compare_outbound_route(trip):
    if trip.status != Trip.Status.COMPLETED:
        return {"status": "TRIP_NOT_COMPLETED"}

    if not trip.origin_place_id or not trip.destination_place_id or not trip.place_snapshot:
        return {"status": "NO_PLACE_REFERENCE"}

    reference = (
        RouteReference.objects.filter(
            origin_place_id=trip.origin_place_id,
            destination_place_id=trip.destination_place_id,
        )
        .exclude(source_trip_id=trip.pk)
        .order_by("-id")
        .first()
    )
    if reference is None:
        return {"status": "NO_REFERENCE"}

    if len(reference.points) > MAX_POINTS:
        return {"status": "TRACK_TOO_LARGE"}

    progress = evaluate_trip_progress(trip)
    if progress["departed_at"] is None or progress["arrived_at"] is None:
        return {"status": "NO_OBSERVED_OUTBOUND"}

    rows = list(trip.locations.order_by("recorded_at", "id")[:MAX_POINTS + 1])
    if len(rows) > MAX_POINTS:
        return {"status": "TRACK_TOO_LARGE"}

    points = [serialize_point(row) for row in rows]
    outbound = [
        point for row, point in zip(rows, points)
        if progress["departed_at"] <= row.recorded_at <= progress["arrived_at"]
    ]
    reference_segments = qualified_segments(reference.points)
    if not reference_segments:
        return {"status": "INSUFFICIENT_REFERENCE"}

    assessed = [
        assess_point(point, reference_segments, len(reference_segments) == len(reference.points) - 1)
        for point in outbound
    ]
    gps_segments = qualified_segments(points)
    gps_km = None
    if gps_segments:
        gps_km = round(sum(
            distance_m(a["latitude"], a["longitude"], b["latitude"], b["longitude"])
            for a, b in gps_segments
        ) / 1000, 3)

    complete_coverage = bool(gps_segments) and len(gps_segments) == len(points) - 1
    complete_coverage = (
        complete_coverage and trip.started_at is not None and trip.ended_at is not None
        and 0 <= (rows[0].recorded_at - trip.started_at).total_seconds() <= MAX_GAP_SECONDS
        and 0 <= (trip.ended_at - rows[-1].recorded_at).total_seconds() <= MAX_GAP_SECONDS
    )
    odometer_km = trip.traveled_km

    return {
        "status": "COMPARED",
        "reference_id": reference.pk,
        "reference_trip_id": reference.source_trip_id,
        "reference_segments": reference_segments,
        "outbound_points": assessed,
        "deviation_tolerance_m": DEVIATION_TOLERANCE_M,
        "max_accuracy_m": MAX_ACCURACY_M,
        "max_gap_seconds": MAX_GAP_SECONDS,
        "gps_km": gps_km,
        "odometer_km": odometer_km,
        "gps_coverage": "ESTIMATED" if complete_coverage else "PARTIAL",
        "km_difference": (
            round(gps_km - odometer_km, 3)
            if complete_coverage and gps_km is not None and odometer_km is not None
            else None
        ),
    }


def qualified_segments(points):
    segments = []
    for left, right in zip(points, points[1:]):
        if not usable(left) or not usable(right):
            continue
        gap = datetime.fromisoformat(right["recorded_at"]) - datetime.fromisoformat(left["recorded_at"])
        if 0 < gap.total_seconds() <= MAX_GAP_SECONDS:
            segments.append((left, right))
    return segments


def usable(point):
    accuracy = point["accuracy_m"]
    return accuracy is not None and 0 <= float(accuracy) <= MAX_ACCURACY_M


def assess_point(point, segments, reference_has_coverage):
    if not usable(point):
        return {**point, "assessment": "INDETERMINATE", "distance_m": None}

    nearest, minimum, maximum = float("inf"), float("inf"), float("inf")
    for start, end in segments:
        distance = distance_to_segment(point, start, end)
        margin = float(point["accuracy_m"]) + max(
            float(start["accuracy_m"]), float(end["accuracy_m"]),
        )
        nearest = min(nearest, distance)
        minimum = min(minimum, distance - margin)
        maximum = min(maximum, distance + margin)

    if reference_has_coverage and minimum > DEVIATION_TOLERANCE_M:
        assessment = "POSSIBLE_DEVIATION"
    elif maximum <= DEVIATION_TOLERANCE_M:
        assessment = "WITHIN_TOLERANCE"
    else:
        assessment = "INDETERMINATE"

    return {**point, "assessment": assessment, "distance_m": round(nearest, 1)}


def distance_to_segment(point, start, end):
    latitude = float(point["latitude"])
    longitude = float(point["longitude"])
    longitude_scale = cos(radians(latitude))

    def project(position):
        delta = (float(position["longitude"]) - longitude + 180) % 360 - 180
        return (
            EARTH_RADIUS_M * radians(delta) * longitude_scale,
            EARTH_RADIUS_M * radians(float(position["latitude"]) - latitude),
        )

    ax, ay = project(start)
    bx, by = project(end)
    dx, dy = bx - ax, by - ay
    length_squared = dx * dx + dy * dy

    if not length_squared:
        return hypot(ax, ay)

    fraction = max(0, min(1, -(ax * dx + ay * dy) / length_squared))
    return hypot(ax + fraction * dx, ay + fraction * dy)

