package de.openmail.mail

/** Die Anmeldung dieses Geräts ist am Server ungültig (gesperrt, abgemeldet, abgelaufen). Rückfall auf den Login. */
class SessionRevokedException : Exception("Die Anmeldung dieses Geräts ist nicht mehr gültig")

/** Adresse unzulässig (kein HTTPS, unlesbar, Zugangsdaten in der Adresse). */
class InvalidServerException(message: String) : Exception(message)

/** Netzwerkfehler ohne Serverantwort. Die Meldung enthält nie URL-Parameter oder Tokens. */
class NetworkException(message: String) : Exception(message)

/** Der Server hat geantwortet, aber abgelehnt oder Unlesbares geliefert. */
class ServerException(message: String) : Exception(message)
