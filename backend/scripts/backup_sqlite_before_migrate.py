
from datetime import datetime
from pathlib import Path
import sqlite3
from django.conf import settings

database = settings.DATABASES["default"]
if database["ENGINE"] != "django.db.backends.sqlite3":
    raise SystemExit("Banco diferente de SQLite: faca o backup pelo provedor antes de migrar.")
source = Path(database["NAME"]).resolve()
if not source.is_file():
    raise SystemExit("Banco SQLite nao encontrado. Confira a configuracao antes de migrar.")
folder = Path.home() / "Documents" / "AuditKM-backups"
folder.mkdir(parents=True, exist_ok=True)
target = folder / ("auditkm-" + datetime.now().strftime("%Y%m%d-%H%M%S-%f") + ".sqlite3")
with sqlite3.connect(source.as_uri() + "?mode=ro", uri=True) as original:
    with sqlite3.connect(str(target)) as backup:
        original.backup(backup)
        result = backup.execute("PRAGMA integrity_check").fetchone()[0]
        if result != "ok":
            raise RuntimeError("Backup com falha de integridade: " + result)
print("Backup SQLite verificado:", target)
