package com.meloadryan.auditkm

import java.net.HttpURLConnection
import java.net.URI

/** Origem unica para login, renovacao, GPS, finalizacao e fotos. */
internal object ApiEndpoint {
    private val localBuild: Boolean get() = BuildConfig.BUILD_TYPE == "debug"

    fun validateConfiguration() {
        ApiUrlPolicy.base(BuildConfig.API_BASE_URL, localBuild)
    }

    fun openConnection(path: String): HttpURLConnection =
        ApiUrlPolicy.endpoint(BuildConfig.API_BASE_URL, localBuild, path)
            .toURL().openConnection() as HttpURLConnection

    val connectionError: String get() = if (localBuild) {
        "Não foi possível conectar à API local. Confira o Django e o adb reverse."
    } else {
        "Não foi possível conectar ao servidor. Confira sua internet e tente novamente."
    }
}

/** Validacao independente de Android para permitir testes unitarios. */
internal object ApiUrlPolicy {
    fun base(value: String, allowLocalHttp: Boolean): URI {
        val uri = runCatching { URI(value.trim().trimEnd('/')) }.getOrNull()
        require(uri != null && uri.host != null && uri.userInfo == null &&
            uri.query == null && uri.fragment == null && uri.path.orEmpty().isEmpty()) {
            "Endereço da API inválido. Configure somente a origem do servidor."
        }
        val host = uri.host.lowercase()
        val loopback = host in setOf("localhost", "127.0.0.1", "[::1]", "::1")
        require(uri.scheme == "https" || (allowLocalHttp && loopback && uri.scheme == "http")) {
            "A conexão com a API exige HTTPS. HTTP só é permitido no desenvolvimento local."
        }
        require(allowLocalHttp || (!loopback && host.contains('.') &&
            !host.endsWith(".localhost") && !host.endsWith(".internal") &&
            !host.endsWith(".invalid") && !host.endsWith(".example"))) {
            "Configure o domínio HTTPS público da API."
        }
        return uri
    }

    fun endpoint(value: String, allowLocalHttp: Boolean, path: String): URI {
        val origin = base(value, allowLocalHttp)
        val relative = URI(path)
        require(path.startsWith("/api/") && !path.contains('\\') &&
            !relative.isAbsolute && relative.rawAuthority == null && relative.fragment == null &&
            relative.normalize().path.startsWith("/api/")) { "Caminho de API inválido." }
        val endpoint = origin.resolve(relative)
        require(endpoint.scheme == origin.scheme && endpoint.rawAuthority == origin.rawAuthority) {
            "O destino da requisição deve ser o servidor configurado."
        }
        return endpoint
    }
}
