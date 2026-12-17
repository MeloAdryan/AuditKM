from io import StringIO
from unittest.mock import patch

from django.core.management import call_command
from django.core.management.base import CommandError
from django.test import TestCase

from .models import User


class BootstrapAccountsTests(TestCase):
    def invoke(self, passwords, email="admin@example.test"):
        with patch("builtins.input", return_value=email), patch(
            "accounts.management.commands.bootstrap_accounts.getpass.getpass", side_effect=passwords
        ):
            call_command("bootstrap_accounts", stdout=StringIO())

    def test_creates_roles_and_stores_hashed_passwords(self):
        self.invoke(["Harbor!84CloudMint", "Harbor!84CloudMint", "Cedar!73RoadStone", "Cedar!73RoadStone"])
        admin = User.objects.get(username="admin_auditkm")
        driver = User.objects.get(username="motorista_teste")
        self.assertTrue(admin.is_superuser and admin.is_staff and admin.is_active)
        self.assertEqual(admin.role, User.Role.ADMIN)
        self.assertTrue(admin.check_password("Harbor!84CloudMint"))
        self.assertEqual(driver.role, User.Role.DRIVER)
        self.assertFalse(driver.is_superuser or driver.is_staff)
        self.assertTrue(driver.check_password("Cedar!73RoadStone"))

    def test_repeating_command_preserves_existing_passwords(self):
        self.invoke(["Harbor!84CloudMint"] * 2 + ["Cedar!73RoadStone"] * 2)
        before = list(User.objects.order_by("id").values_list("id", "password"))
        self.invoke([])
        self.assertEqual(before, list(User.objects.order_by("id").values_list("id", "password")))

    def test_conflicting_username_is_not_promoted(self):
        user = User.objects.create_user(username="admin_auditkm", role=User.Role.DRIVER, password="Harbor!84CloudMint")
        with self.assertRaises(CommandError):
            self.invoke([])
        user.refresh_from_db()
        self.assertFalse(user.is_superuser)
        self.assertEqual(user.role, User.Role.DRIVER)
        self.assertEqual(User.objects.count(), 1)

    def test_mismatch_on_second_account_creates_neither_account(self):
        with self.assertRaises(CommandError):
            self.invoke(["Harbor!84CloudMint"] * 2 + ["Cedar!73RoadStone", "different"])
        self.assertEqual(User.objects.count(), 0)
