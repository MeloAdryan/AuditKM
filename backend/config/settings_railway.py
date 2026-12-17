from .settings import *
from urllib.parse import parse_qs, unquote, urlsplit


database_url = os.getenv("DATABASE_URL", "").strip()
if not database_url:
    raise ImproperlyConfigured("Defina DATABASE_URL com a referência ao Postgres do AuditKM.")

try:
    parsed_database = urlsplit(database_url)
    database_port = parsed_database.port or 5432
    database_host = parsed_database.hostname
except ValueError:
    raise ImproperlyConfigured("DATABASE_URL inválida. Confira a referência ao serviço Postgres.") from None

if (
    parsed_database.scheme not in {"postgres", "postgresql"}
    or not database_host
    or not parsed_database.username
    or not parsed_database.password
    or not parsed_database.path.strip("/")
    or parsed_database.fragment
):
    raise ImproperlyConfigured("DATABASE_URL deve apontar para um banco PostgreSQL com usuário e senha.")

database_query = parse_qs(parsed_database.query)
database_sslmode = database_query.get("sslmode", ["require"])[0]
if database_sslmode not in {"require", "verify-ca", "verify-full"}:
    raise ImproperlyConfigured("A conexão PostgreSQL do Railway deve usar TLS.")

DATABASES = {
    "default": {
        "ENGINE": "django.db.backends.postgresql",
        "NAME": unquote(parsed_database.path.lstrip("/")),
        "USER": unquote(parsed_database.username),
        "PASSWORD": unquote(parsed_database.password),
        "HOST": database_host,
        "PORT": database_port,
        "OPTIONS": {"sslmode": database_sslmode, "connect_timeout": 10},
        "CONN_MAX_AGE": 60,
        "CONN_HEALTH_CHECKS": True,
    }
}

DEBUG = False
public_domain = os.getenv("RAILWAY_PUBLIC_DOMAIN", "").strip()
if public_domain:
    if any(character in public_domain for character in "/: ,"):
        raise ImproperlyConfigured("RAILWAY_PUBLIC_DOMAIN deve conter apenas o domínio da API.")
    ALLOWED_HOSTS = list(dict.fromkeys([*ALLOWED_HOSTS, public_domain]))
    CSRF_TRUSTED_ORIGINS = [f"https://{public_domain}"]

SECURE_PROXY_SSL_HEADER = ("HTTP_X_FORWARDED_PROTO", "https")
SESSION_COOKIE_SECURE = True
CSRF_COOKIE_SECURE = True


STATIC_URL = "/static/"
STATIC_ROOT = BASE_DIR / "staticfiles"
MEDIA_ROOT = Path(os.getenv("AUDITKM_PRIVATE_MEDIA_ROOT", "/data/private-media"))
if not MEDIA_ROOT.is_absolute():
    raise ImproperlyConfigured("AUDITKM_PRIVATE_MEDIA_ROOT deve ser um caminho absoluto no volume.")
if MEDIA_ROOT.resolve().is_relative_to(STATIC_ROOT.resolve()) or STATIC_ROOT.resolve().is_relative_to(MEDIA_ROOT.resolve()):
    raise ImproperlyConfigured("Fotos privadas e arquivos estáticos devem usar pastas separadas.")
FILE_UPLOAD_PERMISSIONS = 0o600
FILE_UPLOAD_DIRECTORY_PERMISSIONS = 0o700
MIDDLEWARE = list(MIDDLEWARE)
security_index = MIDDLEWARE.index("django.middleware.security.SecurityMiddleware")
MIDDLEWARE.insert(security_index + 1, "whitenoise.middleware.WhiteNoiseMiddleware")
STORAGES = {
    "default": {"BACKEND": "django.core.files.storage.FileSystemStorage"},
    "staticfiles": {"BACKEND": "whitenoise.storage.CompressedManifestStaticFilesStorage"},
}
