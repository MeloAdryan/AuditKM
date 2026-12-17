import getpass

from django.contrib.auth import get_user_model
from django.contrib.auth.password_validation import validate_password
from django.core.exceptions import ValidationError
from django.core.management.base import BaseCommand, CommandError
from django.core.validators import validate_email
from django.db import IntegrityError, transaction


class Command(BaseCommand):
    help = "Cria administrador e motorista com senhas digitadas de forma oculta, preservando contas existentes."

    def add_arguments(self, parser):
        parser.add_argument("--admin-username", default="admin_auditkm")
        parser.add_argument("--driver-username", default="motorista_teste")

    def handle(self, *args, **options):
        User = get_user_model()
        admin_name = options["admin_username"].strip()
        driver_name = options["driver_username"].strip()
        if not admin_name or not driver_name or admin_name == driver_name:
            raise CommandError("Informe dois nomes de usuário diferentes e não vazios.")
        for name in (admin_name, driver_name):
            try:
                User._meta.get_field("username").clean(name, None)
            except ValidationError:
                raise CommandError("Um dos nomes de usuário é inválido.") from None

        admin = User.objects.filter(username=admin_name).first()
        driver = User.objects.filter(username=driver_name).first()
        if admin and not (admin.is_active and admin.is_superuser and admin.is_staff and admin.role == User.Role.ADMIN):
            raise CommandError("O nome do administrador já pertence a uma conta com outra configuração. Nada foi alterado.")
        if driver and not (driver.is_active and driver.role == User.Role.DRIVER and not driver.is_staff and not driver.is_superuser):
            raise CommandError("O nome do motorista já pertence a uma conta com outra configuração. Nada foi alterado.")

        candidates = []
        if admin is None:
            email = input("E-mail do administrador: ").strip()
            try:
                validate_email(email)
            except ValidationError:
                raise CommandError("Informe um e-mail válido para o administrador.") from None
            candidates.append(User(username=admin_name, email=email, role=User.Role.ADMIN, is_active=True, is_staff=True, is_superuser=True))
        if driver is None:
            candidates.append(User(username=driver_name, role=User.Role.DRIVER, is_active=True, is_staff=False, is_superuser=False))

        for user in candidates:
            first = getpass.getpass(f"Senha de {user.username}: ")
            second = getpass.getpass("Repita a senha: ")
            if first != second:
                raise CommandError("As senhas não coincidem. Nenhuma conta foi criada nesta execução.")
            try:
                validate_password(first, user=user)
                user.set_password(first)
                user.full_clean()
            except ValidationError as error:
                raise CommandError(" ".join(error.messages)) from None

        try:
            with transaction.atomic():
                for user in candidates:
                    user.save(force_insert=True)
        except IntegrityError:
            raise CommandError("Uma conta foi criada por outra operação. Nada foi sobrescrito; confira e execute novamente.") from None
        for name in (admin_name, driver_name):
            self.stdout.write(self.style.SUCCESS(f"{name}: {'criada' if any(user.username == name for user in candidates) else 'já existia; preservada'}."))
