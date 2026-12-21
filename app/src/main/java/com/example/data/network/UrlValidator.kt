package com.example.data.network

import java.net.URI

sealed class UrlValidationResult {
    data class Valid(val normalizedUrl: String, val isLocalCleartext: Boolean) : UrlValidationResult()
    data class Invalid(val reason: String) : UrlValidationResult()
}

object UrlValidator {
    private val localHosts = setOf("localhost", "127.0.0.1", "10.0.2.2", "10.0.3.2")

    fun validateBaseUrl(raw: String): UrlValidationResult {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) {
            return UrlValidationResult.Invalid("Veuillez saisir l'URL de base de l'API.")
        }
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: return UrlValidationResult.Invalid("Format d'URL invalide.")
        val scheme = uri.scheme?.lowercase() ?: ""
        val host = uri.host?.lowercase() ?: ""
        if (scheme != "https" && scheme != "http") {
            return UrlValidationResult.Invalid("Seuls les protocoles http:// et https:// sont autorisés.")
        }
        if (host.isEmpty()) {
            return UrlValidationResult.Invalid("Nom d'hôte manquant dans l'URL.")
        }
        val isLocal = host in localHosts
        if (scheme == "http" && !isLocal) {
            return UrlValidationResult.Invalid(
                "Utilisez https:// pour les serveurs distants (http:// est réservé à localhost / 10.0.2.2)."
            )
        }
        return UrlValidationResult.Valid(normalizedUrl = trimmed, isLocalCleartext = scheme == "http" && isLocal)
    }
}
