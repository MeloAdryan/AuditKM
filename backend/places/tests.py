from django.urls import reverse
from rest_framework.test import APITestCase

from accounts.models import User
from .models import Place


class PlaceAPITests(APITestCase):
    @classmethod
    def setUpTestData(cls):
        cls.administrator = User.objects.create_user(
            username="admin_locais",
            role=User.Role.ADMIN,
        )
        cls.manager = User.objects.create_user(
            username="gestor_locais",
            role=User.Role.MANAGER,
        )
        cls.driver = User.objects.create_user(
            username="motorista_locais",
            role=User.Role.DRIVER,
        )

        cls.active_place = Place.objects.create(
            name="Empresa A",
            address="Endereço de teste",
            latitude="-9.9740000",
            longitude="-67.8100000",
            radius_m=100,
        )

        cls.inactive_place = Place.objects.create(
            name="Fazenda inativa",
            latitude="-9.9800000",
            longitude="-67.8200000",
            radius_m=200,
            is_active=False,
        )

    def setUp(self):
        self.list_url = reverse("place-list")

        self.detail_url = reverse(
            "place-detail",
            kwargs={"pk": self.active_place.pk},
        )

        self.client.force_authenticate(
            user=self.administrator,
        )

    def valid_payload(self):
        return {
            "name": "Fazenda A",
            "address": "Local de teste",
            "latitude": "-9.9900000",
            "longitude": "-67.8300000",
            "radius_m": 150,
            "is_active": True,
        }

    def test_anonymous_user_cannot_list(self):
        self.client.force_authenticate(user=None)

        response = self.client.get(self.list_url)

        self.assertEqual(response.status_code, 401)

    def test_driver_lists_only_active_places(self):
        self.client.force_authenticate(user=self.driver)

        response = self.client.get(self.list_url)

        self.assertEqual(response.status_code, 200)
        self.assertEqual(
            [
                place["id"]
                for place in response.data["results"]
            ],
            [self.active_place.pk],
        )

    def test_driver_cannot_retrieve_inactive_place(self):
        self.client.force_authenticate(user=self.driver)

        response = self.client.get(
            reverse(
                "place-detail",
                kwargs={"pk": self.inactive_place.pk},
            ),
        )

        self.assertEqual(response.status_code, 404)

    def test_manager_and_administrator_see_inactive_places(self):
        for user in (self.manager, self.administrator):
            with self.subTest(user=user.username):
                self.client.force_authenticate(user=user)

                response = self.client.get(self.list_url)

                self.assertEqual(response.status_code, 200)
                self.assertEqual(
                    {
                        place["id"]
                        for place in response.data["results"]
                    },
                    {
                        self.active_place.pk,
                        self.inactive_place.pk,
                    },
                )

    def test_manager_and_administrator_can_create(self):
        for user in (self.manager, self.administrator):
            with self.subTest(user=user.username):
                self.client.force_authenticate(user=user)

                response = self.client.post(
                    self.list_url,
                    self.valid_payload(),
                    format="json",
                )

                self.assertEqual(response.status_code, 201)
                self.assertEqual(
                    response.data["name"],
                    "Fazenda A",
                )

    def test_manager_and_administrator_can_update(self):
        for index, user in enumerate(
            (self.manager, self.administrator),
        ):
            with self.subTest(user=user.username):
                self.client.force_authenticate(user=user)

                response = self.client.patch(
                    self.detail_url,
                    {"radius_m": 200 + index},
                    format="json",
                )

                self.assertEqual(response.status_code, 200)

                self.active_place.refresh_from_db()

                self.assertEqual(
                    self.active_place.radius_m,
                    200 + index,
                )

    def test_driver_cannot_create_or_update(self):
        self.client.force_authenticate(user=self.driver)

        created = self.client.post(
            self.list_url,
            self.valid_payload(),
            format="json",
        )

        updated = self.client.patch(
            self.detail_url,
            {"radius_m": 300},
            format="json",
        )

        self.assertEqual(created.status_code, 403)
        self.assertEqual(updated.status_code, 403)

        self.active_place.refresh_from_db()

        self.assertEqual(self.active_place.radius_m, 100)
        self.assertEqual(Place.objects.count(), 2)

    def test_invalid_coordinates_are_rejected(self):
        invalid_values = [
            ("latitude", "90.0000001"),
            ("latitude", "-90.0000001"),
            ("longitude", "180.0000001"),
            ("longitude", "-180.0000001"),
        ]

        for field, value in invalid_values:
            with self.subTest(field=field, value=value):
                payload = self.valid_payload()
                payload[field] = value

                response = self.client.post(
                    self.list_url,
                    payload,
                    format="json",
                )

                self.assertEqual(response.status_code, 400)
                self.assertIn(field, response.data)

        self.assertEqual(Place.objects.count(), 2)

    def test_invalid_radius_is_rejected(self):
        for radius in (-1, 0, 9, 5001):
            with self.subTest(radius=radius):
                payload = self.valid_payload()
                payload["radius_m"] = radius

                response = self.client.post(
                    self.list_url,
                    payload,
                    format="json",
                )

                self.assertEqual(response.status_code, 400)
                self.assertIn("radius_m", response.data)

        self.assertEqual(Place.objects.count(), 2)

    def test_radius_boundaries_are_accepted(self):
        for radius in (10, 5000):
            with self.subTest(radius=radius):
                payload = self.valid_payload()
                payload["radius_m"] = radius

                response = self.client.post(
                    self.list_url,
                    payload,
                    format="json",
                )

                self.assertEqual(response.status_code, 201)
                self.assertEqual(
                    response.data["radius_m"],
                    radius,
                )

    def test_blank_name_is_rejected(self):
        payload = self.valid_payload()
        payload["name"] = "   "

        response = self.client.post(
            self.list_url,
            payload,
            format="json",
        )

        self.assertEqual(response.status_code, 400)
        self.assertIn("name", response.data)

    def test_unexpected_fields_are_rejected(self):
        for field, value in (
            ("id", 999),
            ("created_at", "2026-01-01T00:00:00Z"),
            ("driver", self.driver.pk),
        ):
            with self.subTest(field=field):
                payload = self.valid_payload()
                payload[field] = value

                response = self.client.post(
                    self.list_url,
                    payload,
                    format="json",
                )

                self.assertEqual(response.status_code, 400)
                self.assertIn(field, response.data)

        self.assertEqual(Place.objects.count(), 2)

    def test_delete_is_not_available(self):
        response = self.client.delete(self.detail_url)

        self.assertEqual(response.status_code, 405)
        self.assertTrue(
            Place.objects.filter(
                pk=self.active_place.pk,
            ).exists()
        )

    def test_search_filters_by_name(self):
        response = self.client.get(
            self.list_url,
            {"search": "Empresa"},
        )

        self.assertEqual(response.status_code, 200)
        self.assertEqual(
            [
                place["id"]
                for place in response.data["results"]
            ],
            [self.active_place.pk],
        )

    def test_deactivated_place_disappears_for_driver(self):
        response = self.client.patch(
            self.detail_url,
            {"is_active": False},
            format="json",
        )

        self.assertEqual(response.status_code, 200)

        self.client.force_authenticate(user=self.driver)

        listing = self.client.get(self.list_url)
        detail = self.client.get(self.detail_url)

        self.assertEqual(listing.status_code, 200)
        self.assertEqual(listing.data["results"], [])
        self.assertEqual(detail.status_code, 404)

    def test_inactive_user_cannot_access(self):
        self.manager.is_active = False
        self.manager.save(update_fields=["is_active"])

        self.client.force_authenticate(user=self.manager)

        response = self.client.get(self.list_url)

        self.assertEqual(response.status_code, 403)