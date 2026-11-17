from .geofence import classify_position, distance_m


MIN_STOP_SECONDS = 600
MAX_SAMPLE_GAP_SECONDS = 60
MAX_ACCURACY_M = 40
STOP_RADIUS_M = 40


def detect_trip_stops(trip):
    points = trip.locations.order_by("recorded_at", "id").values_list(
        "latitude", "longitude", "accuracy_m", "recorded_at",
    )
    return detect_stops(points.iterator(chunk_size=1000), trip.place_snapshot)


def detect_stops(points, place_snapshot=None):
    stops = []
    anchor = previous = None

    def finish_stop():
        if anchor is None or previous is None:
            return
        latitude, longitude, accuracy, started_at = anchor
        ended_at = previous[3]
        duration = (ended_at - started_at).total_seconds()
        if duration < MIN_STOP_SECONDS:
            return
        place = next((
            role for role, reference in (place_snapshot or {}).items()
            if role in {"origin", "destination"}
            and classify_position(latitude, longitude, accuracy, reference) == "INSIDE"
        ), None)
        stops.append({
            "latitude": float(latitude),
            "longitude": float(longitude),
            "started_at": started_at.isoformat(),
            "ended_at": ended_at.isoformat(),
            "duration_seconds": int(duration),
            "place": place,
        })

    for point in points:
        latitude, longitude, accuracy, recorded_at = point
        if accuracy is None or not 0 <= accuracy <= MAX_ACCURACY_M:
            finish_stop()
            anchor = previous = None
            continue

        if anchor is not None and (
            (recorded_at - previous[3]).total_seconds() > MAX_SAMPLE_GAP_SECONDS
            or distance_m(anchor[0], anchor[1], latitude, longitude) > STOP_RADIUS_M
        ):
            finish_stop()
            anchor = None

        if anchor is None:
            anchor = point
        previous = point

    finish_stop()
    return stops
