from datetime import timedelta
from unittest.mock import patch
from django.test import TestCase
from django.utils import timezone
from accounts.models import User
from places.models import Place
from vehicles.models import Vehicle
from .audit_report import generate_report
from .models import Trip, RouteReference


class ReportReferenceSnapshotTests(TestCase):
    def setUp(self):
        self.manager = User.objects.create_user(username="pdf_manager", role=User.Role.MANAGER)
        self.other = User.objects.create_user(username="pdf_other", role=User.Role.MANAGER)
        driver = User.objects.create_user(username="pdf_driver", role=User.Role.DRIVER)
        vehicle = Vehicle.objects.create(plate="PDF1A23", brand="Fiat", model="Strada", year=2024, current_km=100)
        origin = Place.objects.create(name="Origem", latitude=0, longitude=0)
        destination = Place.objects.create(name="Destino", latitude=0, longitude="0.01")
        start = timezone.now() - timedelta(hours=2)
        fields = dict(driver=driver, vehicle=vehicle, origin="Origem", destination="Destino",
            origin_place=origin, destination_place=destination, status=Trip.Status.COMPLETED,
            start_km=100, end_km=100, started_at=start, ended_at=start + timedelta(minutes=20))
        source = Trip.objects.create(**fields)
        self.trip = Trip.objects.create(**fields)
        self.reference = RouteReference.objects.create(source_trip=source, origin_place=origin,
            destination_place=destination, approved_by=self.manager, place_snapshot={}, points=[])

    def test_approval_metadata_is_frozen_in_each_report_version(self):
        comparison = {"status": "COMPARED", "reference_id": self.reference.pk, "reference_trip_id": self.reference.source_trip_id}
        with patch("trips.audit_report.compare_outbound_route", return_value=dict(comparison)):
            original, _ = generate_report(self.trip.pk, self.manager, "")
        original_time = original.snapshot["comparison"]["reference_approved_at"]
        RouteReference.objects.filter(pk=self.reference.pk).update(approved_by=self.other, approved_at=timezone.now())
        with patch("trips.audit_report.compare_outbound_route", return_value=dict(comparison)):
            updated, _ = generate_report(self.trip.pk, self.manager, "Nova observação")
        original.refresh_from_db()
        self.assertEqual(original.snapshot["comparison"]["reference_approved_by"], self.manager.username)
        self.assertEqual(original.snapshot["comparison"]["reference_approved_at"], original_time)
        self.assertEqual(updated.snapshot["comparison"]["reference_approved_by"], self.other.username)

    def test_report_without_reference_remains_available(self):
        with patch("trips.audit_report.compare_outbound_route", return_value={"status": "NO_REFERENCE"}):
            report, _ = generate_report(self.trip.pk, self.manager, "")
        self.assertEqual(report.snapshot["comparison"]["status"], "NO_REFERENCE")
        self.assertNotIn("reference_approved_at", report.snapshot["comparison"])
