from math import asin, cos, isfinite, radians, sin, sqrt


EARTH_RADIUS_M = 6_371_000
MIN_DESTINATION_STAY_SECONDS = 30
MAX_DESTINATION_GAP_SECONDS = 60


def distance_m(latitude_a, longitude_a, latitude_b, longitude_b):
    latitude_a = radians(float(latitude_a))
    longitude_a = radians(float(longitude_a))
    latitude_b = radians(float(latitude_b))
    longitude_b = radians(float(longitude_b))

    latitude_delta = latitude_b - latitude_a
    longitude_delta = longitude_b - longitude_a

    fraction = (
        sin(latitude_delta / 2) ** 2
        + cos(latitude_a)
        * cos(latitude_b)
        * sin(longitude_delta / 2) ** 2
    )

    return 2 * EARTH_RADIUS_M * asin(sqrt(min(1, fraction)))


def classify_position(latitude, longitude, accuracy_m, place):
    if accuracy_m is None:
        return "INDETERMINATE"

    accuracy = float(accuracy_m)

    if not isfinite(accuracy) or accuracy < 0:
        return "INDETERMINATE"

    distance = distance_m(
        latitude,
        longitude,
        place["latitude"],
        place["longitude"],
    )
    radius = place["radius_m"]

    if distance + accuracy <= radius:
        return "INSIDE"

    if distance - accuracy > radius:
        return "OUTSIDE"

    return "INDETERMINATE"


def evaluate_trip_progress(trip):
    result = {
        "status": "NO_PLACE_REFERENCE",
        "departed_at": None,
        "arrived_at": None,
        "arrival_confirmed_at": None,
        "returned_at": None,
    }

    snapshot = trip.place_snapshot
    if not snapshot:
        return result

    origin = snapshot["origin"]
    destination = snapshot["destination"]
    result["status"] = "NO_GPS_POINTS"
    seen_inside_origin = False
    seen_outside_origin = False
    first_at_destination = None
    last_at_destination = None

    points = trip.locations.order_by("recorded_at", "id").values_list(
        "latitude", "longitude", "accuracy_m", "recorded_at",
    )

    for latitude, longitude, accuracy, recorded_at in points.iterator(chunk_size=1000):
        origin_position = classify_position(latitude, longitude, accuracy, origin)
        destination_position = classify_position(latitude, longitude, accuracy, destination)

        if result["arrived_at"] is not None:
            if origin_position == "INSIDE" and destination_position == "OUTSIDE":
                result["returned_at"] = recorded_at
                result["status"] = "RETURN_OBSERVED"
                break
            continue

        if origin_position == "INSIDE":
            seen_inside_origin = True
        elif origin_position == "OUTSIDE":
            seen_outside_origin = True
            if seen_inside_origin and result["departed_at"] is None:
                result["departed_at"] = recorded_at

        if result["departed_at"] is not None:
            result["status"] = "AWAITING_ARRIVAL"
        elif seen_outside_origin:
            result["status"] = "AWAITING_ARRIVAL_WITHOUT_DEPARTURE"
        else:
            result["status"] = "AWAITING_DEPARTURE"

        if destination_position != "INSIDE" or origin_position != "OUTSIDE":
            first_at_destination = None
            last_at_destination = None
            continue

        if (
            last_at_destination is None
            or (recorded_at - last_at_destination).total_seconds() > MAX_DESTINATION_GAP_SECONDS
        ):
            first_at_destination = recorded_at

        last_at_destination = recorded_at
        result["status"] = "CONFIRMING_ARRIVAL"

        if (recorded_at - first_at_destination).total_seconds() >= MIN_DESTINATION_STAY_SECONDS:
            result["arrived_at"] = first_at_destination
            result["arrival_confirmed_at"] = recorded_at
            result["status"] = "AWAITING_RETURN"

    return result