import os
from io import BytesIO, StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import MagicMock, patch

from django.core.files.uploadedfile import SimpleUploadedFile
from django.core.management import call_command
from django.core.management.base import CommandError
from django.test import SimpleTestCase, override_settings
from django.urls import reverse
from PIL import Image
from rest_framework.test import APITestCase

from accounts.models import User
from trips.models import Trip
from vehicles.models import Vehicle


class RailwayChecksTests(SimpleTestCase):
    def mocks(self, ssl=True):
        connection = MagicMock()
        connection.vendor = "postgresql"
        connection.cursor.return_value.__enter__.return_value.fetchone.side_effect = [(1,), (ssl,)]
        executor = MagicMock()
        executor.return_value.migration_plan.return_value = []
        return connection, executor

    def test_sqlite_cannot_be_reported_as_postgresql(self):
        connection = MagicMock(vendor="sqlite")
        with patch("core.management.commands.check_railway.connection", connection), self.assertRaises(CommandError):
            call_command("check_railway", stdout=StringIO())

    def test_tls_is_required(self):
        connection, executor = self.mocks(ssl=False)
        with patch("core.management.commands.check_railway.connection", connection), patch(
            "core.management.commands.check_railway.MigrationExecutor", executor
        ), self.assertRaises(CommandError):
            call_command("check_railway", stdout=StringIO())

    def test_missing_mount_cannot_pass_media_check(self):
        connection, executor = self.mocks()
        with patch("core.management.commands.check_railway.connection", connection), patch(
            "core.management.commands.check_railway.MigrationExecutor", executor
        ), patch.dict(os.environ, {"RAILWAY_VOLUME_MOUNT_PATH": ""}), self.assertRaises(CommandError):
            call_command("check_railway", media=True, stdout=StringIO())

    def test_write_check_uses_private_subfolder_and_removes_temporary_file(self):
        connection, executor = self.mocks()
        with TemporaryDirectory() as folder:
            root = Path(folder)
            mount = root / "volume"
            mount.mkdir()
            with override_settings(MEDIA_ROOT=mount / "private-media", STATIC_ROOT=root / "staticfiles"), patch.dict(
                os.environ, {"RAILWAY_VOLUME_MOUNT_PATH": str(mount)}
            ), patch("core.management.commands.check_railway.connection", connection), patch(
                "core.management.commands.check_railway.MigrationExecutor", executor
            ):
                call_command("check_railway", media=True, stdout=StringIO())
                self.assertEqual(list((mount / "private-media").iterdir()), [])


class PrivateOdometerAccessTests(APITestCase):
    def setUp(self):
        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        override = override_settings(MEDIA_ROOT=folder.name)
        override.enable()
        self.addCleanup(override.disable)
        driver = User.objects.create_user(username="photo_driver", role=User.Role.DRIVER)
        self.driver = driver
        self.other = User.objects.create_user(username="photo_other", role=User.Role.DRIVER)
        self.admin = User.objects.create_user(username="photo_admin", role=User.Role.ADMIN)
        vehicle = Vehicle.objects.create(plate="PRV1A23", brand="Fiat", model="Strada", year=2024, current_km=100)
        image = BytesIO()
        Image.new("RGB", (16, 16), "white").save(image, format="JPEG")
        self.trip = Trip.objects.create(driver=driver, vehicle=vehicle, origin="Origem", destination="Destino",
            start_odometer_photo=SimpleUploadedFile("odometer.jpg", image.getvalue(), content_type="image/jpeg"))
        self.url = reverse("trip-odometer-photo", kwargs={"pk": self.trip.pk, "stage": "start"})

    def test_photo_requires_authentication(self):
        self.assertEqual(self.client.get(self.url).status_code, 401)

    def test_other_driver_cannot_read_photo(self):
        self.client.force_authenticate(self.other)
        self.assertEqual(self.client.get(self.url).status_code, 404)

    def test_own_photo_is_private_and_not_cached(self):
        self.client.force_authenticate(self.driver)
        response = self.client.get(self.url)
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response["Cache-Control"], "private, no-store")
        response.close()

    def test_admin_can_read_photo(self):
        self.client.force_authenticate(self.admin)
        response = self.client.get(self.url)
        self.assertEqual(response.status_code, 200)
        response.close()

    def test_media_url_is_not_public_even_when_file_exists(self):
        self.assertTrue(Path(self.trip.start_odometer_photo.path).is_file())
        self.assertEqual(self.client.get("/media/" + self.trip.start_odometer_photo.name).status_code, 404)
