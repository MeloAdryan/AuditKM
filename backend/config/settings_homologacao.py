from .settings import *


def deployment_value(name):
    value = os.getenv(name)
    if value is None or not value.strip():
        raise ImproperlyConfigured(f"Defina {name} no ambiente de homologação.")
    return value


DEBUG = False
SECRET_KEY = deployment_value("AUDITKM_DEPLOY_SECRET_KEY")
if len(SECRET_KEY) < 50:
    raise ImproperlyConfigured("Use uma chave exclusiva de homologação com pelo menos 50 caracteres.")

hostname = deployment_value("AUDITKM_DEPLOY_HOST").strip()
if hostname in {"*", "localhost", "127.0.0.1"} or any(char in hostname for char in "/: ,"):
    raise ImproperlyConfigured("Informe o domínio de homologação sem esquema, porta ou caminho.")

ALLOWED_HOSTS = [hostname]
CSRF_TRUSTED_ORIGINS = [f"https://{hostname}"]

database_host = deployment_value("AUDITKM_DB_HOST").strip()
database_tls = os.getenv("AUDITKM_DB_SSLMODE", "verify-full")
if database_tls not in {"verify-full", "disable"}:
    raise ImproperlyConfigured("AUDITKM_DB_SSLMODE deve ser verify-full ou disable.")
if database_tls == "disable" and database_host not in {"127.0.0.1", "::1", "localhost"}:
    raise ImproperlyConfigured("O banco remoto exige TLS com validação do servidor.")

database_options = {"sslmode": database_tls}
if os.getenv("AUDITKM_DB_SSLROOTCERT"):
    database_options["sslrootcert"] = os.environ["AUDITKM_DB_SSLROOTCERT"]

DATABASES = {
    "default": {
        "ENGINE": "django.db.backends.postgresql",
        "NAME": deployment_value("AUDITKM_DB_NAME"),
        "USER": deployment_value("AUDITKM_DB_USER"),
        "PASSWORD": deployment_value("AUDITKM_DB_PASSWORD"),
        "HOST": database_host,
        "PORT": os.getenv("AUDITKM_DB_PORT", "5432"),
        "OPTIONS": database_options,
        "CONN_MAX_AGE": 60,
        "CONN_HEALTH_CHECKS": True,
    }
}

STATIC_ROOT = Path(deployment_value("AUDITKM_STATIC_ROOT"))
MEDIA_ROOT = Path(deployment_value("AUDITKM_PRIVATE_MEDIA_ROOT"))
if not STATIC_ROOT.is_absolute() or not MEDIA_ROOT.is_absolute():
    raise ImproperlyConfigured("Informe caminhos absolutos de arquivos estáticos e fotos.")

static_path = STATIC_ROOT.resolve()
media_path = MEDIA_ROOT.resolve()
if static_path.is_relative_to(media_path) or media_path.is_relative_to(static_path):
    raise ImproperlyConfigured("Os diretórios de arquivos estáticos e fotos privadas devem ser separados.")

STATIC_URL = "/static/"
SECURE_PROXY_SSL_HEADER = ("HTTP_X_FORWARDED_PROTO", "https")
SECURE_SSL_REDIRECT = True
SESSION_COOKIE_SECURE = True
CSRF_COOKIE_SECURE = True
SECURE_HSTS_SECONDS = 3600