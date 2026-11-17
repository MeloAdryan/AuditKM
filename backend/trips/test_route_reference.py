from datetime import timedelta
from uuid import uuid4

from django.urls import reverse
from django.utils import timezone
from rest_framework.test import APITestCase

from accounts.models import User
from places.models import Place
from vehicles.models import Vehicle

from .models import RouteReference, Trip, TripLocation


class RouteReferenceTests(APITestCase):
    def setUp(self):
        self.driver = User.objects.create_user(username="driver_reference", role=User.Role.DRIVER)
        self.manager = User.objects.create_user(username="manager_reference", role=User.Role.MANAGER)
        vehicle = Vehicle.objects.create(
            plate="REF1A23", brand="Fiat", model="Strada", year=2024, current_km=1000,
        )
        origin = Place.objects.create(name="Base", latitude=0, longitude=0, radius_m=100)
        destination = Place.objects.create(name="Destino", latitude=0, longitude="0.01", radius_m=100)
        self.started = timezone.now() - timedelta(hours=1)
        self.trip = Trip.objects.create(
            driver=self.driver, vehicle=vehicle, origin=origin.name, destination=destination.name,
            origin_place=origin, destination_place=destination, status=Trip.Status.COMPLETED,
            started_at=self.started, ended_at=self.started + timedelta(minutes=20),
            start_km=1000, end_km=1002,
            place_snapshot={
                "origin": {"latitude": "0", "longitude": "0", "radius_m": 100},
                "destination": {"latitude": "0", "longitude": "0.01", "radius_m": 100},
            },
        )
        self.url = reverse("trip-route-reference", args=[self.trip.pk])
        self.client.force_authenticate(user=self.manager)

    def point(self, minute, longitude):
        return TripLocation.objects.create(
            trip=self.trip, point_id=uuid4(), latitude=0, longitude=longitude,
            accuracy_m=10, recorded_at=self.started + timedelta(minutes=minute),
        )

    def test_approval_copies_only_outbound_and_is_idempotent(self):
        outbound = [self.point(1, "0"), self.point(2, "0.005"), self.point(3, "0.01")]
        self.point(4, "0.01")
        self.point(5, "0")
        response = self.client.post(self.url)
        self.assertEqual(response.status_code, 201, response.data)
        self.assertEqual([point["id"] for point in response.data["points"]], [p.pk for p in outbound])
        reference_id = response.data["id"]

        self.point(2, "0.006")
        repeated = self.client.post(self.url)
        self.assertEqual(repeated.status_code, 200)
        self.assertEqual(repeated.data["id"], reference_id)
        self.assertEqual(repeated.data["points"], response.data["points"])
        self.assertEqual(RouteReference.objects.count(), 1)

        lookup = self.client.get(self.url)
        self.assertEqual(lookup.status_code, 200)
        self.assertEqual(lookup.data["id"], reference_id)

    def test_without_observed_arrival_approval_fails(self):
        self.point(1, "0")
        self.point(2, "0.005")
        response = self.client.post(self.url)
        self.assertEqual(response.status_code, 400, response.data)
        self.assertFalse(RouteReference.objects.exists())

    def test_in_progress_trip_cannot_be_approved(self):
        self.trip.status = Trip.Status.IN_PROGRESS
        self.trip.save(update_fields=["status"])
        response = self.client.post(self.url)
        self.assertEqual(response.status_code, 400, response.data)
        self.assertFalse(RouteReference.objects.exists())

    def test_driver_cannot_read_or_approve_reference(self):
        self.client.force_authenticate(user=self.driver)
        self.assertEqual(self.client.get(self.url).status_code, 403)
        self.assertEqual(self.client.post(self.url).status_code, 403)
