from django.db import transaction
from rest_framework.exceptions import ValidationError

from .geofence import classify_position, evaluate_trip_progress
from .models import RouteReference, Trip


@transaction.atomic
def approve_outbound_reference(trip_id, approver):
    trip = Trip.objects.select_for_update().get(pk=trip_id)
    existing = RouteReference.objects.filter(source_trip=trip).first()
    if existing is not None:
        return existing, False

    if trip.status != Trip.Status.COMPLETED:
        raise ValidationError({"detail": "Finalize a viagem antes de aprovar a referência."})

    if not trip.origin_place_id or not trip.destination_place_id or not trip.place_snapshot:
        raise ValidationError({"detail": "A viagem precisa de origem e destino cadastrados."})

    if trip.origin_place_id == trip.destination_place_id:
        raise ValidationError({"detail": "A origem e o destino precisam ser locais diferentes."})

    progress = evaluate_trip_progress(trip)
    departure = progress["departed_at"]
    arrival = progress["arrived_at"]

    if departure is None or arrival is None:
        raise ValidationError({"detail": "A ida precisa ter saída e chegada observadas."})

    ordered = trip.locations.order_by("recorded_at", "id")
    origin = trip.place_snapshot["origin"]
    anchor = next(
        (
            point for point in ordered.filter(recorded_at__lte=departure)
            .order_by("-recorded_at", "-id").iterator()
            if classify_position(
                point.latitude, point.longitude, point.accuracy_m, origin
            ) == "INSIDE"
        ),
        None,
    )

    outbound = ordered.filter(recorded_at__gte=departure, recorded_at__lte=arrival)
    if anchor is not None:
        outbound = outbound.exclude(pk=anchor.pk)

    points = []
    if anchor is not None:
        points.append(serialize_point(anchor))

    points.extend(serialize_point(point) for point in outbound.iterator())

    if len({(point["latitude"], point["longitude"]) for point in points}) < 2:
        raise ValidationError({"detail": "A ida precisa ter pelo menos duas posições distintas."})

    return RouteReference.objects.create(
        source_trip=trip,
        origin_place_id=trip.origin_place_id,
        destination_place_id=trip.destination_place_id,
        approved_by=approver,
        place_snapshot=trip.place_snapshot,
        points=points,
    ), True


def serialize_point(point):
    return {
        "id": point.pk,
        "latitude": str(point.latitude),
        "longitude": str(point.longitude),
        "accuracy_m": None if point.accuracy_m is None else str(point.accuracy_m),
        "recorded_at": point.recorded_at.isoformat(),
    }


def reference_data(reference):
    return {
        "id": reference.pk,
        "source_trip": reference.source_trip_id,
        "origin_place": reference.origin_place_id,
        "destination_place": reference.destination_place_id,
        "approved_by": reference.approved_by_id,
        "approved_at": reference.approved_at,
        "place_snapshot": reference.place_snapshot,
        "point_count": len(reference.points),
        "points": reference.points,
    }

