import os
import tempfile
from pathlib import Path

from django.conf import settings
from django.core.management.base import BaseCommand, CommandError
from django.db import connection
from django.db.migrations.executor import MigrationExecutor


class Command(BaseCommand):
    help = "Confere PostgreSQL, migrations e o volume privado sem mostrar credenciais."

    def add_arguments(self, parser):
        parser.add_argument("--media", action="store_true", help="Verifica também o volume das fotos.")

    def handle(self, *args, **options):
        if connection.vendor != "postgresql":
            raise CommandError("O Django não está usando PostgreSQL. Confira DJANGO_SETTINGS_MODULE e DATABASE_URL.")
        try:
            with connection.cursor() as cursor:
                cursor.execute("SELECT 1")
                if cursor.fetchone() != (1,):
                    raise CommandError("O banco não confirmou a consulta.")
                cursor.execute("SELECT ssl FROM pg_stat_ssl WHERE pid = pg_backend_pid()")
                result = cursor.fetchone()
                if not result or not result[0]:
                    raise CommandError("A conexão com PostgreSQL não confirmou TLS.")
            executor = MigrationExecutor(connection)
            if executor.migration_plan(executor.loader.graph.leaf_nodes()):
                raise CommandError("Existem migrations pendentes. Execute migrate antes de continuar.")
        except CommandError:
            raise
        except Exception:
            raise CommandError("Não foi possível validar o PostgreSQL. Confira a conexão e os logs privados do serviço.") from None
        self.stdout.write(self.style.SUCCESS("PostgreSQL: conectado. TLS: ativo. Migrations: aplicadas."))

        if options["media"]:
            raw_mount = os.getenv("RAILWAY_VOLUME_MOUNT_PATH", "").strip()
            if not raw_mount:
                raise CommandError("Volume ausente. Anexe um volume ao backend com montagem em /data.")
            mount = Path(raw_mount).resolve()
            media = Path(settings.MEDIA_ROOT).resolve()
            static = Path(settings.STATIC_ROOT).resolve()
            if not mount.is_dir() or media == mount or not media.is_relative_to(mount):
                raise CommandError("MEDIA_ROOT deve ser uma subpasta do volume montado.")
            if media.is_relative_to(static) or static.is_relative_to(media):
                raise CommandError("As fotos privadas e os arquivos estáticos devem usar pastas separadas.")
            try:
                media.mkdir(parents=True, exist_ok=True, mode=0o700)
                with tempfile.TemporaryFile(dir=media) as file:
                    file.write(b"auditkm-volume-check")
                    file.flush()
                    file.seek(0)
                    if file.read() != b"auditkm-volume-check":
                        raise OSError("Read check failed")
            except OSError:
                raise CommandError("O volume das fotos não permitiu leitura e gravação.") from None
            self.stdout.write(self.style.SUCCESS("Volume privado: montado, separado dos estáticos e com escrita disponível."))
