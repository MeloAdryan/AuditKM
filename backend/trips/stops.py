from math import isfinite

from .geofence import classify_position, distance_m


MIN_STOP_SECONDS = 600
MAX_SAMPLE_GAP_SECONDS = 60
MAX_ACCURACY_M = 40
STOP_RADIUS_M = 40
STOP_DETECTION_VERSION = 2


def trip_samples(trip):
    return trip.locations.order_by("recorded_at", "id").values_list(
        "latitude", "longitude", "accuracy_m", "recorded_at",
    ).iterator(chunk_size=1000)


def detect_trip_stops(trip):
    return detect_stops(trip_samples(trip), trip.place_snapshot)


def valid_position(latitude, longitude, accuracy):
    try:
        lat, lon, error = float(latitude), float(longitude), float(accuracy)
        return (
            all(isfinite(value) for value in (lat, lon, error))
            and -90 <= lat <= 90 and -180 <= lon <= 180
            and 0 <= error <= MAX_ACCURACY_M
        )
    except (TypeError, ValueError, OverflowError):
        return False


def detect_stops(points, place_snapshot=None):
    """Exige amostras continuas na mesma area; nao estende o fim da parada."""
    stops = []
    anchor = previous = None
    samples = 0
    max_accuracy = 0.0
    inside_places = set()

    def places_for(point):
        latitude, longitude, accuracy, _ = point
        return {
            role for role, reference in (place_snapshot or {}).items()
            if role in {"origin", "destination"} and isinstance(reference, dict)
            and {"latitude", "longitude", "radius_m"} <= reference.keys()
            and classify_position(latitude, longitude, accuracy, reference) == "INSIDE"
        }

    def finish_stop():
        if anchor is None or previous is None:
            return
        duration = (previous[3] - anchor[3]).total_seconds()
        if duration < MIN_STOP_SECONDS:
            return
        place = next((role for role in ("origin", "destination") if role in inside_places), None)
        stops.append({
            "latitude": float(anchor[0]), "longitude": float(anchor[1]),
            "started_at": anchor[3].isoformat(), "ended_at": previous[3].isoformat(),
            "duration_seconds": int(duration), "place": place,
            "sample_count": samples, "max_accuracy_m": max_accuracy,
        })

    for point in points:
        latitude, longitude, accuracy, recorded_at = point
        if not valid_position(latitude, longitude, accuracy):
            finish_stop()
            anchor = previous = None
            continue

        if anchor is not None:
            interval = (recorded_at - previous[3]).total_seconds()
            if interval <= 0:
                # Duplicatas temporais nao fornecem evidencia adicional de permanencia.
                finish_stop()
                anchor = previous = None
                continue
            if interval > MAX_SAMPLE_GAP_SECONDS or distance_m(
                anchor[0], anchor[1], latitude, longitude
            ) > STOP_RADIUS_M:
                finish_stop()
                anchor = previous = None

        if anchor is None:
            anchor = point
            samples = 0
            max_accuracy = 0.0
            inside_places = places_for(point)
        else:
            inside_places.intersection_update(places_for(point))
        previous = point
        samples += 1
        max_accuracy = max(max_accuracy, float(accuracy))

    finish_stop()
    return stops


def detect_trip_gaps(trip):
    return detect_gaps(trip_samples(trip), trip.started_at, trip.ended_at)


def detect_gaps(points, started_at=None, ended_at=None):
    """Intervalos sem registros, sem inferir causa nem imobilidade."""
    gaps = []
    previous_time = None

    def append_gap(left, right, kind):
        if left is None or right is None:
            return
        seconds = (right - left).total_seconds()
        if seconds > MAX_SAMPLE_GAP_SECONDS:
            gaps.append({
                "started_at": left.isoformat(), "ended_at": right.isoformat(),
                "duration_seconds": int(seconds), "kind": kind,
            })

    for point in points:
        timestamp = point[3]
        if started_at is not None and timestamp < started_at:
            continue
        if ended_at is not None and timestamp > ended_at:
            continue
        if previous_time is None:
            append_gap(started_at, timestamp, "BEFORE_FIRST_POINT")
        elif timestamp > previous_time:
            append_gap(previous_time, timestamp, "BETWEEN_POINTS")
        else:
            continue
        previous_time = timestamp

    if previous_time is None:
        append_gap(started_at, ended_at, "NO_POINTS")
    else:
        append_gap(previous_time, ended_at, "AFTER_LAST_POINT")
    return gaps
