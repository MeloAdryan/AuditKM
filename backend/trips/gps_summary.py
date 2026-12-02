from datetime import datetime
from math import isfinite

from .geofence import distance_m

MAX_ACCURACY_M = 37
MAX_GAP_SECONDS = 60
MAX_SPEED_KMH = 200


def summarize_trip_gps(trip, stops):
    from .route_reference import serialize_point
    points = (
        serialize_point(row)
        for row in trip.locations.order_by("recorded_at", "id").iterator(chunk_size=1000)
    )
    return summarize_gps(points, trip.started_at, trip.ended_at, trip.traveled_km, stops)


def summarize_gps(points, started_at, ended_at, odometer_km, stops=()):
    duration = (ended_at - started_at).total_seconds() if started_at and ended_at else None
    if duration is not None and duration <= 0:
        duration = None
    stop_windows = sorted(
        (datetime.fromisoformat(s["started_at"]), datetime.fromisoformat(s["ended_at"]))
        for s in stops
    )
    previous = first = last = None
    received = good = intervals = rejected = speed_rejected = 0
    covered = meters = 0.0
    stop_index = 0

    def decode(point):
        try:
            timestamp = datetime.fromisoformat(point["recorded_at"])
            lat, lon = float(point["latitude"]), float(point["longitude"])
            accuracy = float(point["accuracy_m"])
            usable = (
                all(isfinite(v) for v in (lat, lon, accuracy))
                and -90 <= lat <= 90 and -180 <= lon <= 180
                and 0 <= accuracy <= MAX_ACCURACY_M
            )
            return timestamp, lat, lon, usable
        except (KeyError, TypeError, ValueError, OverflowError):
            return None

    for point in points:
        decoded = decode(point)
        # Nao pula por cima de uma amostra invalida para criar um trecho.
        if decoded is None:
            received += 1
            rejected += 1
            previous = None
            continue
        timestamp, lat, lon, usable = decoded
        if (started_at and timestamp < started_at) or (ended_at and timestamp > ended_at):
            continue
        received += 1
        good += int(usable)
        if first is None:
            first = timestamp
        last = timestamp
        if previous is not None:
            left_time, left_lat, left_lon, left_usable = previous
            seconds = (timestamp - left_time).total_seconds()
            if usable and left_usable and 0 < seconds <= MAX_GAP_SECONDS:
                while stop_index < len(stop_windows) and stop_windows[stop_index][1] < left_time:
                    stop_index += 1
                stopped = (
                    stop_index < len(stop_windows)
                    and stop_windows[stop_index][0] <= left_time
                    and timestamp <= stop_windows[stop_index][1]
                )
                length = 0.0 if stopped else distance_m(left_lat, left_lon, lat, lon)
                if length / seconds * 3.6 <= MAX_SPEED_KMH:
                    intervals += 1
                    covered += seconds
                    meters += length
                else:
                    rejected += 1
                    speed_rejected += 1
            else:
                rejected += 1
        previous = decoded

    gps_km = round(meters / 1000, 3) if intervals else None
    continuous = (
        intervals > 0 and rejected == 0 and duration is not None
        and first is not None and last is not None
        and covered / duration >= 0.95
        and 0 <= (first - started_at).total_seconds() <= MAX_GAP_SECONDS
        and 0 <= (ended_at - last).total_seconds() <= MAX_GAP_SECONDS
    )
    odometer = float(odometer_km) if odometer_km is not None else None
    if odometer is not None and (not isfinite(odometer) or odometer < 0):
        odometer = None
    comparable = continuous and odometer is not None
    difference = round(gps_km - odometer, 3) if comparable else None
    if gps_km is None:
        status = "NO_GPS_DISTANCE"
    elif duration is None:
        status = "INVALID_TRIP_DURATION"
    elif not continuous:
        status = "PARTIAL_DATA"
    elif odometer is None:
        status = "NO_ODOMETER"
    else:
        status = "AVAILABLE"
    return {
        "algorithm_version": 1,
        "gps_km": gps_km, "odometer_km": odometer,
        "difference_km": difference,
        "difference_percent": round(difference / odometer * 100, 2) if comparable and odometer > 0 else None,
        "comparison_status": status,
        "coverage_status": "ESTIMATED" if continuous else "PARTIAL",
        "coverage_percent": round(min(100, covered / duration * 100), 2) if duration else None,
        "covered_seconds": round(covered, 3),
        "uncovered_seconds": round(max(0, duration - covered), 3) if duration else None,
        "received_points": received, "qualified_points": good,
        "qualified_points_percent": round(good / received * 100, 2) if received else None,
        "qualified_intervals": intervals, "rejected_intervals": rejected,
        "speed_rejected_intervals": speed_rejected,
        "max_accuracy_m": MAX_ACCURACY_M, "max_gap_seconds": MAX_GAP_SECONDS,
        "max_speed_kmh": MAX_SPEED_KMH,
        "method": "QUALIFIED_SEGMENTS_EXCLUDING_CONFIRMED_STOPS",
    }
