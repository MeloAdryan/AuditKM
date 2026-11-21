from rest_framework.test import APITestCase

from .models import User


class DriverAdministrationTests(APITestCase):
    def setUp(self):
        self.admin = User.objects.create_user(username="admin_crud", role=User.Role.ADMIN)
        self.manager = User.objects.create_user(username="manager_crud", role=User.Role.MANAGER)
        self.client.force_authenticate(self.admin)

    def test_admin_creates_and_edits_driver_without_exposing_password(self):
        response = self.client.post("/api/auth/drivers/", {
            "username": "driver_new", "password": "A-long-test-password-291!", "first_name": "Motorista",
        }, format="json")
        self.assertEqual(response.status_code, 201, response.data)
        self.assertNotIn("password", response.data)
        user = User.objects.get(pk=response.data["id"])
        self.assertEqual(user.role, User.Role.DRIVER)
        self.assertFalse(user.is_staff)
        self.assertTrue(user.check_password("A-long-test-password-291!"))
        response = self.client.patch(f"/api/auth/drivers/{user.pk}/", {
            "is_active": False, "password": "Another-test-password-832!",
        }, format="json")
        self.assertEqual(response.status_code, 200)
        user.refresh_from_db()
        self.assertFalse(user.is_active)
        self.assertTrue(user.check_password("Another-test-password-832!"))

    def test_creation_cannot_escalate_privileges(self):
        for field, value in (("role", "ADMIN"), ("is_superuser", True), ("is_staff", True)):
            response = self.client.post("/api/auth/drivers/", {
                "username": "forbidden", "password": "A-long-test-password-291!", field: value,
            }, format="json")
            self.assertEqual(response.status_code, 400)
        self.assertFalse(User.objects.filter(username="forbidden").exists())

    def test_manager_and_driver_cannot_manage_accounts(self):
        for user in (self.manager, User.objects.create_user(username="normal_driver")):
            self.client.force_authenticate(user)
            self.assertEqual(self.client.get("/api/auth/drivers/").status_code, 403)
            self.assertEqual(self.client.post("/api/auth/drivers/", {"username": "x"}, format="json").status_code, 403)
