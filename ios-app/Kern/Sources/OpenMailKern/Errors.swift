import Foundation

/// Gemeinsame Form aller Fehler des Kerns. Die Meldung ist deutsch und enthält nie Tokens, Adress-Parameter oder Mailinhalt.
public protocol OpenMailError: LocalizedError, Sendable {
    var message: String { get }
}

extension OpenMailError {
    public var errorDescription: String? { message }
}

/// Die Anmeldung dieses Geräts ist am Server ungültig (gesperrt, abgemeldet, abgelaufen). Rückfall auf die Anmeldung.
public struct SessionRevokedError: OpenMailError, Equatable {
    public let message = "Die Anmeldung dieses Geräts ist nicht mehr gültig"
    public init() {}
}

/// Adresse unzulässig (kein HTTPS, unlesbar, Zugangsdaten in der Adresse).
public struct InvalidServerError: OpenMailError, Equatable {
    public let message: String
    public init(_ message: String) { self.message = message }
}

/// Netzwerkfehler ohne Serverantwort. Die Meldung enthält nie URL-Parameter oder Tokens.
public struct NetworkError: OpenMailError, Equatable {
    public let message: String
    public init(_ message: String) { self.message = message }
}

/// Der Server hat geantwortet, aber abgelehnt oder Unlesbares geliefert.
public struct ServerError: OpenMailError, Equatable {
    public let message: String
    public init(_ message: String) { self.message = message }
}

/// Die Anmeldung am Gerät wurde am Server abgelehnt oder ist abgelaufen.
public struct LoginFailedError: OpenMailError, Equatable {
    public let message: String
    public init(_ message: String) { self.message = message }
}
